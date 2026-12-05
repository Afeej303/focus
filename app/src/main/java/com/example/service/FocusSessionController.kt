package com.example.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.AppLog
import com.example.MainActivity
import com.example.R
import com.example.data.AllowedAppRuleEntity
import com.example.data.AppRule
import com.example.data.AppRuleMode
import com.example.data.CustomAllowedAppEntity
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/**
 * Process-wide focus enforcement coordinator backed by stateless wall-clock window
 * evaluation ([FocusWindowEngine] + [FocusWindowBoundaryCache]).
 *
 * - Hydrates DataStore and Room asynchronously without `runBlocking`; before hydration
 *   completes, evaluates against the synchronously mirrored last persisted window state.
 * - Maintains an always-on monotonic clock anchor (wall millis, elapsedRealtime, boot count)
 *   that is refreshed on every untampered evaluation and never cleared when a window ends.
 * - Pins the timezone on first run so device timezone changes never move any window.
 * - Conserves battery by stopping the 1-second UI loop when the screen is off, deduplicating
 *   window-end alarms, and polling UsageStats only when Accessibility Guard is not running
 *   and the screen is interactive.
 */
data class AppBlockNotice(
    val packageName: String,
    val appName: String,
    val mode: AppRuleMode,
    val limitMinutes: Int?,
    val usedMillisToday: Long,
    val isWebsiteBlock: Boolean = false,
    val blockedDomain: String? = null,
)

object FocusSessionController {

    private const val TAG = "FocusSessionController"
    private const val MIRROR_PREFS_NAME = "vesper_focus_window_mirror"
    private const val USAGE_POLL_INTERVAL_MS = 1_250L
    private const val DEGRADED_USAGE_POLL_INTERVAL_MS = 2_000L
    private const val UI_REFRESH_INTERVAL_MS = 1_000L
    private const val ENFORCE_COOLDOWN_MS = 350L
    private const val DATASTORE_ANCHOR_PERSIST_INTERVAL_MS = 30_000L
    private const val DEGRADED_GUARD_CHANNEL_ID = "vesper_degraded_guard_channel"
    private const val DEGRADED_GUARD_NOTIFICATION_ID = 1043

    private const val KEY_MANUAL_TITLE = "manual_title"
    private const val KEY_MANUAL_START = "manual_start"
    private const val KEY_MANUAL_END = "manual_end"
    private const val KEY_ANCHOR_WALL = "anchor_wall"
    private const val KEY_ANCHOR_ELAPSED = "anchor_elapsed"
    private const val KEY_ANCHOR_BOOT = "anchor_boot"
    private const val KEY_DISMISSED_UNTIL = "dismissed_until"
    private const val KEY_LAST_ACTIVE_TITLE = "last_active_title"
    private const val KEY_LAST_ACTIVE_START = "last_active_start"
    private const val KEY_LAST_ACTIVE_END = "last_active_end"
    private const val KEY_LAST_ACTIVE_SOURCE = "last_active_source"
    private const val KEY_PINNED_TZ = "pinned_tz"
    private const val KEY_AUTO_START_SCHEDULES = "auto_start_schedules"
    private const val KEY_APP_BLOCKING_ENABLED = "app_blocking_enabled"
    private const val KEY_BLOCK_INSTALLED_WEB_APPS = "block_installed_web_apps"
    private const val KEY_TIME_LOCK_MODE = "time_lock_mode"
    private const val KEY_TIME_LOCK_UNTIL = "time_lock_until"
    private const val KEY_TIME_LOCK_SETTINGS_PROTECTION = "time_lock_settings_protection"
    private const val KEY_WEB_GUARD_DETECTED_PREFIX = "web_guard_detected_"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateLock = Any()
    private val boundaryCache = FocusWindowBoundaryCache()
    private val usageCache = ForegroundUsageCache()
    private val inFlightUsageRefreshes = mutableSetOf<String>()

    private val _timerState = MutableStateFlow(ActiveTimerState())
    val timerState: StateFlow<ActiveTimerState> = _timerState.asStateFlow()

    private val _ambientTrack = MutableStateFlow(AmbientTrack.NONE)
    val ambientTrack: StateFlow<AmbientTrack> = _ambientTrack.asStateFlow()

    private val _overlayPermissionGranted = MutableStateFlow(false)
    val overlayPermissionGranted: StateFlow<Boolean> = _overlayPermissionGranted.asStateFlow()

    private val _accessibilityGuardEnabled = MutableStateFlow(false)
    val accessibilityGuardEnabled: StateFlow<Boolean> = _accessibilityGuardEnabled.asStateFlow()

    private val _accessibilityServiceRunning = MutableStateFlow(FocusGuardAccessibilityService.isRunning)
    val accessibilityServiceRunning: StateFlow<Boolean> = _accessibilityServiceRunning.asStateFlow()

    private val _usageAccessGranted = MutableStateFlow(false)
    val usageAccessGranted: StateFlow<Boolean> = _usageAccessGranted.asStateFlow()

    private val _autoTimeEnabled = MutableStateFlow(true)
    val autoTimeEnabled: StateFlow<Boolean> = _autoTimeEnabled.asStateFlow()

    private val _exactAlarmPermissionGranted = MutableStateFlow(true)
    val exactAlarmPermissionGranted: StateFlow<Boolean> = _exactAlarmPermissionGranted.asStateFlow()

    private val _deviceAdminActive = MutableStateFlow(false)
    val deviceAdminActive: StateFlow<Boolean> = _deviceAdminActive.asStateFlow()

    private val _webGuardEnabled = MutableStateFlow(false)
    val webGuardEnabled: StateFlow<Boolean> = _webGuardEnabled.asStateFlow()

    private val _webGuardRunning = MutableStateFlow(WebGuardService.isRunning)
    val webGuardRunning: StateFlow<Boolean> = _webGuardRunning.asStateFlow()

    private val _browserDetectionStatus = MutableStateFlow<Map<String, BrowserDetectionStatus>>(emptyMap())
    val browserDetectionStatus: StateFlow<Map<String, BrowserDetectionStatus>> = _browserDetectionStatus.asStateFlow()

    private val _installedBrowsers = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val installedBrowsers: StateFlow<List<Pair<String, String>>> = _installedBrowsers.asStateFlow()

    private val _isScreenInteractive = MutableStateFlow(true)
    val isScreenInteractive: StateFlow<Boolean> = _isScreenInteractive.asStateFlow()

    /** Non-null app name while the user is temporarily using a permitted external app. */
    private val _allowedAppPassThrough = MutableStateFlow<String?>(null)
    val allowedAppPassThrough: StateFlow<String?> = _allowedAppPassThrough.asStateFlow()

    /** Non-null when the user was just kicked back from a BLOCKED or DAILY_LIMIT-exceeded app. */
    private val _appBlockNotice = MutableStateFlow<AppBlockNotice?>(null)
    val appBlockNotice: StateFlow<AppBlockNotice?> = _appBlockNotice.asStateFlow()

    /** Non-null when the user was kicked back from an uninstall or lock-bypass screen during Time Lock. */
    private val _timeLockKickbackNotice = MutableStateFlow<String?>(null)
    val timeLockKickbackNotice: StateFlow<String?> = _timeLockKickbackNotice.asStateFlow()

    @Volatile
    private var mirrorLoaded: Boolean = false

    @Volatile
    private var snapshotsHydrated: Boolean = false

    @Volatile
    private var hydrationLaunched: Boolean = false

    @Volatile
    private var observersStarted: Boolean = false

    @Volatile
    private var autoTimeObserverRegistered: Boolean = false

    @Volatile
    private var manualWindowSnapshot: PersistedManualWindow = PersistedManualWindow()

    @Volatile
    private var lastPersistedActiveWindow: ActiveFocusWindow? = null

    @Volatile
    private var schedulesSnapshot: List<FocusScheduleEntity> = emptyList()

    @Volatile
    private var preferencesSnapshot: FocusPreferences = FocusPreferences()

    @Volatile
    private var prayerSettingsSnapshot: PrayerSettings = PrayerSettings()

    @Volatile
    private var pinnedTimeZoneIdSnapshot: String = ""

    @Volatile
    private var appBlockingEnabledCache: Boolean = true

    @Volatile
    private var blockInstalledWebAppsCache: Boolean = true

    @Volatile
    private var timeLockStateSnapshot: TimeLockState = TimeLockState()

    @Volatile
    private var allowedExternalPackagesCache: Set<String> = emptySet()

    @Volatile
    private var dialerAndEmergencyPackagesCache: Set<String> = emptySet()

    @Volatile
    private var resolvedSettingsPackagesCache: Set<String> = emptySet()

    @Volatile
    private var activeImePackagesCache: Set<String> = emptySet()

    @Volatile
    private var appRulesSnapshot: Map<String, AppRule> = emptyMap()

    @Volatile
    private var blockedDomainsSnapshot: Set<String> = emptySet()

    @Volatile
    private var permittedAppRulesSnapshot: List<AllowedAppRuleEntity> = emptyList()

    @Volatile
    private var customAllowedAppsSnapshot: List<CustomAllowedAppEntity> = emptyList()

    @Volatile
    private var trackedLimitedPackage: String? = null

    @Volatile
    private var lastObservedForegroundPackage: String? = null

    @Volatile
    private var degradedNotificationPosted: Boolean = false

    @Volatile
    private var lastEnforceElapsedMs: Long = 0L

    @Volatile
    private var lastDataStoreAnchorPersistElapsedMs: Long = -DATASTORE_ANCHOR_PERSIST_INTERVAL_MS

    @Volatile
    private var scheduledWindowEndMillis: Long = 0L

    private var screenStateReceiver: BroadcastReceiver? = null
    private var uiRefreshJob: Job? = null
    private var usageGuardJob: Job? = null
    private var dailyLimitCheckJob: Job? = null
    private var nextBoundaryWakeJob: Job? = null
    private var audioJob: Job? = null

    /**
     * Called on cold process start ([com.example.VesperFocusApplication.onCreate]) and when
     * services bind. Loads the synchronous last-persisted mirror immediately (no `runBlocking`),
     * kicks off async DataStore + Room hydration, and enforces any active window right away.
     */
    fun onProcessStart(context: Context) {
        val appContext = context.applicationContext
        _isScreenInteractive.value = readScreenInteractive(appContext)
        refreshGuardPermissionsOnly(appContext)
        registerAutoTimeObserverIfNeeded(appContext)
        ensureMirrorLoaded(appContext)
        hydrateSnapshotsAsync(appContext)
        syncEnforcementFromClock(appContext)
        syncDegradedModeState(appContext)
    }

