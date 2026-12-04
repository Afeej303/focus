package com.example.service

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import com.example.MainActivity
import com.example.data.AllowedAppRuleEntity
import com.example.data.FocusPreferences
import com.example.data.FocusPreferencesStore
import com.example.data.FocusRepository
import com.example.data.FocusScheduleEntity
import com.example.data.VesperFocusDatabase
import com.example.prayer.PrayerSettings
import com.example.ui.state.ActiveTimerState
import com.example.ui.state.AmbientTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin
import kotlin.random.Random

/**
 * Process-wide focus enforcement coordinator backed by stateless wall-clock window
 * evaluation ([FocusWindowEngine]). Nothing relies on an in-memory `isActive` flag or
 * a decrementing coroutine ticker: every accessibility event, alarm, boot event, and
 * cold process start checks [isFocusActiveNow] against persisted manual windows,
 * enabled schedules, and Islamic prayer windows with monotonic clock-tamper detection.
 */
object FocusSessionController {

    private const val TAG = "FocusSessionController"
    private const val USAGE_POLL_INTERVAL_MS = 600L
    private const val UI_REFRESH_INTERVAL_MS = 1_000L
    private const val ENFORCE_COOLDOWN_MS = 350L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hydrationLock = Any()

    private val _timerState = MutableStateFlow(ActiveTimerState())
    val timerState: StateFlow<ActiveTimerState> = _timerState.asStateFlow()

    private val _ambientTrack = MutableStateFlow(AmbientTrack.NONE)
    val ambientTrack: StateFlow<AmbientTrack> = _ambientTrack.asStateFlow()

    private val _overlayPermissionGranted = MutableStateFlow(false)
    val overlayPermissionGranted: StateFlow<Boolean> = _overlayPermissionGranted.asStateFlow()

    private val _accessibilityGuardEnabled = MutableStateFlow(false)
    val accessibilityGuardEnabled: StateFlow<Boolean> = _accessibilityGuardEnabled.asStateFlow()

    private val _usageAccessGranted = MutableStateFlow(false)
    val usageAccessGranted: StateFlow<Boolean> = _usageAccessGranted.asStateFlow()

    /** Non-null app name while the user is temporarily using a permitted external app. */
    private val _allowedAppPassThrough = MutableStateFlow<String?>(null)
    val allowedAppPassThrough: StateFlow<String?> = _allowedAppPassThrough.asStateFlow()

    @Volatile
    private var snapshotsHydrated: Boolean = false

    @Volatile
    private var observersStarted: Boolean = false

    @Volatile
    private var manualWindowSnapshot: PersistedManualWindow = PersistedManualWindow()

    @Volatile
    private var schedulesSnapshot: List<FocusScheduleEntity> = emptyList()

    @Volatile
    private var preferencesSnapshot: FocusPreferences = FocusPreferences()

    @Volatile
    private var prayerSettingsSnapshot: PrayerSettings = PrayerSettings()

    @Volatile
    private var antiBypassGuardEnabledCache: Boolean = true

    @Volatile
    private var allowedExternalPackagesCache: Set<String> = emptySet()

    @Volatile
    private var activeImePackagesCache: Set<String> = emptySet()

    @Volatile
    private var lastEnforceElapsedMs: Long = 0L

    private var uiRefreshJob: Job? = null
    private var usageGuardJob: Job? = null
    private var audioJob: Job? = null

    /**
     * Called on cold process start ([com.example.VesperFocusApplication.onCreate]) and when
     * services bind. Hydrates persisted state, syncs schedule/prayer alarms, and immediately
     * restarts [FocusOverlayService] if a focus window is currently active.
     */
    fun onProcessStart(context: Context) {
        val appContext = context.applicationContext
        refreshGuardPermissionsOnly(appContext)
        ensureSnapshotsHydrated(appContext)
        scope.launch(Dispatchers.IO) {
            FocusScheduleScheduler.syncAllSchedules(appContext, schedulesSnapshot)
            FocusScheduleScheduler.syncPrayerAlarms(appContext, prayerSettingsSnapshot)
        }
        syncEnforcementFromClock(appContext)
    }