    fun initialize(context: Context) {
        onProcessStart(context)
    }

    /**
     * Called from [FocusScheduleReceiver] on BOOT_COMPLETED, TIME_SET, TIMEZONE_CHANGED,
     * DATE_CHANGED, or any schedule/prayer/window-end alarm (already on Dispatchers.IO).
     */
    suspend fun onBootOrAlarmEvent(
        context: Context,
        resetScheduledAlarm: Boolean = false,
    ) {
        val appContext = context.applicationContext
        _isScreenInteractive.value = readScreenInteractive(appContext)
        ensureMirrorLoaded(appContext)
        boundaryCache.invalidate()
        if (resetScheduledAlarm) {
            scheduledWindowEndMillis = 0L
        }
        reloadSnapshotsFromDisk(appContext)
        ensureObserversStarted(appContext)
        refreshGuardPermissionsOnly(appContext)
        syncEnforcementFromClock(appContext)
        syncDegradedModeState(appContext)
    }

    fun getPinnedTimeZone(context: Context): TimeZone {
        val appContext = context.applicationContext
        ensureMirrorLoaded(appContext)
        val id = pinnedTimeZoneIdSnapshot.ifBlank { preferencesSnapshot.pinnedTimeZoneId }
        return FocusWindowEngine.resolvePinnedTimeZone(id)
    }

    /**
     * Returns the current anchor-corrected effective clock timestamp so daily usage windows
     * and 24-hour loosening delays cannot be shifted by wall-clock tampering.
     */
    fun getEffectiveNowMillis(context: Context): Long {
        return evaluateFocusWindowNow(context.applicationContext).clock.effectiveNowMillis
    }

    fun clearAppBlockNotice() {
        _appBlockNotice.value = null
    }

    fun clearTimeLockKickbackNotice() {
        _timeLockKickbackNotice.value = null
    }

    fun getResolvedSettingsPackages(): Set<String> = resolvedSettingsPackagesCache

    fun refreshDeviceAdminStatus(context: Context): Boolean {
        val active = AdminReceiver.isAdminActive(context.applicationContext)
        _deviceAdminActive.value = active
        return active
    }

    /**
     * Single stateless source of truth: checks the current wall + monotonic clock against
     * all enabled schedules, prayer windows, and the persisted manual session (or the last
     * persisted window state while async hydration is still in flight).
     */
    fun isFocusActiveNow(context: Context): Boolean {
        return evaluateFocusWindowNow(context).isActive
    }

    /**
     * Evaluates the currently active window (if any) using the boundary cache and pinned
     * timezone, refreshing the always-on monotonic clock anchor on every untampered check.
     */
    fun evaluateFocusWindowNow(context: Context): FocusWindowEvaluation {
        val appContext = context.applicationContext
        ensureMirrorLoaded(appContext)
        if (!snapshotsHydrated) {
            hydrateSnapshotsAsync(appContext)
        }

        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = readBootCount(appContext)
        val currentManual = manualWindowSnapshot
        val pinnedTz = getPinnedTimeZone(appContext)

        val evaluation = if (snapshotsHydrated) {
            boundaryCache.evaluate(
                nowWallMillis = nowWall,
                nowElapsedMillis = nowElapsed,
                manualWindow = currentManual,
                schedules = schedulesSnapshot,
                autoStartSchedules = preferencesSnapshot.autoStartSchedules,
                prayerSettings = prayerSettingsSnapshot,
                currentBootCount = bootCount,
                timeZone = pinnedTz,
            )
        } else {
            // Hydration is still in flight: evaluate against the last persisted window state
            // rather than assuming no window is active.
            evaluatePreHydrationMirror(
                nowWallMillis = nowWall,
                nowElapsedMillis = nowElapsed,
                bootCount = bootCount,
                manualWindow = currentManual,
                lastActive = lastPersistedActiveWindow,
            )
        }

        if (evaluation.clock.tampered) {
            AppLog.w(TAG) {
                "Clock tampering detected; ignoring device wall clock and enforcing monotonic anchor time."
            }
        }

        // Always keep the persisted monotonic clock anchor alive — refresh on every untampered
        // evaluation and never clear it when a window ends.
        var updatedManual = FocusWindowEngine.refreshAnchorIfUntampered(
            current = currentManual,
            clock = evaluation.clock,
            nowWallMillis = nowWall,
            nowElapsedMillis = nowElapsed,
            currentBootCount = bootCount,
        )

        // Clear only expired manual window start/end bounds (keeping the clock anchor intact!)
        val effectiveNow = evaluation.clock.effectiveNowMillis
        val manualExpired = updatedManual.hasActiveManualBounds && effectiveNow >= updatedManual.endTimeMillis
        val dismissedExpired = updatedManual.dismissedUntilMillis > 0L && effectiveNow >= updatedManual.dismissedUntilMillis
        if (manualExpired || dismissedExpired) {
            updatedManual = updatedManual.copy(
                startTimeMillis = if (manualExpired) 0L else updatedManual.startTimeMillis,
                endTimeMillis = if (manualExpired) 0L else updatedManual.endTimeMillis,
                dismissedUntilMillis = if (dismissedExpired) 0L else updatedManual.dismissedUntilMillis,
            )
        }

        val activeWindowChanged = evaluation.activeWindow != lastPersistedActiveWindow
        if (snapshotsHydrated || evaluation.activeWindow != null) {
            lastPersistedActiveWindow = evaluation.activeWindow
        }

        val boundsChanged = updatedManual.startTimeMillis != currentManual.startTimeMillis ||
            updatedManual.endTimeMillis != currentManual.endTimeMillis ||
            updatedManual.dismissedUntilMillis != currentManual.dismissedUntilMillis
        val anchorChanged = updatedManual.clockAnchorWallMillis != currentManual.clockAnchorWallMillis ||
            updatedManual.clockAnchorElapsedMillis != currentManual.clockAnchorElapsedMillis ||
            updatedManual.clockAnchorBootCount != currentManual.clockAnchorBootCount

        if (boundsChanged || anchorChanged || activeWindowChanged) {
            manualWindowSnapshot = updatedManual
            writeMirrorSync(appContext, updatedManual, lastPersistedActiveWindow)

            val shouldFlushDataStore = boundsChanged ||
                !currentManual.hasClockAnchor ||
                evaluation.clock.rebooted ||
                (anchorChanged && abs(nowElapsed - lastDataStoreAnchorPersistElapsedMs) >= DATASTORE_ANCHOR_PERSIST_INTERVAL_MS)
            if (shouldFlushDataStore) {
                lastDataStoreAnchorPersistElapsedMs = nowElapsed
                persistManualWindowToDataStoreAsync(appContext, updatedManual)
            }
        }

        return evaluation
    }

    private fun evaluatePreHydrationMirror(
        nowWallMillis: Long,
        nowElapsedMillis: Long,
        bootCount: Int,
        manualWindow: PersistedManualWindow,
        lastActive: ActiveFocusWindow?,
    ): FocusWindowEvaluation {
        val clock = FocusWindowEngine.evaluateClock(
            nowWallMillis = nowWallMillis,
            nowElapsedMillis = nowElapsedMillis,
            anchorWallMillis = manualWindow.clockAnchorWallMillis,
            anchorElapsedMillis = manualWindow.clockAnchorElapsedMillis,
            anchorBootCount = manualWindow.clockAnchorBootCount,
            currentBootCount = bootCount,
        )
        val effectiveNow = clock.effectiveNowMillis
        val candidates = mutableListOf<ActiveFocusWindow>()

        if (manualWindow.hasActiveManualBounds &&
            effectiveNow >= manualWindow.startTimeMillis &&
            effectiveNow < manualWindow.endTimeMillis
        ) {
            candidates.add(
                ActiveFocusWindow(
                    title = manualWindow.title.ifBlank { "Deep Work" },
                    startTimeMillis = manualWindow.startTimeMillis,
                    endTimeMillis = manualWindow.endTimeMillis,
                    source = FocusWindowSource.MANUAL,
                )
            )
        }

        if (lastActive != null &&
            effectiveNow >= lastActive.startTimeMillis &&
            effectiveNow < lastActive.endTimeMillis &&
            lastActive.endTimeMillis > manualWindow.dismissedUntilMillis
        ) {
            candidates.add(lastActive)
        }

        val active = candidates.maxByOrNull { it.endTimeMillis }
        return FocusWindowEvaluation(
            activeWindow = active,
            clock = clock,
            nextBoundaryMillis = active?.endTimeMillis ?: Long.MAX_VALUE,
            fromCache = false,
        )
    }

    /**
     * Evaluates [evaluateFocusWindowNow] and aligns UI timer state (computed from end timestamp),
     * [FocusOverlayService], screen receiver, deduplicated window-end alarm, and conditional
     * UsageStats fallback monitor with the stateless truth.
     */
    fun syncEnforcementFromClock(
        context: Context,
        startOverlayIfActive: Boolean = true,
    ): Boolean {
        val appContext = context.applicationContext
        val evaluation = evaluateFocusWindowNow(appContext)
        val activeWindow = evaluation.activeWindow
        val pinnedTz = getPinnedTimeZone(appContext)

        if (activeWindow != null) {
            val remainingSeconds = FocusWindowEngine.remainingSecondsFor(
                window = activeWindow,
                effectiveNowMillis = evaluation.clock.effectiveNowMillis,
            )
            val totalSeconds = ((activeWindow.durationMillis + 999L) / 1_000L)
                .toInt()
                .coerceAtLeast(remainingSeconds.coerceAtLeast(60))
            val untilLabel = formatUntilLabel(activeWindow.endTimeMillis, pinnedTz)

            _timerState.value = ActiveTimerState(
                sessionTitle = activeWindow.title,
                remainingSeconds = remainingSeconds,
                maxSeconds = totalSeconds,
                isActive = true,
                untilLabel = untilLabel,
            )

            // Schedule window-end alarm ONLY when the active window's end time changes
            if (activeWindow.endTimeMillis != scheduledWindowEndMillis) {
                FocusScheduleScheduler.scheduleWindowEndAlarm(appContext, activeWindow.endTimeMillis)
                scheduledWindowEndMillis = activeWindow.endTimeMillis
            }

            updateScreenReceiverRegistration(appContext)
            val interactive = readScreenInteractive(appContext)
            _isScreenInteractive.value = interactive
            if (interactive) {
                ensureUiRefreshLoopRunning(appContext)
                ensureUsageAccessGuardRunningIfNeeded(appContext)
            } else {
                stopUiRefreshLoop()
                stopUsageAccessGuard()
            }
            updateDegradedGuardNotification(appContext, show = isDegradedModeActive(appContext))
            cancelNextBoundaryWakeJob()

            if (startOverlayIfActive && !FocusOverlayService.isRunning) {
                val started = FocusOverlayService.startOrUpdate(appContext)
                if (!started) {
                    // Android 15+ may block background FGS starts when exact-alarm permission
                    // isn't granted yet; launching MainActivity is exempt under
                    // SYSTEM_ALERT_WINDOW / AccessibilityService and immediately shows the overlay.
                    launchMainActivityToFront(appContext)
                }
            }
            return true
        } else {
            stopUiRefreshLoop()
            _allowedAppPassThrough.value = null
            stopAmbientAudio()
            if (scheduledWindowEndMillis != 0L) {
                FocusScheduleScheduler.cancelWindowEndAlarm(appContext)
                scheduledWindowEndMillis = 0L
            }

            disableExpiredOneTimeSchedulesAsync(appContext, evaluation.clock.effectiveNowMillis)

            val prefs = preferencesSnapshot
            _timerState.update { current ->
                if (current.isActive) {
                    ActiveTimerState(
                        sessionTitle = prefs.activeSessionTitle,
                        remainingSeconds = (prefs.customDurationMinutes.coerceAtLeast(1) * 60),
                        maxSeconds = (prefs.customDurationMinutes.coerceAtLeast(1) * 60),
                        isActive = false,
                        untilLabel = prefs.activeSessionUntilLabel,
                    )
                } else if (current.maxSeconds <= 0) {
                    ActiveTimerState(
                        sessionTitle = prefs.activeSessionTitle,
                        remainingSeconds = prefs.activeSessionRemainingSeconds.coerceAtLeast(60),
                        maxSeconds = prefs.activeSessionMaxSeconds.coerceAtLeast(60),
                        isActive = false,
                        untilLabel = prefs.activeSessionUntilLabel,
                    )
                } else {
                    current.copy(isActive = false)
                }
            }
            FocusOverlayService.stop(appContext)
            scheduleNextBoundaryWakeJob(appContext)
            syncDegradedModeState(appContext)
            return false
        }
    }