    fun initialize(context: Context) {
        onProcessStart(context)
    }

    /**
     * Called from [FocusScheduleReceiver] on BOOT_COMPLETED, TIME_SET, TIMEZONE_CHANGED,
     * DATE_CHANGED, or any schedule/prayer/window-end alarm. Reloads persisted state from
     * disk, evaluates [isFocusActiveNow], and restarts [FocusOverlayService] immediately if
     * a window is active.
     */
    suspend fun onBootOrAlarmEvent(context: Context) {
        val appContext = context.applicationContext
        reloadSnapshotsFromDisk(appContext)
        ensureObserversStarted(appContext)
        refreshGuardPermissionsOnly(appContext)
        syncEnforcementFromClock(appContext)
    }

    /**
     * Single stateless source of truth: checks the current wall + monotonic clock against
     * all enabled schedules, prayer windows, and the persisted manual session.
     */
    fun isFocusActiveNow(context: Context): Boolean {
        return evaluateFocusWindowNow(context).isActive
    }

    /**
     * Evaluates the currently active window (if any) directly from persisted state and
     * system clocks, maintaining the monotonic clock-tamper anchor across boots and
     * clearing expired manual windows automatically.
     */
    fun evaluateFocusWindowNow(context: Context): FocusWindowEvaluation {
        val appContext = context.applicationContext
        ensureSnapshotsHydrated(appContext)

        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = readBootCount(appContext)
        val currentManual = manualWindowSnapshot

        val evaluation = FocusWindowEngine.evaluateActiveWindow(
            nowWallMillis = nowWall,
            nowElapsedMillis = nowElapsed,
            manualWindow = currentManual,
            schedules = schedulesSnapshot,
            autoStartSchedules = preferencesSnapshot.autoStartSchedules,
            prayerSettings = prayerSettingsSnapshot,
            currentBootCount = bootCount,
        )

        if (evaluation.activeWindow != null) {
            if (evaluation.clock.tampered) {
                Log.w(
                    TAG,
                    "Clock tampering detected during active window '${evaluation.activeWindow.title}'; " +
                        "enforcing original end using monotonic clock.",
                )
            }
            // Establish or re-anchor monotonic clock pair after boot or when entering a schedule/prayer window
            if (!currentManual.hasClockAnchor || evaluation.clock.rebooted) {
                val anchored = currentManual.copy(
                    clockAnchorWallMillis = nowWall,
                    clockAnchorElapsedMillis = nowElapsed,
                    clockAnchorBootCount = bootCount,
                )
                persistManualWindowAsync(appContext, anchored)
            }
        } else {
            // Window is no longer active; clear any stale manual bounds or clock anchor
            val hasExpiredManual = currentManual.hasActiveManualBounds && !currentManual.isPaused
            val hasStaleAnchor = currentManual.hasClockAnchor
            if (hasExpiredManual || hasStaleAnchor) {
                val cleared = PersistedManualWindow(
                    title = currentManual.title,
                    dismissedUntilMillis = if (currentManual.dismissedUntilMillis > nowWall) {
                        currentManual.dismissedUntilMillis
                    } else {
                        0L
                    },
                )
                persistManualWindowAsync(appContext, cleared)
            }
        }

        return evaluation
    }

    /**
     * Evaluates [evaluateFocusWindowNow] and aligns UI timer state (computed from end timestamp),
     * [FocusOverlayService], usage guard, and window-end alarm with the stateless truth.
     */
    fun syncEnforcementFromClock(
        context: Context,
        startOverlayIfActive: Boolean = true,
    ): Boolean {
        val appContext = context.applicationContext
        val evaluation = evaluateFocusWindowNow(appContext)
        val activeWindow = evaluation.activeWindow

        if (activeWindow != null) {
            val remainingSeconds = FocusWindowEngine.remainingSecondsFor(
                window = activeWindow,
                effectiveNowMillis = evaluation.clock.effectiveNowMillis,
            )
            val totalSeconds = ((activeWindow.durationMillis + 999L) / 1_000L)
                .toInt()
                .coerceAtLeast(remainingSeconds.coerceAtLeast(60))
            val untilLabel = formatUntilLabel(activeWindow.endTimeMillis)

            _timerState.value = ActiveTimerState(
                sessionTitle = activeWindow.title,
                remainingSeconds = remainingSeconds,
                maxSeconds = totalSeconds,
                isPaused = activeWindow.isPaused,
                isActive = true,
                untilLabel = untilLabel,
            )

            FocusScheduleScheduler.scheduleWindowEndAlarm(appContext, activeWindow.endTimeMillis)
            ensureUiRefreshLoopRunning(appContext)
            ensureUsageAccessGuardRunning(appContext)
            if (startOverlayIfActive && !FocusOverlayService.isRunning) {
                FocusOverlayService.startOrUpdate(appContext)
            }
            return true
        } else {
            stopUiRefreshLoop()
            stopUsageAccessGuard()
            _allowedAppPassThrough.value = null
            stopAmbientAudio()
            FocusScheduleScheduler.cancelWindowEndAlarm(appContext)

            val prefs = preferencesSnapshot
            _timerState.update { current ->
                if (current.isActive) {
                    ActiveTimerState(
                        sessionTitle = prefs.activeSessionTitle,
                        remainingSeconds = (prefs.customDurationMinutes.coerceAtLeast(1) * 60),
                        maxSeconds = (prefs.customDurationMinutes.coerceAtLeast(1) * 60),
                        isPaused = false,
                        isActive = false,
                        untilLabel = prefs.activeSessionUntilLabel,
                    )
                } else if (current.maxSeconds <= 0) {
                    ActiveTimerState(
                        sessionTitle = prefs.activeSessionTitle,
                        remainingSeconds = prefs.activeSessionRemainingSeconds.coerceAtLeast(60),
                        maxSeconds = prefs.activeSessionMaxSeconds.coerceAtLeast(60),
                        isPaused = false,
                        isActive = false,
                        untilLabel = prefs.activeSessionUntilLabel,
                    )
                } else {
                    current.copy(isActive = false, isPaused = false)
                }
            }
            FocusOverlayService.stop(appContext)
            return false
        }
    }

    fun refreshOverlayPermission(context: Context): Boolean {
        val appContext = context.applicationContext
        val granted = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
        _overlayPermissionGranted.value = granted
        if (granted && isFocusActiveNow(appContext)) {
            FocusOverlayService.startOrUpdate(appContext)
        }
        return granted
    }

    fun refreshGuardPermissions(context: Context) {
        val appContext = context.applicationContext
        refreshGuardPermissionsOnly(appContext)
        if (_overlayPermissionGranted.value && isFocusActiveNow(appContext)) {
            FocusOverlayService.startOrUpdate(appContext)
        }
    }

    private fun refreshGuardPermissionsOnly(appContext: Context) {
        _overlayPermissionGranted.value = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
        _accessibilityGuardEnabled.value = FocusGuardEvaluator.isAccessibilityGuardEnabled(appContext)
        _usageAccessGranted.value = FocusGuardEvaluator.isUsageAccessGranted(appContext)
        activeImePackagesCache = FocusGuardEvaluator.resolveActiveImePackages(appContext)
    }