    fun onAccessibilityGuardStateChanged(context: Context, running: Boolean) {
        val appContext = context.applicationContext
        _accessibilityServiceRunning.value = running && FocusGuardAccessibilityService.isRunning
        _accessibilityGuardEnabled.value = running || FocusGuardEvaluator.isAccessibilityGuardEnabled(appContext)
        syncDegradedModeState(appContext)
    }

    fun onWebGuardStateChanged(context: Context, running: Boolean) {
        val appContext = context.applicationContext
        _webGuardRunning.value = running && WebGuardService.isRunning
        _webGuardEnabled.value = running || FocusGuardEvaluator.isWebGuardEnabled(appContext)
        updateScreenReceiverRegistration(appContext)
        refreshInstalledBrowsers(appContext)
    }

    fun refreshInstalledBrowsers(context: Context) {
        val appContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val browsers = WebGuardService.resolveInstalledBrowsers(appContext)
            _installedBrowsers.value = browsers
            val sp = appContext.getSharedPreferences(MIRROR_PREFS_NAME, Context.MODE_PRIVATE)
            val updatedMap = linkedMapOf<String, BrowserDetectionStatus>()
            updatedMap.putAll(_browserDetectionStatus.value)
            browsers.forEach { (pkg, _) ->
                if (!updatedMap.containsKey(pkg)) {
                    val savedTs = sp.getLong(KEY_WEB_GUARD_DETECTED_PREFIX + pkg, 0L)
                    updatedMap[pkg] = BrowserDetectionStatus(
                        packageName = pkg,
                        addressBarDetected = savedTs > 0L,
                        lastDetectedAtMillis = savedTs.takeIf { it > 0L },
                    )
                }
            }
            _browserDetectionStatus.value = updatedMap
        }
    }

    fun recordBrowserAddressBarDetected(context: Context, browserPackage: String) {
        if (browserPackage.isBlank()) return
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        val prev = _browserDetectionStatus.value[browserPackage]
        // Avoid redundant writes within 15 seconds while still updating immediately on first detection
        if (prev != null && prev.addressBarDetected && prev.lastDetectedAtMillis != null &&
            (now - prev.lastDetectedAtMillis) < 15_000L
        ) {
            return
        }
        val status = BrowserDetectionStatus(
            packageName = browserPackage,
            addressBarDetected = true,
            lastDetectedAtMillis = now,
        )
        _browserDetectionStatus.update { current -> current + (browserPackage to status) }
        val sp = appContext.getSharedPreferences(MIRROR_PREFS_NAME, Context.MODE_PRIVATE)
        sp.edit().putLong(KEY_WEB_GUARD_DETECTED_PREFIX + browserPackage, now).apply()
    }

    fun hasAnyBlockableWebsite(): Boolean {
        return WebGuardEngine.hasAnyBlockableDomain(
            appBlockingEnabled = appBlockingEnabledCache,
            appRulesByPackage = appRulesSnapshot,
            customBlockedDomains = blockedDomainsSnapshot,
        )
    }

    /**
     * Evaluates a normalized host detected by [WebGuardService] on the main thread WITHOUT
     * calling `UsageStatsManager.queryEvents` on the main thread (uses [ForegroundUsageCache]
     * and schedules an async IO refresh when stale). Browser web time never counts toward any
     * app's daily limit.
     */
    fun onWebGuardHostDetected(
        context: Context,
        browserPackage: String,
        detectedHost: String?,
    ): BlockDecision {
        if (detectedHost.isNullOrBlank()) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }
        val appContext = context.applicationContext
        val evaluation = evaluateFocusWindowNow(appContext)
        val effectiveNow = evaluation.clock.effectiveNowMillis
        val nowElapsed = SystemClock.elapsedRealtime()
        val pinnedTz = getPinnedTimeZone(appContext)
        val midnightMillis = AppRulePolicyEngine.localMidnightMillis(effectiveNow, pinnedTz)

        val webDecision = WebGuardEngine.evaluateWebsiteBlock(
            rawUrlOrHost = detectedHost,
            appBlockingEnabled = appBlockingEnabledCache,
            appRulesByPackage = appRulesSnapshot,
            customBlockedDomains = blockedDomainsSnapshot,
            usedTodayMillisProvider = { pkg ->
                val estimated = usageCache.getEstimatedUsedMillis(
                    packageName = pkg,
                    nowElapsedMillis = nowElapsed,
                    currentMidnightMillis = midnightMillis,
                )
                if (usageCache.needsRefresh(pkg, nowElapsed, midnightMillis)) {
                    refreshDailyUsageInBackground(appContext, pkg)
                }
                estimated
            },
        )

        if (!webDecision.shouldBlock) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }
        val ruleMode = when (webDecision.source) {
            WebBlockSource.APP_RULE_DAILY_LIMIT_REACHED -> AppRuleMode.DAILY_LIMIT
            else -> AppRuleMode.BLOCKED
        }
        return BlockDecision(
            shouldBlock = true,
            reason = BlockReason.WEB_BLOCKED,
            blockedPackageName = webDecision.matchedAppPackage ?: browserPackage,
            ruleMode = ruleMode,
            limitMinutes = webDecision.limitMinutes,
            usedMillisToday = webDecision.usedMillisToday,
            blockedSite = webDecision.matchedDomain ?: detectedHost,
        )
    }

    fun refreshOverlayPermission(context: Context): Boolean {
        val appContext = context.applicationContext
        val granted = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
        _overlayPermissionGranted.value = granted
        if (granted && isFocusActiveNow(appContext) && !FocusOverlayService.isRunning) {
            FocusOverlayService.startOrUpdate(appContext)
        }
        return granted
    }

    fun refreshGuardPermissions(context: Context) {
        val appContext = context.applicationContext
        refreshGuardPermissionsOnly(appContext)
        syncEnforcementFromClock(appContext)
        syncDegradedModeState(appContext)
    }

    private fun refreshGuardPermissionsOnly(appContext: Context) {
        _overlayPermissionGranted.value = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
        _accessibilityServiceRunning.value = FocusGuardAccessibilityService.isRunning
        _accessibilityGuardEnabled.value = FocusGuardEvaluator.isAccessibilityGuardEnabled(appContext)
        _webGuardRunning.value = WebGuardService.isRunning
        _webGuardEnabled.value = FocusGuardEvaluator.isWebGuardEnabled(appContext)
        _usageAccessGranted.value = FocusGuardEvaluator.isUsageAccessGranted(appContext)
        _autoTimeEnabled.value = FocusGuardEvaluator.isAutoTimeEnabled(appContext)
        _exactAlarmPermissionGranted.value = FocusScheduleScheduler.canScheduleExactAlarms(appContext)
        _deviceAdminActive.value = AdminReceiver.isAdminActive(appContext)
        dialerAndEmergencyPackagesCache = FocusGuardEvaluator.resolveDialerAndEmergencyPackages(appContext)
        resolvedSettingsPackagesCache = FocusGuardEvaluator.resolveDateSettingsPackages(appContext)
        activeImePackagesCache = FocusGuardEvaluator.resolveActiveImePackages(appContext)
        refreshInstalledBrowsers(appContext)
    }

    fun refreshAllowedPackages(context: Context) {
        val appContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val repo = repository(appContext)
            val customAllowed = repo.customAllowedApps.first()
            val prefs = repo.preferences.first()
            permittedAppRulesSnapshot = emptyList()
            customAllowedAppsSnapshot = customAllowed
            preferencesSnapshot = prefs
            appBlockingEnabledCache = prefs.appBlockingEnabled
            blockInstalledWebAppsCache = prefs.blockInstalledWebApps
            dialerAndEmergencyPackagesCache = FocusGuardEvaluator.resolveDialerAndEmergencyPackages(appContext)
            resolvedSettingsPackagesCache = FocusGuardEvaluator.resolveDateSettingsPackages(appContext)
            allowedExternalPackagesCache = FocusGuardEvaluator.resolveAllowedExternalPackages(
                context = appContext,
                customAllowedApps = customAllowed,
            )
            activeImePackagesCache = FocusGuardEvaluator.resolveActiveImePackages(appContext)
        }
    }

    fun setAppBlockingEnabledCache(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        appBlockingEnabledCache = enabled
        preferencesSnapshot = preferencesSnapshot.copy(appBlockingEnabled = enabled)
        if (!enabled) {
            cancelDailyLimitCheck(appContext)
        }
        writeMirrorSync(appContext, manualWindowSnapshot, lastPersistedActiveWindow)
        syncDegradedModeState(appContext)
    }

    fun setBlockInstalledWebAppsCache(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        blockInstalledWebAppsCache = enabled
        preferencesSnapshot = preferencesSnapshot.copy(blockInstalledWebApps = enabled)
        writeMirrorSync(appContext, manualWindowSnapshot, lastPersistedActiveWindow)
    }

    fun updateTimeLockStateCache(context: Context, state: TimeLockState) {
        val appContext = context.applicationContext
        timeLockStateSnapshot = state
        writeMirrorSync(appContext, manualWindowSnapshot, lastPersistedActiveWindow)
        syncDegradedModeState(appContext)
        WebGuardService.refreshMonitoredPackagesIfRunning()
    }

    /**
     * Evaluates a foreground package transition from [FocusGuardAccessibilityService]
     * (`TYPE_WINDOW_STATE_CHANGED`, zero screen content reading) strictly WITHOUT calling
     * `UsageStatsManager.queryEvents` on the main thread:
     * 1. Checks active focus window and fail-closed AUTO_TIME live (active focus window takes
     *    priority so Settings remains blocked when AUTO_TIME is off mid-window).
     * 2. Applies any due 24-hour loosening changes using the anchor-corrected clock.
     * 3. Reads per-package used-today from [ForegroundUsageCache] (extrapolated via
     *    `elapsedRealtime`) and triggers an asynchronous `Dispatchers.IO` refresh when stale.
     * 4. If allowed and the app has a DAILY_LIMIT, schedules a single delayed check (zero
     *    continuous polling), cancelling it if the user leaves the app or turns the screen off.
     */
    fun onAccessibilityWindowStateChanged(
        context: Context,
        packageName: String?,
        className: String? = null,
    ): BlockDecision {
        val appContext = context.applicationContext
        if (packageName.isNullOrBlank()) {
            return BlockDecision(shouldBlock = false, reason = BlockReason.NONE)
        }

        val autoTimeOn = FocusGuardEvaluator.isAutoTimeEnabled(appContext)
        _autoTimeEnabled.value = autoTimeOn

        val evaluation = evaluateFocusWindowNow(appContext)
        if (evaluation.isActive && !FocusOverlayService.isRunning) {
            syncEnforcementFromClock(appContext)
        }
        val effectiveNow = evaluation.clock.effectiveNowMillis
        val activeTimeLock = activeTimeLockStateOrResetIfExpired(appContext, effectiveNow)
        val isTimeLockActive = TimeLockEngine.isActive(activeTimeLock, effectiveNow)
        val nowElapsed = SystemClock.elapsedRealtime()
        val pinnedTz = getPinnedTimeZone(appContext)
        val midnightMillis = AppRulePolicyEngine.localMidnightMillis(effectiveNow, pinnedTz)

        val isTransientSystemUiOrIme = packageName == "com.android.systemui" ||
            packageName in activeImePackagesCache
        if (!isTransientSystemUiOrIme) {
            lastObservedForegroundPackage = packageName
            usageCache.onForegroundPackageChanged(
                newForegroundPackage = packageName,
                nowElapsedMillis = nowElapsed,
                currentMidnightMillis = midnightMillis,
            )
        }

        var cachedUsedForPackage: Long? = null
        val decision = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = packageName,
            ownPackageName = appContext.packageName,
            allowedExternalPackages = allowedExternalPackagesCache,
            activeImePackages = activeImePackagesCache,
            isFocusActive = evaluation.isActive,
            appBlockingEnabled = appBlockingEnabledCache,
            autoTimeEnabled = autoTimeOn,
            dialerAndEmergencyPackages = dialerAndEmergencyPackagesCache,
            resolvedSettingsPackages = resolvedSettingsPackagesCache,
            appRulesByPackage = appRulesSnapshot,
            usedTodayMillisProvider = { pkg ->
                val estimated = usageCache.getEstimatedUsedMillis(
                    packageName = pkg,
                    nowElapsedMillis = nowElapsed,
                    currentMidnightMillis = midnightMillis,
                )
                cachedUsedForPackage = estimated
                if (usageCache.needsRefresh(pkg, nowElapsed, midnightMillis)) {
                    refreshDailyUsageInBackground(appContext, pkg)
                }
                estimated
            },
            className = className,
            isTimeLockActive = isTimeLockActive,
            blockInstalledWebApps = blockInstalledWebAppsCache,
            settingsProtection = activeTimeLock.settingsProtection,
            webGuardRunning = WebGuardService.isRunning,
        )

        if (decision.shouldBlock) {
            cancelDailyLimitCheck(appContext)
            return decision
        }

        // Single-shot delayed check for DAILY_LIMIT apps (never continuous polling)
        val rule = appRulesSnapshot[packageName]
        if (autoTimeOn && appBlockingEnabledCache && rule != null && rule.mode == AppRuleMode.DAILY_LIMIT) {
            val usedToday = cachedUsedForPackage ?: usageCache.getEstimatedUsedMillis(
                packageName = packageName,
                nowElapsedMillis = nowElapsed,
                currentMidnightMillis = midnightMillis,
            )
            if (usageCache.needsRefresh(packageName, nowElapsed, midnightMillis)) {
                refreshDailyUsageInBackground(appContext, packageName)
            }
            val remainingMillis = AppRulePolicyEngine.remainingDailyLimitMillis(usedToday, rule.limitMinutes)
            if (remainingMillis <= 0L) {
                cancelDailyLimitCheck(appContext)
                return BlockDecision(
                    shouldBlock = true,
                    reason = BlockReason.APP_RULE_DAILY_LIMIT_REACHED,
                    blockedPackageName = packageName,
                    ruleMode = AppRuleMode.DAILY_LIMIT,
                    limitMinutes = rule.limitMinutes,
                    usedMillisToday = usedToday,
                )
            }
            scheduleSingleDailyLimitCheck(
                appContext = appContext,
                packageName = packageName,
                remainingMillis = remainingMillis,
            )
        } else if (packageName != appContext.packageName && !isTransientSystemUiOrIme) {
            // User switched away from the limited app -> cancel pending check immediately
            cancelDailyLimitCheck(appContext)
        }

        return decision
    }

    /**
     * Stateless foreground-package check called on background UsageStats fallback polls
     * (always invoked on Dispatchers.IO).
     */
    fun shouldBlockForegroundPackage(context: Context, packageName: String?): Boolean {
        return evaluateForegroundBlockDecision(context, packageName).shouldBlock
    }

    private fun evaluateForegroundBlockDecision(
        context: Context,
        packageName: String?,
        forceFreshUsageQuery: Boolean = false,
    ): BlockDecision {
        val appContext = context.applicationContext
        val autoTimeOn = FocusGuardEvaluator.isAutoTimeEnabled(appContext)
        _autoTimeEnabled.value = autoTimeOn

        val evaluation = evaluateFocusWindowNow(appContext)
        val effectiveNow = evaluation.clock.effectiveNowMillis
        val activeTimeLock = activeTimeLockStateOrResetIfExpired(appContext, effectiveNow)
        val isTimeLockActive = TimeLockEngine.isActive(activeTimeLock, effectiveNow)
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val pinnedTz = getPinnedTimeZone(appContext)
        val midnightMillis = AppRulePolicyEngine.localMidnightMillis(effectiveNow, pinnedTz)

        if (!packageName.isNullOrBlank() &&
            packageName != "com.android.systemui" &&
            packageName !in activeImePackagesCache
        ) {
            lastObservedForegroundPackage = packageName
            usageCache.onForegroundPackageChanged(
                newForegroundPackage = packageName,
                nowElapsedMillis = nowElapsed,
                currentMidnightMillis = midnightMillis,
            )
        }

        return FocusGuardEvaluator.evaluatePackageBlock(
            packageName = packageName,
            ownPackageName = appContext.packageName,
            allowedExternalPackages = allowedExternalPackagesCache,
            activeImePackages = activeImePackagesCache,
            isFocusActive = evaluation.isActive,
            appBlockingEnabled = appBlockingEnabledCache,
            autoTimeEnabled = autoTimeOn,
            dialerAndEmergencyPackages = dialerAndEmergencyPackagesCache,
            resolvedSettingsPackages = resolvedSettingsPackagesCache,
            appRulesByPackage = appRulesSnapshot,
            usedTodayMillisProvider = { pkg ->
                if (forceFreshUsageQuery || usageCache.needsRefresh(pkg, nowElapsed, midnightMillis)) {
                    val queried = InstalledLauncherAppsLoader.computeUsedTodayMillis(
                        context = appContext,
                        targetPackage = pkg,
                        effectiveNowMillis = effectiveNow,
                        nowWallMillis = nowWall,
                        pinnedTimeZone = pinnedTz,
                    )
                    usageCache.updateFromQuery(
                        packageName = pkg,
                        queriedUsedMillis = queried,
                        queryElapsedMillis = SystemClock.elapsedRealtime(),
                        dayMidnightMillis = midnightMillis,
                        isCurrentlyForeground = (lastObservedForegroundPackage == pkg && _isScreenInteractive.value),
                    )
                    queried
                } else {
                    usageCache.getEstimatedUsedMillis(
                        packageName = pkg,
                        nowElapsedMillis = nowElapsed,
                        currentMidnightMillis = midnightMillis,
                    )
                }
            },
            isTimeLockActive = isTimeLockActive,
            blockInstalledWebApps = blockInstalledWebAppsCache,
            settingsProtection = activeTimeLock.settingsProtection,
            webGuardRunning = WebGuardService.isRunning,
        )
    }

    /**
     * Unified kickback handler for fail-closed auto-time restriction, Time Lock anti-tamper
     * protection, active focus sessions, and per-app BLOCKED / DAILY_LIMIT blocks.
     */
    fun enforceBlockDecision(
        context: Context,
        decision: BlockDecision,
        launchAppToFront: Boolean = true,
    ) {
        val appContext = context.applicationContext
        if (!decision.shouldBlock) return
        val now = SystemClock.elapsedRealtime()
        if (!launchAppToFront || decision.reason != BlockReason.TIME_LOCK_PROTECTED) {
            if (now - lastEnforceElapsedMs < ENFORCE_COOLDOWN_MS) return
        }
        lastEnforceElapsedMs = now

        when (decision.reason) {
            BlockReason.AUTO_TIME_DISABLED -> {
                _allowedAppPassThrough.value = null
                _appBlockNotice.value = null
                launchMainActivityToFront(appContext)
            }
            BlockReason.TIME_LOCK_PROTECTED -> {
                _allowedAppPassThrough.value = null
                _appBlockNotice.value = null
                val effectiveNow = getEffectiveNowMillis(appContext)
                val remaining = TimeLockEngine.formatDurationRemaining(
                    TimeLockEngine.remainingLockMillis(timeLockStateSnapshot, effectiveNow),
                )
                val noticeText = appContext.getString(
                    R.string.time_lock_protected_kickback_notice,
                    remaining,
                )
                _timeLockKickbackNotice.value = noticeText
                if (launchAppToFront) {
                    if (isFocusActiveNow(appContext)) {
                        val hasOverlay = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
                        _overlayPermissionGranted.value = hasOverlay
                        if (hasOverlay && !FocusOverlayService.isRunning) {
                            FocusOverlayService.startOrUpdate(appContext)
                        }
                    }
                    launchMainActivityToFront(appContext)
                } else {
                    Handler(Looper.getMainLooper()).post {
                        runCatching {
                            Toast.makeText(appContext, noticeText, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            BlockReason.FOCUS_SESSION -> {
                _allowedAppPassThrough.value = null
                val hasOverlay = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
                _overlayPermissionGranted.value = hasOverlay
                if (hasOverlay && !FocusOverlayService.isRunning) {
                    FocusOverlayService.startOrUpdate(appContext)
                }
                launchMainActivityToFront(appContext)
            }
            BlockReason.APP_RULE_BLOCKED,
            BlockReason.APP_RULE_DAILY_LIMIT_REACHED -> {
                val pkg = decision.blockedPackageName.orEmpty()
                val label = InstalledLauncherAppsLoader.resolveAppLabel(appContext, pkg)
                _appBlockNotice.value = AppBlockNotice(
                    packageName = pkg,
                    appName = label,
                    mode = decision.ruleMode ?: AppRuleMode.BLOCKED,
                    limitMinutes = decision.limitMinutes,
                    usedMillisToday = decision.usedMillisToday,
                )
                launchMainActivityToFront(appContext)
            }
            BlockReason.WEB_BLOCKED -> {
                _allowedAppPassThrough.value = null
                val siteName = decision.blockedSite.orEmpty()
                _appBlockNotice.value = AppBlockNotice(
                    packageName = decision.blockedPackageName.orEmpty(),
                    appName = siteName,
                    mode = decision.ruleMode ?: AppRuleMode.BLOCKED,
                    limitMinutes = decision.limitMinutes,
                    usedMillisToday = decision.usedMillisToday,
                    isWebsiteBlock = true,
                    blockedDomain = siteName,
                )
                if (isFocusActiveNow(appContext)) {
                    val hasOverlay = runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
                    _overlayPermissionGranted.value = hasOverlay
                    if (hasOverlay && !FocusOverlayService.isRunning) {
                        FocusOverlayService.startOrUpdate(appContext)
                    }
                }
                launchMainActivityToFront(appContext)
            }
            BlockReason.NONE -> Unit
        }
    }

    fun enforceReturnToLock(context: Context) {
        val appContext = context.applicationContext
        val autoTimeOn = FocusGuardEvaluator.isAutoTimeEnabled(appContext)
        _autoTimeEnabled.value = autoTimeOn
        val focusActive = isFocusActiveNow(appContext)
        if (!autoTimeOn && !focusActive) {
            enforceBlockDecision(
                appContext,
                BlockDecision(shouldBlock = true, reason = BlockReason.AUTO_TIME_DISABLED),
            )
            return
        }
        if (!focusActive) return
        enforceBlockDecision(
            appContext,
            BlockDecision(shouldBlock = true, reason = BlockReason.FOCUS_SESSION),
        )
    }

    private fun launchMainActivityToFront(appContext: Context) {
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
        ensureMirrorLoaded(appContext)

        val cleanMinutes = minutes.coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES)
        val totalMillis = cleanMinutes * 60_000L
        val sessionName = title?.takeIf { it.isNotBlank() } ?: when (cleanMinutes) {
            15 -> "Quick Focus"
            25 -> "Classic Pomodoro"
            45 -> "Focus Sprint"
            90 -> "Deep Work"
            else -> "Deep Work"
        }

        val evaluation = evaluateFocusWindowNow(appContext)
        val effectiveNow = evaluation.clock.effectiveNowMillis
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val bootCount = readBootCount(appContext)
        val endMillis = effectiveNow + totalMillis
        val pinnedTz = getPinnedTimeZone(appContext)
        val untilLabel = formatUntilLabel(endMillis, pinnedTz)

        val currentManual = manualWindowSnapshot
        val anchored = FocusWindowEngine.refreshAnchorIfUntampered(
            current = currentManual,
            clock = evaluation.clock,
            nowWallMillis = nowWall,
            nowElapsedMillis = nowElapsed,
            currentBootCount = bootCount,
        )
        val persisted = anchored.copy(
            title = sessionName,
            startTimeMillis = effectiveNow,
            endTimeMillis = endMillis,
            dismissedUntilMillis = 0L,
        )

        boundaryCache.invalidate()
        persistManualWindowNow(appContext, persisted)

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
        val pinnedTz = getPinnedTimeZone(appContext)
        val untilLabel = formatUntilLabel(mergedEnd, pinnedTz)

        val anchored = FocusWindowEngine.refreshAnchorIfUntampered(
            current = manualWindowSnapshot,
            clock = evaluation.clock,
            nowWallMillis = nowWall,
            nowElapsedMillis = nowElapsed,
            currentBootCount = bootCount,
        )
        val persisted = anchored.copy(
            title = title,
            startTimeMillis = mergedStart,
            endTimeMillis = mergedEnd,
            dismissedUntilMillis = 0L,
        )

        boundaryCache.invalidate()
        persistManualWindowNow(appContext, persisted)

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

    fun setPreviewDuration(context: Context, minutes: Int) {
        val cleanMinutes = minutes.coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES)
        val totalSeconds = cleanMinutes * 60
        val title = when (cleanMinutes) {
            15 -> "Quick Focus"
            25 -> "Classic Pomodoro"
            45 -> "Focus Sprint"
            60 -> "Deep Focus"
            90 -> "Deep Work"
            else -> "Deep Work"
        }
        _timerState.update { current ->
            if (current.isActive) {
                current
            } else {
                current.copy(
                    sessionTitle = title,
                    remainingSeconds = totalSeconds,
                    maxSeconds = totalSeconds,
                )
            }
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

    /**
     * Programmatically ends the active focus session while preserving the always-on
     * monotonic clock anchor. Intentionally kept unwired from the UI.
     */
    fun endFocusSession(context: Context) {
        val appContext = context.applicationContext
        val evaluation = evaluateFocusWindowNow(appContext)
        val dismissedUntil = evaluation.activeWindow?.endTimeMillis ?: 0L
        val currentManual = manualWindowSnapshot

        val cleared = currentManual.copy(
            title = evaluation.activeWindow?.title ?: _timerState.value.sessionTitle,
            startTimeMillis = 0L,
            endTimeMillis = 0L,
            dismissedUntilMillis = dismissedUntil,
        )
        boundaryCache.invalidate()
        lastPersistedActiveWindow = null
        persistManualWindowNow(appContext, cleared)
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

    /**
     * Launches a user-added custom allowed app by package name and transitions the system
     * overlay into a non-blocking floating timer pill while the app is open (unless blocked
     * by a per-app BLOCKED rule).
     */
    fun openCustomAllowedApp(
        context: Context,
        packageName: String,
        appName: String,
    ): Boolean {
        val appContext = context.applicationContext
        if (appBlockingEnabledCache) {
            val rule = appRulesSnapshot[packageName]
            if (rule != null && rule.mode == AppRuleMode.BLOCKED) {
                return false
            }
        }
        val launchIntent = runCatching {
            appContext.packageManager.getLaunchIntentForPackage(packageName)
        }.getOrNull() ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launched = runCatching {
            appContext.startActivity(launchIntent)
            true
        }.getOrDefault(false)
        if (launched && isFocusActiveNow(appContext)) {
            _allowedAppPassThrough.value = appName
        }
        return launched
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
     * end timestamp every second ONLY while the screen is interactive.
     */
    fun ensureUiRefreshLoopRunning(context: Context) {
        val appContext = context.applicationContext
        if (!readScreenInteractive(appContext)) {
            stopUiRefreshLoop()
            return
        }
        if (uiRefreshJob?.isActive == true) return
        uiRefreshJob = scope.launch {
            while (isActive && _isScreenInteractive.value) {
                delay(UI_REFRESH_INTERVAL_MS)
                if (!_isScreenInteractive.value) break
                val stillActive = syncEnforcementFromClock(appContext)
                if (!stillActive) break
            }
        }
    }

    private fun stopUiRefreshLoop() {
        uiRefreshJob?.cancel()
        uiRefreshJob = null
    }

    /**
     * Schedules ONE single-shot wake coroutine for the earliest upcoming scheduled/prayer focus
     * window within the next 24 hours so that while the process is alive (e.g., Accessibility
     * service bound), the overlay opens at the exact scheduled second even if the user has not
     * yet granted exact alarms. Never polls.
     */
    private fun scheduleNextBoundaryWakeJob(appContext: Context) {
        if (!snapshotsHydrated) return
        val evaluation = evaluateFocusWindowNow(appContext)
        if (evaluation.isActive) {
            cancelNextBoundaryWakeJob()
            return
        }
        val effectiveNow = evaluation.clock.effectiveNowMillis
        val pinnedTz = getPinnedTimeZone(appContext)
        val upcoming = FocusWindowEngine.computeNextUpcomingWindow(
            nowMillis = effectiveNow,
            schedules = schedulesSnapshot,
            autoStartSchedules = preferencesSnapshot.autoStartSchedules,
            prayerSettings = prayerSettingsSnapshot,
            timeZone = pinnedTz,
        )
        if (upcoming == null) {
            cancelNextBoundaryWakeJob()
            return
        }
        val delayMs = (upcoming.startTimeMillis - effectiveNow).coerceAtLeast(250L)
        if (delayMs > 24L * 60L * 60L * 1_000L) {
            cancelNextBoundaryWakeJob()
            return
        }
        synchronized(stateLock) {
            nextBoundaryWakeJob?.cancel()
            nextBoundaryWakeJob = scope.launch {
                delay(delayMs + 150L)
                if (!isActive) return@launch
                boundaryCache.invalidate()
                syncEnforcementFromClock(appContext)
            }
        }
    }

    private fun cancelNextBoundaryWakeJob() {
        synchronized(stateLock) {
            nextBoundaryWakeJob?.cancel()
            nextBoundaryWakeJob = null
        }
    }

    private fun disableExpiredOneTimeSchedulesAsync(
        appContext: Context,
        effectiveNowMillis: Long,
    ) {
        if (!snapshotsHydrated) return
        val expired = schedulesSnapshot.filter { schedule ->
            if (!schedule.isEnabled || !schedule.isOneTime || schedule.oneTimeStartMillis <= 0L) {
                false
            } else {
                val endMillis = schedule.oneTimeStartMillis +
                    schedule.durationMinutes.coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES) * 60_000L
                effectiveNowMillis >= endMillis
            }
        }
        if (expired.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val repo = repository(appContext)
            expired.forEach { schedule ->
                runCatching {
                    FocusScheduleScheduler.cancelAlarm(appContext, schedule.id)
                    repo.disableSchedule(schedule)
                }
            }
        }
    }

    private fun activeTimeLockStateOrResetIfExpired(
        appContext: Context,
        effectiveNow: Long,
    ): TimeLockState {
        val current = timeLockStateSnapshot
        val next = TimeLockEngine.clearIfExpired(current, effectiveNow)
        if (next !== current) {
            timeLockStateSnapshot = next
            writeMirrorSync(appContext, manualWindowSnapshot, lastPersistedActiveWindow)
            WebGuardService.refreshMonitoredPackagesIfRunning()
            scope.launch(Dispatchers.IO) {
                runCatching { repository(appContext).saveTimeLockState(next) }
            }
        }
        return next
    }

    fun isTargetedSettingsLockActive(context: Context): Boolean {
        val appContext = context.applicationContext
        ensureMirrorLoaded(appContext)
        val state = timeLockStateSnapshot
        if (state.mode == TimeLockMode.OFF || state.lockedUntilMillis <= 0L) return false
        val effectiveNow = getEffectiveNowMillis(appContext)
        val activeState = activeTimeLockStateOrResetIfExpired(appContext, effectiveNow)
        return TimeLockEngine.isActive(activeState, effectiveNow) &&
            activeState.settingsProtection == SettingsProtection.TARGETED
    }

    private fun isTimeLockActiveNow(appContext: Context): Boolean {
        ensureMirrorLoaded(appContext)
        val state = timeLockStateSnapshot
        if (state.mode == TimeLockMode.OFF || state.lockedUntilMillis <= 0L) return false
        val effectiveNow = getEffectiveNowMillis(appContext)
        val activeState = activeTimeLockStateOrResetIfExpired(appContext, effectiveNow)
        return TimeLockEngine.isActive(activeState, effectiveNow)
    }

    private fun isDegradedModeActive(appContext: Context): Boolean {
        return FocusGuardEvaluator.isDegradedAppRulesMode(
            accessibilityRunning = FocusGuardAccessibilityService.isRunning,
            appRuleCount = appRulesSnapshot.size,
            appBlockingEnabled = appBlockingEnabledCache,
            isTimeLockActive = isTimeLockActiveNow(appContext),
        )
    }

    private fun syncDegradedModeState(appContext: Context) {
        val degraded = isDegradedModeActive(appContext)
        updateDegradedGuardNotification(appContext, show = degraded)
        updateScreenReceiverRegistration(appContext)
        if (readScreenInteractive(appContext)) {
            ensureUsageAccessGuardRunningIfNeeded(appContext)
        } else {
            stopUsageAccessGuard()
        }
    }

    private fun updateScreenReceiverRegistration(appContext: Context) {
        val needed = _timerState.value.isActive ||
            dailyLimitCheckJob?.isActive == true ||
            isDegradedModeActive(appContext) ||
            WebGuardService.isRunning
        if (needed) {
            registerScreenStateReceiverIfNeeded(appContext)
        } else {
            unregisterScreenStateReceiver(appContext)
        }
    }

    private fun updateDegradedGuardNotification(appContext: Context, show: Boolean) {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (!show) {
            if (degradedNotificationPosted) {
                runCatching { nm.cancel(DEGRADED_GUARD_NOTIFICATION_ID) }
                degradedNotificationPosted = false
            }
            return
        }
        if (degradedNotificationPosted) return

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    DEGRADED_GUARD_CHANNEL_ID,
                    appContext.getString(R.string.degraded_guard_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
            val openAccessibilityIntent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pendingIntent = PendingIntent.getActivity(
                appContext,
                DEGRADED_GUARD_NOTIFICATION_ID,
                openAccessibilityIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(appContext, DEGRADED_GUARD_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(appContext.getString(R.string.degraded_guard_notification_title))
                .setContentText(appContext.getString(R.string.degraded_guard_notification_body))
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText(appContext.getString(R.string.degraded_guard_notification_body)),
                )
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pendingIntent)
                .build()
            nm.notify(DEGRADED_GUARD_NOTIFICATION_ID, notification)
            degradedNotificationPosted = true
        }
    }

    /**
     * Runs the UsageStats fallback foreground poll ONLY when the Accessibility Guard is NOT
     * running AND the screen is interactive:
     * - During an active focus window: 1250ms cadence.
     * - In degraded mode (Accessibility off + Time Lock active OR App blocking on with >= 1 app rule): 2000ms cadence.
     */
    private fun ensureUsageAccessGuardRunningIfNeeded(appContext: Context) {
        val focusActive = isFocusActiveNow(appContext)
        val degradedActive = isDegradedModeActive(appContext)
        if (FocusGuardAccessibilityService.isRunning ||
            !readScreenInteractive(appContext) ||
            (!focusActive && !degradedActive)
        ) {
            stopUsageAccessGuard()
            return
        }
        if (usageGuardJob?.isActive == true) return
        usageGuardJob = scope.launch(Dispatchers.IO) {
            while (isActive &&
                _isScreenInteractive.value &&
                !FocusGuardAccessibilityService.isRunning
            ) {
                val currentFocusActive = isFocusActiveNow(appContext)
                val currentDegraded = isDegradedModeActive(appContext)
                updateDegradedGuardNotification(appContext, show = currentDegraded)
                if (!currentFocusActive && !currentDegraded) {
                    updateScreenReceiverRegistration(appContext)
                    break
                }

                val pollIntervalMs = if (currentFocusActive) {
                    USAGE_POLL_INTERVAL_MS
                } else {
                    DEGRADED_USAGE_POLL_INTERVAL_MS
                }
                delay(pollIntervalMs)
                if (!_isScreenInteractive.value || FocusGuardAccessibilityService.isRunning) break

                val hasUsage = FocusGuardEvaluator.isUsageAccessGranted(appContext)
                _usageAccessGranted.value = hasUsage
                if (!hasUsage) continue

                val fgPackage = FocusGuardEvaluator.queryRecentForegroundPackage(appContext)
                val decision = evaluateForegroundBlockDecision(appContext, fgPackage)
                if (decision.shouldBlock) {
                    enforceBlockDecision(appContext, decision)
                }
            }
        }
    }

    private fun stopUsageAccessGuard() {
        usageGuardJob?.cancel()
        usageGuardJob = null
    }

    /**
     * Refreshes today's foreground usage for [packageName] off the main thread on
     * [Dispatchers.IO] and updates [usageCache]. If [packageName] is still in the foreground
     * and exceeds its daily limit (or needs a tighter delayed check), acts immediately.
     */
    private fun refreshDailyUsageInBackground(appContext: Context, packageName: String) {
        synchronized(stateLock) {
            if (!inFlightUsageRefreshes.add(packageName)) return
        }
        scope.launch(Dispatchers.IO) {
            try {
                val eval = evaluateFocusWindowNow(appContext)
                val effectiveNow = eval.clock.effectiveNowMillis
                val pinnedTz = getPinnedTimeZone(appContext)
                val midnightMillis = AppRulePolicyEngine.localMidnightMillis(effectiveNow, pinnedTz)
                val queried = InstalledLauncherAppsLoader.computeUsedTodayMillis(
                    context = appContext,
                    targetPackage = packageName,
                    effectiveNowMillis = effectiveNow,
                    nowWallMillis = System.currentTimeMillis(),
                    pinnedTimeZone = pinnedTz,
                )
                val queryElapsed = SystemClock.elapsedRealtime()
                val stillForeground = lastObservedForegroundPackage == packageName &&
                    _isScreenInteractive.value
                usageCache.updateFromQuery(
                    packageName = packageName,
                    queriedUsedMillis = queried,
                    queryElapsedMillis = queryElapsed,
                    dayMidnightMillis = midnightMillis,
                    isCurrentlyForeground = stillForeground,
                )

                if (stillForeground && appBlockingEnabledCache && FocusGuardEvaluator.isAutoTimeEnabled(appContext)) {
                    val rule = appRulesSnapshot[packageName]
                    if (rule != null && rule.mode == AppRuleMode.DAILY_LIMIT) {
                        val remaining = AppRulePolicyEngine.remainingDailyLimitMillis(queried, rule.limitMinutes)
                        if (remaining <= 0L) {
                            cancelDailyLimitCheck(appContext)
                            FocusGuardAccessibilityService.requestBackAction()
                            enforceBlockDecision(
                                appContext,
                                BlockDecision(
                                    shouldBlock = true,
                                    reason = BlockReason.APP_RULE_DAILY_LIMIT_REACHED,
                                    blockedPackageName = packageName,
                                    ruleMode = AppRuleMode.DAILY_LIMIT,
                                    limitMinutes = rule.limitMinutes,
                                    usedMillisToday = queried,
                                ),
                            )
                        } else {
                            scheduleSingleDailyLimitCheck(
                                appContext = appContext,
                                packageName = packageName,
                                remainingMillis = remaining,
                                forceReschedule = true,
                            )
                        }
                    }
                }
            } finally {
                synchronized(stateLock) {
                    inFlightUsageRefreshes.remove(packageName)
                }
            }
        }
    }

    private fun prewarmDailyUsageCacheAsync(appContext: Context) {
        val dailyLimitPackages = appRulesSnapshot.values
            .filter { it.mode == AppRuleMode.DAILY_LIMIT }
            .map { it.packageName }
            .toSet()
        if (dailyLimitPackages.isEmpty()) return

        scope.launch(Dispatchers.IO) {
            runCatching {
                val eval = evaluateFocusWindowNow(appContext)
                val effectiveNow = eval.clock.effectiveNowMillis
                val pinnedTz = getPinnedTimeZone(appContext)
                val midnightMillis = AppRulePolicyEngine.localMidnightMillis(effectiveNow, pinnedTz)
                val batch = InstalledLauncherAppsLoader.computeUsedTodayMillisBatch(
                    context = appContext,
                    targetPackages = dailyLimitPackages,
                    effectiveNowMillis = effectiveNow,
                    nowWallMillis = System.currentTimeMillis(),
                    pinnedTimeZone = pinnedTz,
                )
                val queryElapsed = SystemClock.elapsedRealtime()
                batch.forEach { (pkg, used) ->
                    usageCache.updateFromQuery(
                        packageName = pkg,
                        queriedUsedMillis = used,
                        queryElapsedMillis = queryElapsed,
                        dayMidnightMillis = midnightMillis,
                        isCurrentlyForeground = (lastObservedForegroundPackage == pkg && _isScreenInteractive.value),
                    )
                }
            }
        }
    }

    /**
     * Schedules ONE single delayed check for the exact remaining time on a [AppRuleMode.DAILY_LIMIT]
     * app that just entered the foreground. Zero continuous polling; cancelled immediately when
     * the app leaves foreground or the screen turns off.
     */
    private fun scheduleSingleDailyLimitCheck(
        appContext: Context,
        packageName: String,
        remainingMillis: Long,
        forceReschedule: Boolean = false,
    ) {
        synchronized(stateLock) {
            if (!forceReschedule && trackedLimitedPackage == packageName && dailyLimitCheckJob?.isActive == true) {
                return
            }
            dailyLimitCheckJob?.cancel()
            trackedLimitedPackage = packageName
        }

        updateScreenReceiverRegistration(appContext)
        val delayMs = remainingMillis.coerceAtLeast(500L)

        dailyLimitCheckJob = scope.launch(Dispatchers.IO) {
            delay(delayMs)
            if (!isActive || !_isScreenInteractive.value) return@launch
            if (trackedLimitedPackage != packageName) return@launch

            val decision = evaluateForegroundBlockDecision(
                context = appContext,
                packageName = packageName,
                forceFreshUsageQuery = true,
            )
            if (decision.shouldBlock) {
                cancelDailyLimitCheck(appContext)
                FocusGuardAccessibilityService.requestBackAction()
                enforceBlockDecision(appContext, decision)
            } else {
                // If minor clock/event skew left a few seconds, schedule one final exact check
                val rule = appRulesSnapshot[packageName]
                if (rule != null && rule.mode == AppRuleMode.DAILY_LIMIT && _isScreenInteractive.value) {
                    val eval = evaluateFocusWindowNow(appContext)
                    val pinnedTz = getPinnedTimeZone(appContext)
                    val midnightMillis = AppRulePolicyEngine.localMidnightMillis(eval.clock.effectiveNowMillis, pinnedTz)
                    val usedNow = InstalledLauncherAppsLoader.computeUsedTodayMillis(
                        context = appContext,
                        targetPackage = packageName,
                        effectiveNowMillis = eval.clock.effectiveNowMillis,
                        nowWallMillis = System.currentTimeMillis(),
                        pinnedTimeZone = pinnedTz,
                    )
                    usageCache.updateFromQuery(
                        packageName = packageName,
                        queriedUsedMillis = usedNow,
                        queryElapsedMillis = SystemClock.elapsedRealtime(),
                        dayMidnightMillis = midnightMillis,
                        isCurrentlyForeground = true,
                    )
                    val nextRemaining = AppRulePolicyEngine.remainingDailyLimitMillis(usedNow, rule.limitMinutes)
                    synchronized(stateLock) {
                        dailyLimitCheckJob = null
                        trackedLimitedPackage = null
                    }
                    if (nextRemaining <= 0L) {
                        FocusGuardAccessibilityService.requestBackAction()
                        enforceBlockDecision(
                            appContext,
                            BlockDecision(
                                shouldBlock = true,
                                reason = BlockReason.APP_RULE_DAILY_LIMIT_REACHED,
                                blockedPackageName = packageName,
                                ruleMode = AppRuleMode.DAILY_LIMIT,
                                limitMinutes = rule.limitMinutes,
                                usedMillisToday = usedNow,
                            ),
                        )
                    } else {
                        scheduleSingleDailyLimitCheck(appContext, packageName, nextRemaining)
                    }
                }
            }
        }
    }

    private fun cancelDailyLimitCheck(appContext: Context) {
        synchronized(stateLock) {
            dailyLimitCheckJob?.cancel()
            dailyLimitCheckJob = null
            trackedLimitedPackage = null
        }
        updateScreenReceiverRegistration(appContext)
    }

    private fun registerAutoTimeObserverIfNeeded(appContext: Context) {
        if (autoTimeObserverRegistered) return
        synchronized(stateLock) {
            if (autoTimeObserverRegistered) return
            autoTimeObserverRegistered = true
        }
        runCatching {
            val uri = Settings.Global.getUriFor(Settings.Global.AUTO_TIME) ?: return
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    val autoTimeOn = FocusGuardEvaluator.isAutoTimeEnabled(appContext)
                    _autoTimeEnabled.value = autoTimeOn
                    if (autoTimeOn) {
                        if (_allowedAppPassThrough.value == "Date & Time Settings") {
                            _allowedAppPassThrough.value = null
                        }
                        syncEnforcementFromClock(appContext)
                    }
                }
            }
            appContext.contentResolver.registerContentObserver(uri, false, observer)
        }
    }

    private fun registerScreenStateReceiverIfNeeded(appContext: Context) {
        synchronized(stateLock) {
            if (screenStateReceiver != null) return
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    when (intent?.action) {
                        Intent.ACTION_SCREEN_OFF -> {
                            _isScreenInteractive.value = false
                            usageCache.onScreenOff(SystemClock.elapsedRealtime())
                            stopUiRefreshLoop()
                            stopUsageAccessGuard()
                            // Cancel pending single-shot daily limit check while screen is off
                            synchronized(stateLock) {
                                dailyLimitCheckJob?.cancel()
                                dailyLimitCheckJob = null
                            }
                        }
                        Intent.ACTION_SCREEN_ON -> {
                            _isScreenInteractive.value = true
                            syncEnforcementFromClock(appContext)
                            syncDegradedModeState(appContext)
                            val resumePkg = trackedLimitedPackage
                            if (resumePkg != null) {
                                scope.launch(Dispatchers.IO) {
                                    val fg = FocusGuardEvaluator.queryRecentForegroundPackage(appContext)
                                    if (fg == resumePkg) {
                                        val decision = evaluateForegroundBlockDecision(
                                            context = appContext,
                                            packageName = resumePkg,
                                            forceFreshUsageQuery = true,
                                        )
                                        if (decision.shouldBlock) {
                                            cancelDailyLimitCheck(appContext)
                                            FocusGuardAccessibilityService.requestBackAction()
                                            enforceBlockDecision(appContext, decision)
                                        } else {
                                            val rule = appRulesSnapshot[resumePkg]
                                            if (rule != null && rule.mode == AppRuleMode.DAILY_LIMIT) {
                                                val eval = evaluateFocusWindowNow(appContext)
                                                val midnight = AppRulePolicyEngine.localMidnightMillis(
                                                    eval.clock.effectiveNowMillis,
                                                    getPinnedTimeZone(appContext),
                                                )
                                                val used = usageCache.getEstimatedUsedMillis(
                                                    resumePkg,
                                                    SystemClock.elapsedRealtime(),
                                                    midnight,
                                                )
                                                val remaining = AppRulePolicyEngine.remainingDailyLimitMillis(
                                                    used,
                                                    rule.limitMinutes,
                                                )
                                                if (remaining > 0L) {
                                                    scheduleSingleDailyLimitCheck(
                                                        appContext = appContext,
                                                        packageName = resumePkg,
                                                        remainingMillis = remaining,
                                                        forceReschedule = true,
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        cancelDailyLimitCheck(appContext)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    receiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                screenStateReceiver = receiver
            }
        }
    }

    private fun unregisterScreenStateReceiver(appContext: Context) {
        synchronized(stateLock) {
            val existing = screenStateReceiver ?: return
            screenStateReceiver = null
            runCatching { appContext.unregisterReceiver(existing) }
        }
    }

    private fun readScreenInteractive(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isInteractive ?: true
    }.getOrDefault(true)

    internal fun readTimeLockMirror(sp: android.content.SharedPreferences): TimeLockState = TimeLockState(
        mode = TimeLockMode.fromNameOrDefault(sp.getString(KEY_TIME_LOCK_MODE, null)),
        lockedUntilMillis = sp.getLong(KEY_TIME_LOCK_UNTIL, 0L),
        settingsProtection = SettingsProtection.fromNameOrDefault(
            sp.getString(KEY_TIME_LOCK_SETTINGS_PROTECTION, null),
        ),
    )

    internal fun writeTimeLockMirror(editor: android.content.SharedPreferences.Editor, state: TimeLockState) {
        editor.putString(KEY_TIME_LOCK_MODE, state.mode.name)
        editor.putLong(KEY_TIME_LOCK_UNTIL, state.lockedUntilMillis)
        editor.putString(KEY_TIME_LOCK_SETTINGS_PROTECTION, state.settingsProtection.name)
    }

    private fun ensureMirrorLoaded(appContext: Context) {
        if (mirrorLoaded) return
        synchronized(stateLock) {
            if (mirrorLoaded) return
            val sp = appContext.getSharedPreferences(MIRROR_PREFS_NAME, Context.MODE_PRIVATE)
            val savedTz = sp.getString(KEY_PINNED_TZ, null).orEmpty()
            val pinnedTz = if (savedTz.isNotBlank()) {
                savedTz
            } else {
                val deviceTz = TimeZone.getDefault().id
                sp.edit().putString(KEY_PINNED_TZ, deviceTz).apply()
                deviceTz
            }
            pinnedTimeZoneIdSnapshot = pinnedTz
            appBlockingEnabledCache = sp.getBoolean(KEY_APP_BLOCKING_ENABLED, true)
            blockInstalledWebAppsCache = sp.getBoolean(KEY_BLOCK_INSTALLED_WEB_APPS, true)
            timeLockStateSnapshot = readTimeLockMirror(sp)
            preferencesSnapshot = preferencesSnapshot.copy(
                autoStartSchedules = sp.getBoolean(KEY_AUTO_START_SCHEDULES, true),
                appBlockingEnabled = appBlockingEnabledCache,
                blockInstalledWebApps = blockInstalledWebAppsCache,
                pinnedTimeZoneId = pinnedTz,
            )

            manualWindowSnapshot = PersistedManualWindow(
                title = sp.getString(KEY_MANUAL_TITLE, "Deep Work") ?: "Deep Work",
                startTimeMillis = sp.getLong(KEY_MANUAL_START, 0L),
                endTimeMillis = sp.getLong(KEY_MANUAL_END, 0L),
                clockAnchorWallMillis = sp.getLong(KEY_ANCHOR_WALL, 0L),
                clockAnchorElapsedMillis = sp.getLong(KEY_ANCHOR_ELAPSED, -1L),
                clockAnchorBootCount = sp.getInt(KEY_ANCHOR_BOOT, -1),
                dismissedUntilMillis = sp.getLong(KEY_DISMISSED_UNTIL, 0L),
            )

            val lastStart = sp.getLong(KEY_LAST_ACTIVE_START, 0L)
            val lastEnd = sp.getLong(KEY_LAST_ACTIVE_END, 0L)
            if (lastStart > 0L && lastEnd > lastStart) {
                val lastTitle = sp.getString(KEY_LAST_ACTIVE_TITLE, "Deep Work") ?: "Deep Work"
                val sourceName = sp.getString(KEY_LAST_ACTIVE_SOURCE, FocusWindowSource.MANUAL.name)
                val source = FocusWindowSource.entries.firstOrNull { it.name == sourceName }
                    ?: FocusWindowSource.MANUAL
                lastPersistedActiveWindow = ActiveFocusWindow(
                    title = lastTitle,
                    startTimeMillis = lastStart,
                    endTimeMillis = lastEnd,
                    source = source,
                )
            }
            mirrorLoaded = true
        }
    }

    private fun writeMirrorSync(
        appContext: Context,
        manual: PersistedManualWindow,
        activeWindow: ActiveFocusWindow?,
    ) {
        val sp = appContext.getSharedPreferences(MIRROR_PREFS_NAME, Context.MODE_PRIVATE)
        sp.edit().apply {
            putString(KEY_MANUAL_TITLE, manual.title)
            putLong(KEY_MANUAL_START, manual.startTimeMillis)
            putLong(KEY_MANUAL_END, manual.endTimeMillis)
            putLong(KEY_ANCHOR_WALL, manual.clockAnchorWallMillis)
            putLong(KEY_ANCHOR_ELAPSED, manual.clockAnchorElapsedMillis)
            putInt(KEY_ANCHOR_BOOT, manual.clockAnchorBootCount)
            putLong(KEY_DISMISSED_UNTIL, manual.dismissedUntilMillis)
            if (pinnedTimeZoneIdSnapshot.isNotBlank()) {
                putString(KEY_PINNED_TZ, pinnedTimeZoneIdSnapshot)
            }
            putBoolean(KEY_AUTO_START_SCHEDULES, preferencesSnapshot.autoStartSchedules)
            putBoolean(KEY_APP_BLOCKING_ENABLED, appBlockingEnabledCache)
            putBoolean(KEY_BLOCK_INSTALLED_WEB_APPS, blockInstalledWebAppsCache)
            writeTimeLockMirror(this, timeLockStateSnapshot)
            if (activeWindow != null) {
                putString(KEY_LAST_ACTIVE_TITLE, activeWindow.title)
                putLong(KEY_LAST_ACTIVE_START, activeWindow.startTimeMillis)
                putLong(KEY_LAST_ACTIVE_END, activeWindow.endTimeMillis)
                putString(KEY_LAST_ACTIVE_SOURCE, activeWindow.source.name)
            } else {
                remove(KEY_LAST_ACTIVE_TITLE)
                remove(KEY_LAST_ACTIVE_START)
                remove(KEY_LAST_ACTIVE_END)
                remove(KEY_LAST_ACTIVE_SOURCE)
            }
            apply()
        }
    }

    private fun hydrateSnapshotsAsync(appContext: Context) {
        if (hydrationLaunched) return
        synchronized(stateLock) {
            if (hydrationLaunched) return
            hydrationLaunched = true
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                reloadSnapshotsFromDisk(appContext)
                ensureObserversStarted(appContext)
                val pinnedTz = getPinnedTimeZone(appContext)
                FocusScheduleScheduler.syncAllSchedules(appContext, schedulesSnapshot, pinnedTz)
                FocusScheduleScheduler.syncPrayerAlarms(appContext, prayerSettingsSnapshot, pinnedTz)
                syncEnforcementFromClock(appContext)
            }.onFailure {
                synchronized(stateLock) { hydrationLaunched = false }
            }
        }
    }

    private suspend fun reloadSnapshotsFromDisk(appContext: Context) {
        val repo = repository(appContext)
        repo.ensureSeeded()
        val pinnedTzId = repo.ensurePinnedTimeZoneId()
        val prefs = repo.preferences.first().copy(pinnedTimeZoneId = pinnedTzId)
        val diskManual = repo.manualWindow.first()
        val timeLockState = repo.timeLockState.first()
        val schedules = repo.schedules.first()
        val prayerSettings = repo.prayerSettings.first()
        val customAllowed = repo.customAllowedApps.first()
        val packageRules = repo.packageRules.first()
        val blockedDomains = repo.blockedDomains.first()

        // Prefer the freshest monotonic anchor between mirror and DataStore so a crash
        // before async DataStore flush never loses the anchor.
        val currentManual = manualWindowSnapshot
        val mergedManual = if (diskManual.hasClockAnchor) {
            diskManual
        } else if (currentManual.hasClockAnchor) {
            diskManual.copy(
                clockAnchorWallMillis = currentManual.clockAnchorWallMillis,
                clockAnchorElapsedMillis = currentManual.clockAnchorElapsedMillis,
                clockAnchorBootCount = currentManual.clockAnchorBootCount,
            )
        } else {
            diskManual
        }

        pinnedTimeZoneIdSnapshot = pinnedTzId
        preferencesSnapshot = prefs
        manualWindowSnapshot = mergedManual
        timeLockStateSnapshot = timeLockState
        schedulesSnapshot = schedules
        prayerSettingsSnapshot = prayerSettings
        permittedAppRulesSnapshot = emptyList()
        customAllowedAppsSnapshot = customAllowed
        appBlockingEnabledCache = prefs.appBlockingEnabled
        blockInstalledWebAppsCache = prefs.blockInstalledWebApps
        dialerAndEmergencyPackagesCache = FocusGuardEvaluator.resolveDialerAndEmergencyPackages(appContext)
        resolvedSettingsPackagesCache = FocusGuardEvaluator.resolveDateSettingsPackages(appContext)
        allowedExternalPackagesCache = FocusGuardEvaluator.resolveAllowedExternalPackages(
            context = appContext,
            customAllowedApps = customAllowed,
        )
        activeImePackagesCache = FocusGuardEvaluator.resolveActiveImePackages(appContext)
        appRulesSnapshot = packageRules.associateBy { it.packageName }
        blockedDomainsSnapshot = blockedDomains.map { it.domain }.toSet()
        boundaryCache.invalidate()
        snapshotsHydrated = true
        writeMirrorSync(appContext, mergedManual, lastPersistedActiveWindow)

        prewarmDailyUsageCacheAsync(appContext)
        syncDegradedModeState(appContext)
        WebGuardService.refreshMonitoredPackagesIfRunning()
    }

    private fun ensureObserversStarted(appContext: Context) {
        if (observersStarted) return
        synchronized(stateLock) {
            if (observersStarted) return
            observersStarted = true
        }

        val repo = repository(appContext)
        scope.launch(Dispatchers.IO) {
            repo.manualWindow.collect { manual ->
                // Keep existing in-memory anchor if DataStore hasn't flushed a newer one yet
                val current = manualWindowSnapshot
                val next = if (!manual.hasClockAnchor && current.hasClockAnchor) {
                    manual.copy(
                        clockAnchorWallMillis = current.clockAnchorWallMillis,
                        clockAnchorElapsedMillis = current.clockAnchorElapsedMillis,
                        clockAnchorBootCount = current.clockAnchorBootCount,
                    )
                } else {
                    manual
                }
                manualWindowSnapshot = next
                boundaryCache.invalidate()
            }
        }
        scope.launch(Dispatchers.IO) {
            repo.schedules.collect { schedules ->
                schedulesSnapshot = schedules
                boundaryCache.invalidate()
                scheduleNextBoundaryWakeJob(appContext)
            }
        }
        scope.launch(Dispatchers.IO) {
            repo.preferences.collect { prefs ->
                val resolvedTz = prefs.pinnedTimeZoneId.ifBlank { pinnedTimeZoneIdSnapshot }
                pinnedTimeZoneIdSnapshot = resolvedTz
                preferencesSnapshot = prefs.copy(pinnedTimeZoneId = resolvedTz)
                appBlockingEnabledCache = prefs.appBlockingEnabled
                blockInstalledWebAppsCache = prefs.blockInstalledWebApps
                writeMirrorSync(appContext, manualWindowSnapshot, lastPersistedActiveWindow)
                boundaryCache.invalidate()
                scheduleNextBoundaryWakeJob(appContext)
                syncDegradedModeState(appContext)
            }
        }
        scope.launch(Dispatchers.IO) {
            repo.timeLockState.collect { timeLock ->
                timeLockStateSnapshot = timeLock
                writeMirrorSync(appContext, manualWindowSnapshot, lastPersistedActiveWindow)
                syncDegradedModeState(appContext)
                WebGuardService.refreshMonitoredPackagesIfRunning()
            }
        }
        scope.launch(Dispatchers.IO) {
            repo.prayerSettings.collect { settings ->
                prayerSettingsSnapshot = settings
                boundaryCache.invalidate()
                scheduleNextBoundaryWakeJob(appContext)
            }
        }
        scope.launch(Dispatchers.IO) {
            repo.customAllowedApps.collect { customApps ->
                customAllowedAppsSnapshot = customApps
                allowedExternalPackagesCache = FocusGuardEvaluator.resolveAllowedExternalPackages(
                    context = appContext,
                    customAllowedApps = customApps,
                )
            }
        }
        scope.launch(Dispatchers.IO) {
            repo.packageRules.collect { rules ->
                appRulesSnapshot = rules.associateBy { it.packageName }
                prewarmDailyUsageCacheAsync(appContext)
                syncDegradedModeState(appContext)
            }
        }
        scope.launch(Dispatchers.IO) {
            repo.blockedDomains.collect { domains ->
                blockedDomainsSnapshot = domains.map { it.domain }.toSet()
            }
        }
    }

    private fun persistManualWindowNow(appContext: Context, window: PersistedManualWindow) {
        manualWindowSnapshot = window
        writeMirrorSync(appContext, window, lastPersistedActiveWindow)
        lastDataStoreAnchorPersistElapsedMs = SystemClock.elapsedRealtime()
        persistManualWindowToDataStoreAsync(appContext, window)
    }

    private fun persistManualWindowToDataStoreAsync(appContext: Context, window: PersistedManualWindow) {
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

    private fun formatUntilLabel(endTimeMillis: Long, timeZone: TimeZone): String {
        val fmt = SimpleDateFormat("hh:mm a", Locale.US).apply {
            this.timeZone = timeZone
        }
        return "Until ${fmt.format(Date(endTimeMillis))}"
    }
}