    fun refreshAllowedPackages(context: Context) {
        val appContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val repo = repository(appContext)
            val permittedRules = repo.permittedAppRules.first()
            val prefs = repo.preferences.first()
            preferencesSnapshot = prefs
            antiBypassGuardEnabledCache = prefs.antiBypassGuardEnabled
            allowedExternalPackagesCache = FocusGuardEvaluator.resolveAllowedExternalPackages(appContext, permittedRules)
            activeImePackagesCache = FocusGuardEvaluator.resolveActiveImePackages(appContext)
        }
    }

    fun setAntiBypassGuardCache(enabled: Boolean) {
        antiBypassGuardEnabledCache = enabled
    }

    /**
     * Stateless foreground-package check called on every accessibility event and UsageStats poll.
     * Calls [isFocusActiveNow] directly rather than trusting in-memory timer state.
     */
    fun shouldBlockForegroundPackage(context: Context, packageName: String?): Boolean {
        val appContext = context.applicationContext
        val activeNow = isFocusActiveNow(appContext)
        if (!activeNow) return false
        return FocusGuardEvaluator.shouldBlockPackage(
            packageName = packageName,
            ownPackageName = appContext.packageName,
            allowedExternalPackages = allowedExternalPackagesCache,
            activeImePackages = activeImePackagesCache,
            isFocusActive = true,
            guardEnabled = antiBypassGuardEnabledCache,
        )
    }

    fun enforceReturnToLock(context: Context) {
        val appContext = context.applicationContext
        if (!antiBypassGuardEnabledCache || !isFocusActiveNow(appContext)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastEnforceElapsedMs < ENFORCE_COOLDOWN_MS) return
        lastEnforceElapsedMs = now

        _allowedAppPassThrough.value = null

        val hasOverlay = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
        _overlayPermissionGranted.value = hasOverlay
        if (hasOverlay) {
            FocusOverlayService.startOrUpdate(appContext)
        }

        val lockIntent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
        }
        runCatching { appContext.startActivity(lockIntent) }
    }

    fun startFocusSession(
        context: Context,
        minutes: Int,
        title: String? = null,
    ) {
        val appContext = context.applicationContext
        ensureSnapshotsHydrated(appContext)

        val cleanMinutes = minutes.coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES)
        val totalMillis = cleanMinutes * 60_000L
        val sessionName = title?.takeIf { it.isNotBlank() } ?: when (cleanMinutes) {
            15 -> "Quick Focus"
            25 -> "Classic Pomodoro"
            45 -> "Focus Sprint"
            90 -> "Deep Work"
            else -> "Deep Work"
        }

        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = readBootCount(appContext)
        val endWall = nowWall + totalMillis
        val untilLabel = formatUntilLabel(endWall)

        val persisted = PersistedManualWindow(
            title = sessionName,
            startTimeMillis = nowWall,
            endTimeMillis = endWall,
            isPaused = false,
            pausedRemainingMillis = 0L,
            clockAnchorWallMillis = nowWall,
            clockAnchorElapsedMillis = nowElapsed,
            clockAnchorBootCount = bootCount,
            dismissedUntilMillis = 0L,
        )
        persistManualWindowAsync(appContext, persisted)

        _allowedAppPassThrough.value = null
        refreshGuardPermissionsOnly(appContext)
        refreshAllowedPackages(appContext)
        syncEnforcementFromClock(appContext)

        scope.launch(Dispatchers.IO) {
            val repo = repository(appContext)
            repo.setCustomDuration(cleanMinutes)
            repo.startSession(
                title = sessionName,
                durationMinutes = cleanMinutes,
                untilLabel = untilLabel,
            )
        }
    }

    /**
     * Starts a prayer focus lock, or seamlessly extends an already-active window without
     * dropping the system overlay lock.
     */
    fun startOrExtendPrayerSession(
        context: Context,
        minutes: Int,
        title: String,
    ) {
        val appContext = context.applicationContext
        val evaluation = evaluateFocusWindowNow(appContext)
        val currentWindow = evaluation.activeWindow
        val cleanMinutes = minutes.coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES)

        if (currentWindow == null) {
            startFocusSession(
                context = appContext,
                minutes = cleanMinutes,
                title = title,
            )
            return
        }

        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = readBootCount(appContext)
        val effectiveNow = evaluation.clock.effectiveNowMillis
        val prayerEnd = effectiveNow + cleanMinutes * 60_000L
        val mergedStart = minOf(currentWindow.startTimeMillis, effectiveNow)
        val mergedEnd = maxOf(currentWindow.endTimeMillis, prayerEnd)
        val untilLabel = formatUntilLabel(mergedEnd)

        val currentManual = manualWindowSnapshot
        val anchorWall = if (currentManual.hasClockAnchor && !evaluation.clock.rebooted) {
            currentManual.clockAnchorWallMillis
        } else {
            nowWall
        }
        val anchorElapsed = if (currentManual.hasClockAnchor && !evaluation.clock.rebooted) {
            currentManual.clockAnchorElapsedMillis
        } else {
            nowElapsed
        }
        val anchorBoot = if (currentManual.hasClockAnchor && !evaluation.clock.rebooted) {
            currentManual.clockAnchorBootCount
        } else {
            bootCount
        }

        val persisted = PersistedManualWindow(
            title = title,
            startTimeMillis = mergedStart,
            endTimeMillis = mergedEnd,
            isPaused = false,
            pausedRemainingMillis = 0L,
            clockAnchorWallMillis = anchorWall,
            clockAnchorElapsedMillis = anchorElapsed,
            clockAnchorBootCount = anchorBoot,
            dismissedUntilMillis = 0L,
        )
        persistManualWindowAsync(appContext, persisted)

        _allowedAppPassThrough.value = null
        refreshGuardPermissionsOnly(appContext)
        refreshAllowedPackages(appContext)
        syncEnforcementFromClock(appContext)

        scope.launch(Dispatchers.IO) {
            val totalMinutes = (((mergedEnd - mergedStart) + 59_999L) / 60_000L)
                .toInt()
                .coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES)
            repository(appContext).startSession(
                title = title,
                durationMinutes = totalMinutes,
                untilLabel = untilLabel,
            )
        }
    }

    fun startCurrentPreviewSession(context: Context) {
        val current = _timerState.value
        val mins = ((current.remainingSeconds + 59) / 60).coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES)
        startFocusSession(
            context = context,
            minutes = mins,
            title = current.sessionTitle,
        )
    }

    fun togglePause(context: Context) {
        val appContext = context.applicationContext
        val evaluation = evaluateFocusWindowNow(appContext)
        val activeWindow = evaluation.activeWindow
        if (activeWindow == null) {
            _timerState.update { it.copy(isPaused = !it.isPaused) }
            return
        }

        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = readBootCount(appContext)

        val updated = if (!activeWindow.isPaused) {
            val remainingMillis = (activeWindow.endTimeMillis - evaluation.clock.effectiveNowMillis)
                .coerceAtLeast(1_000L)
            manualWindowSnapshot.copy(
                title = activeWindow.title,
                startTimeMillis = activeWindow.startTimeMillis,
                endTimeMillis = activeWindow.endTimeMillis,
                isPaused = true,
                pausedRemainingMillis = remainingMillis,
            )
        } else {
            val remainingMillis = (activeWindow.pausedRemainingMillis ?: 60_000L).coerceAtLeast(1_000L)
            val newEnd = nowWall + remainingMillis
            PersistedManualWindow(
                title = activeWindow.title,
                startTimeMillis = activeWindow.startTimeMillis.takeIf { it > 0L } ?: nowWall,
                endTimeMillis = newEnd,
                isPaused = false,
                pausedRemainingMillis = 0L,
                clockAnchorWallMillis = nowWall,
                clockAnchorElapsedMillis = nowElapsed,
                clockAnchorBootCount = bootCount,
                dismissedUntilMillis = 0L,
            )
        }

        persistManualWindowAsync(appContext, updated)
        syncEnforcementFromClock(appContext)
    }

    fun addFiveMinutes(context: Context) {
        val appContext = context.applicationContext
        val evaluation = evaluateFocusWindowNow(appContext)
        val activeWindow = evaluation.activeWindow
        val addedMillis = 5 * 60_000L

        if (activeWindow == null) {
            _timerState.update { current ->
                val nextRemaining = (current.remainingSeconds + 300)
                    .coerceAtMost(FocusWindowEngine.MAX_WINDOW_MINUTES * 60)
                val nextMax = maxOf(current.maxSeconds, nextRemaining)
                current.copy(
                    remainingSeconds = nextRemaining,
                    maxSeconds = nextMax,
                    untilLabel = formatUntilLabel(System.currentTimeMillis() + nextRemaining * 1_000L),
                )
            }
            return
        }

        val effectiveNow = evaluation.clock.effectiveNowMillis
        val maxEnd = effectiveNow + FocusWindowEngine.MAX_WINDOW_MINUTES * 60_000L
        val updated = if (activeWindow.isPaused) {
            val nextPausedRemaining = ((activeWindow.pausedRemainingMillis ?: 0L) + addedMillis)
                .coerceAtMost(FocusWindowEngine.MAX_WINDOW_MINUTES * 60_000L)
            manualWindowSnapshot.copy(
                title = activeWindow.title,
                startTimeMillis = activeWindow.startTimeMillis,
                endTimeMillis = (activeWindow.endTimeMillis + addedMillis).coerceAtMost(maxEnd),
                isPaused = true,
                pausedRemainingMillis = nextPausedRemaining,
            )
        } else {
            val nextEnd = (activeWindow.endTimeMillis + addedMillis).coerceAtMost(maxEnd)
            manualWindowSnapshot.copy(
                title = activeWindow.title,
                startTimeMillis = activeWindow.startTimeMillis,
                endTimeMillis = nextEnd,
                isPaused = false,
                pausedRemainingMillis = 0L,
            )
        }

        persistManualWindowAsync(appContext, updated)
        syncEnforcementFromClock(appContext)
    }

    fun resetCurrentSession(context: Context) {
        val appContext = context.applicationContext
        val evaluation = evaluateFocusWindowNow(appContext)
        val activeWindow = evaluation.activeWindow

        if (activeWindow == null) {
            _timerState.update { current ->
                val resetRemaining = current.maxSeconds.coerceAtLeast(60)
                current.copy(
                    remainingSeconds = resetRemaining,
                    isPaused = false,
                    untilLabel = formatUntilLabel(System.currentTimeMillis() + resetRemaining * 1_000L),
                )
            }
            return
        }

        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = readBootCount(appContext)
        val durationMillis = activeWindow.durationMillis
            .coerceIn(60_000L, FocusWindowEngine.MAX_WINDOW_MINUTES * 60_000L)

        val persisted = PersistedManualWindow(
            title = activeWindow.title,
            startTimeMillis = nowWall,
            endTimeMillis = nowWall + durationMillis,
            isPaused = false,
            pausedRemainingMillis = 0L,
            clockAnchorWallMillis = nowWall,
            clockAnchorElapsedMillis = nowElapsed,
            clockAnchorBootCount = bootCount,
            dismissedUntilMillis = 0L,
        )
        persistManualWindowAsync(appContext, persisted)
        syncEnforcementFromClock(appContext)
    }

    fun endFocusSession(context: Context) {
        val appContext = context.applicationContext
        val evaluation = evaluateFocusWindowNow(appContext)
        val dismissedUntil = evaluation.activeWindow?.endTimeMillis ?: 0L

        val cleared = PersistedManualWindow(
            title = evaluation.activeWindow?.title ?: _timerState.value.sessionTitle,
            startTimeMillis = 0L,
            endTimeMillis = 0L,
            isPaused = false,
            pausedRemainingMillis = 0L,
            clockAnchorWallMillis = 0L,
            clockAnchorElapsedMillis = -1L,
            clockAnchorBootCount = -1,
            dismissedUntilMillis = dismissedUntil,
        )
        persistManualWindowAsync(appContext, cleared)
        syncEnforcementFromClock(appContext)
    }

    /**
     * Launches a permitted external app from the Rules allowlist and transitions the
     * system overlay into a non-blocking floating timer pill so the app is usable.
     */
    fun openPermittedExternalApp(context: Context, rule: AllowedAppRuleEntity): Boolean {
        if (!rule.isPermitted) return false
        val appContext = context.applicationContext
        val candidateIntents = buildExternalAppIntents(rule.iconKey)

        for (intent in candidateIntents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val launched = runCatching {
                appContext.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) {
                if (isFocusActiveNow(appContext)) {
                    _allowedAppPassThrough.value = rule.appName
                }
                return true
            }
        }
        return false
    }

    fun exitAllowedAppPassThrough() {
        _allowedAppPassThrough.value = null
    }

    private fun buildExternalAppIntents(iconKey: String): List<Intent> = when (iconKey) {
        "calendar" -> listOf(
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR),
            Intent(Intent.ACTION_VIEW, Uri.parse("content://com.android.calendar/time/")),
        )
        "phone" -> listOf(
            Intent(Intent.ACTION_DIAL),
        )
        "messages" -> listOf(
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING),
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        )
        "maps" -> listOf(
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MAPS),
            Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")),
        )
        "camera" -> listOf(
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
        )
        else -> emptyList()
    }

    fun selectAmbientTrack(track: AmbientTrack) {
        if (_ambientTrack.value == track) {
            stopAmbientAudio()
            return
        }
        _ambientTrack.value = track
        if (track == AmbientTrack.NONE) {
            stopAmbientAudio()
        } else {
            startAmbientAudio(track)
        }
    }

    fun stopAmbientAudio() {
        _ambientTrack.value = AmbientTrack.NONE
        audioJob?.cancel()
        audioJob = null
    }

    /**
     * Lightweight display refresh loop that recomputes the UI countdown from the persisted
     * end timestamp every second. Enforcement never depends on this loop being alive.
     */
    fun ensureUiRefreshLoopRunning(context: Context) {
        val appContext = context.applicationContext
        if (uiRefreshJob?.isActive == true) return
        uiRefreshJob = scope.launch {
            while (isActive) {
                delay(UI_REFRESH_INTERVAL_MS)
                val stillActive = syncEnforcementFromClock(appContext)
                if (!stillActive) break
            }
        }
    }

    private fun stopUiRefreshLoop() {
        uiRefreshJob?.cancel()
        uiRefreshJob = null
    }

    private fun ensureUsageAccessGuardRunning(appContext: Context) {
        if (usageGuardJob?.isActive == true) return
        usageGuardJob = scope.launch(Dispatchers.IO) {
            while (isActive && isFocusActiveNow(appContext)) {
                delay(USAGE_POLL_INTERVAL_MS)
                if (!antiBypassGuardEnabledCache) continue
                val hasUsage = FocusGuardEvaluator.isUsageAccessGranted(appContext)
                _usageAccessGranted.value = hasUsage
                if (!hasUsage) continue

                val fgPackage = FocusGuardEvaluator.queryRecentForegroundPackage(appContext)
                if (shouldBlockForegroundPackage(appContext, fgPackage)) {
                    enforceReturnToLock(appContext)
                }
            }
        }
    }

    private fun stopUsageAccessGuard() {
        usageGuardJob?.cancel()
        usageGuardJob = null
    }

    private fun ensureSnapshotsHydrated(appContext: Context) {
        if (snapshotsHydrated) return
        synchronized(hydrationLock) {
            if (snapshotsHydrated) return
            runBlocking(Dispatchers.IO) {
                reloadSnapshotsFromDisk(appContext)
            }
            snapshotsHydrated = true
        }
        ensureObserversStarted(appContext)
    }

    private suspend fun reloadSnapshotsFromDisk(appContext: Context) {
        val repo = repository(appContext)
        repo.ensureSeeded()
        val prefs = repo.preferences.first()
        val manual = repo.manualWindow.first()
        val schedules = repo.schedules.first()
        val prayerSettings = repo.prayerSettings.first()
        val permittedRules = repo.permittedAppRules.first()

        preferencesSnapshot = prefs
        manualWindowSnapshot = manual
        schedulesSnapshot = schedules
        prayerSettingsSnapshot = prayerSettings
        antiBypassGuardEnabledCache = prefs.antiBypassGuardEnabled
        allowedExternalPackagesCache = FocusGuardEvaluator.resolveAllowedExternalPackages(appContext, permittedRules)
        activeImePackagesCache = FocusGuardEvaluator.resolveActiveImePackages(appContext)
        snapshotsHydrated = true
    }

    private fun ensureObserversStarted(appContext: Context) {
        if (observersStarted) return
        synchronized(hydrationLock) {
            if (observersStarted) return
            observersStarted = true
        }

        val repo = repository(appContext)
        scope.launch(Dispatchers.IO) {
            repo.manualWindow.collect { manual ->
                manualWindowSnapshot = manual
            }
        }
        scope.launch(Dispatchers.IO) {
            repo.schedules.collect { schedules ->
                schedulesSnapshot = schedules
            }
        }
        scope.launch(Dispatchers.IO) {
            repo.preferences.collect { prefs ->
                preferencesSnapshot = prefs
                antiBypassGuardEnabledCache = prefs.antiBypassGuardEnabled
            }
        }
        scope.launch(Dispatchers.IO) {
            repo.prayerSettings.collect { settings ->
                prayerSettingsSnapshot = settings
            }
        }
        scope.launch(Dispatchers.IO) {
            repo.permittedAppRules.collect { rules ->
                allowedExternalPackagesCache = FocusGuardEvaluator.resolveAllowedExternalPackages(appContext, rules)
            }
        }
    }

    private fun persistManualWindowAsync(appContext: Context, window: PersistedManualWindow) {
        manualWindowSnapshot = window
        scope.launch(Dispatchers.IO) {
            runCatching {
                repository(appContext).saveManualWindow(window)
            }
        }
    }

    private fun readBootCount(context: Context): Int = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)

    private fun startAmbientAudio(track: AmbientTrack) {
        audioJob?.cancel()
        audioJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val sampleRate = 22050
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(2048)

                val audioTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                audioTrack.play()
                val buffer = ShortArray(1024)
                var brownLast = 0.0
                var phase = 0.0
                try {
                    while (isActive) {
                        for (i in buffer.indices) {
                            val sample = when (track) {
                                AmbientTrack.NIGHT_RAIN -> {
                                    val white = Random.nextDouble() * 2.0 - 1.0
                                    brownLast = (brownLast + 0.08 * white) / 1.08
                                    (brownLast * 0.45 + white * 0.05) * 4500.0
                                }
                                AmbientTrack.BROWN_NOISE -> {
                                    val white = Random.nextDouble() * 2.0 - 1.0
                                    brownLast = (brownLast + 0.025 * white) / 1.025
                                    brownLast * 7000.0
                                }
                                AmbientTrack.VESPER_HUM -> {
                                    phase += 2.0 * Math.PI * 110.0 / sampleRate
                                    if (phase > 2.0 * Math.PI) phase -= 2.0 * Math.PI
                                    (sin(phase) * 0.7 + sin(phase * 1.5) * 0.3) * 2200.0
                                }
                                AmbientTrack.NONE -> 0.0
                            }
                            buffer[i] = sample.toInt()
                                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                .toShort()
                        }
                        audioTrack.write(buffer, 0, buffer.size)
                    }
                } finally {
                    runCatching {
                        audioTrack.stop()
                        audioTrack.release()
                    }
                }
            }
        }
    }

    private fun repository(context: Context): FocusRepository {
        val db = VesperFocusDatabase.getInstance(context)
        return FocusRepository(db.focusDao(), FocusPreferencesStore(context))
    }

    private fun formatUntilLabel(endTimeMillis: Long): String {
        val fmt = SimpleDateFormat("hh:mm a", Locale.US)
        return "Until ${fmt.format(Date(endTimeMillis))}"
    }
}
