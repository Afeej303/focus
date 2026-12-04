package com.example.service

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import com.example.data.AllowedAppRuleEntity
import com.example.data.FocusPreferencesStore
import com.example.data.FocusRepository
import com.example.data.VesperFocusDatabase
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
import java.util.Calendar
import java.util.Locale
import kotlin.math.sin
import kotlin.random.Random

/**
 * Process-wide singleton that coordinates the active focus timer, lockdown state,
 * ambient audio playback, and the system-wide FocusOverlayService across Activities,
 * Services, and scheduled BroadcastReceivers.
 */
object FocusSessionController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _timerState = MutableStateFlow(ActiveTimerState())
    val timerState: StateFlow<ActiveTimerState> = _timerState.asStateFlow()

    private val _ambientTrack = MutableStateFlow(AmbientTrack.NONE)
    val ambientTrack: StateFlow<AmbientTrack> = _ambientTrack.asStateFlow()

    private val _overlayPermissionGranted = MutableStateFlow(false)
    val overlayPermissionGranted: StateFlow<Boolean> = _overlayPermissionGranted.asStateFlow()

    /** Non-null app name while the user is temporarily using a permitted external app. */
    private val _allowedAppPassThrough = MutableStateFlow<String?>(null)
    val allowedAppPassThrough: StateFlow<String?> = _allowedAppPassThrough.asStateFlow()

    private var tickerJob: Job? = null
    private var audioJob: Job? = null
    private var initialized = false

    fun initialize(context: Context) {
        val appContext = context.applicationContext
        refreshOverlayPermission(appContext)
        if (initialized) return
        initialized = true

        scope.launch {
            val repo = repository(appContext)
            repo.ensureSeeded()
            val prefs = repo.preferences.first()
            _timerState.update { current ->
                if (current.isActive) {
                    current
                } else {
                    ActiveTimerState(
                        sessionTitle = prefs.activeSessionTitle,
                        remainingSeconds = prefs.activeSessionRemainingSeconds.coerceAtLeast(60),
                        maxSeconds = prefs.activeSessionMaxSeconds.coerceAtLeast(60),
                        isPaused = false,
                        isActive = false,
                        untilLabel = prefs.activeSessionUntilLabel,
                    )
                }
            }
            val schedules = repo.schedules.first()
            FocusScheduleScheduler.syncAllSchedules(appContext, schedules)
            val prayerSettings = repo.prayerSettings.first()
            FocusScheduleScheduler.syncPrayerAlarms(appContext, prayerSettings)
        }
    }

    fun refreshOverlayPermission(context: Context): Boolean {
        val granted = runCatching { Settings.canDrawOverlays(context.applicationContext) }.getOrDefault(false)
        _overlayPermissionGranted.value = granted
        if (granted && _timerState.value.isActive) {
            FocusOverlayService.startOrUpdate(context.applicationContext)
        }
        return granted
    }

    fun startFocusSession(
        context: Context,
        minutes: Int,
        title: String? = null,
    ) {
        val appContext = context.applicationContext
        val cleanMinutes = minutes.coerceIn(1, 180)
        val totalSeconds = cleanMinutes * 60
        val sessionName = title?.takeIf { it.isNotBlank() } ?: when (cleanMinutes) {
            15 -> "Quick Focus"
            25 -> "Classic Pomodoro"
            45 -> "Focus Sprint"
            90 -> "Deep Work"
            else -> "Deep Work"
        }
        val untilLabel = computeUntilLabel(cleanMinutes)

        _timerState.value = ActiveTimerState(
            sessionTitle = sessionName,
            remainingSeconds = totalSeconds,
            maxSeconds = totalSeconds,
            isPaused = false,
            isActive = true,
            untilLabel = untilLabel,
        )

        _allowedAppPassThrough.value = null
        startTicker(appContext)
        refreshOverlayPermission(appContext)
        FocusOverlayService.startOrUpdate(appContext)

        scope.launch {
            val repo = repository(appContext)
            repo.setCustomDuration(cleanMinutes.coerceIn(5, 120))
            repo.startSession(
                title = sessionName,
                durationMinutes = cleanMinutes,
                untilLabel = untilLabel,
            )
        }
    }

    /**
     * Starts a prayer focus lock, or seamlessly transitions and extends an already-active
     * focus session without dropping the system overlay lock.
     */
    fun startOrExtendPrayerSession(
        context: Context,
        minutes: Int,
        title: String,
    ) {
        val current = _timerState.value
        if (!current.isActive) {
            startFocusSession(
                context = context,
                minutes = minutes,
                title = title,
            )
            return
        }

        val appContext = context.applicationContext
        val prayerSeconds = minutes.coerceIn(1, 180) * 60
        val nextRemaining = maxOf(current.remainingSeconds, prayerSeconds)
        val nextMax = maxOf(current.maxSeconds, nextRemaining)
        val nextUntil = computeUntilLabel(((nextRemaining + 59) / 60).coerceAtLeast(1))

        _timerState.value = current.copy(
            sessionTitle = title,
            remainingSeconds = nextRemaining,
            maxSeconds = nextMax,
            isPaused = false,
            isActive = true,
            untilLabel = nextUntil,
        )

        startTicker(appContext)
        refreshOverlayPermission(appContext)
        FocusOverlayService.startOrUpdate(appContext)

        scope.launch {
            val repo = repository(appContext)
            repo.startSession(
                title = title,
                durationMinutes = (nextMax / 60).coerceAtLeast(1),
                untilLabel = nextUntil,
            )
            repo.saveRemainingSeconds(nextRemaining)
        }
    }

    fun startCurrentPreviewSession(context: Context) {
        val current = _timerState.value
        val mins = (current.remainingSeconds / 60).coerceAtLeast(1)
        startFocusSession(
            context = context,
            minutes = mins,
            title = current.sessionTitle,
        )
    }

    fun togglePause(context: Context) {
        val appContext = context.applicationContext
        _timerState.update { current ->
            if (!current.isActive) {
                current.copy(isPaused = !current.isPaused)
            } else {
                val nextPaused = !current.isPaused
                scope.launch {
                    repository(appContext).saveRemainingSeconds(current.remainingSeconds)
                }
                current.copy(isPaused = nextPaused)
            }
        }
    }

    fun addFiveMinutes(context: Context) {
        val appContext = context.applicationContext
        _timerState.update { current ->
            val added = 5 * 60
            val nextRemaining = current.remainingSeconds + added
            val nextMax = maxOf(current.maxSeconds, nextRemaining)
            val nextUntil = computeUntilLabel((nextRemaining / 60).coerceAtLeast(1))
            scope.launch {
                val repo = repository(appContext)
                repo.startSession(
                    title = current.sessionTitle,
                    durationMinutes = (nextMax / 60).coerceAtLeast(1),
                    untilLabel = nextUntil,
                )
                repo.saveRemainingSeconds(nextRemaining)
            }
            current.copy(
                remainingSeconds = nextRemaining,
                maxSeconds = nextMax,
                untilLabel = nextUntil,
            )
        }
    }

    fun resetCurrentSession(context: Context) {
        val appContext = context.applicationContext
        _timerState.update { current ->
            val resetRemaining = current.maxSeconds.coerceAtLeast(60)
            val nextUntil = computeUntilLabel((resetRemaining / 60).coerceAtLeast(1))
            scope.launch {
                repository(appContext).saveRemainingSeconds(resetRemaining)
            }
            current.copy(
                remainingSeconds = resetRemaining,
                isPaused = false,
                untilLabel = nextUntil,
            )
        }
    }

    fun endFocusSession(context: Context) {
        val appContext = context.applicationContext
        tickerJob?.cancel()
        tickerJob = null
        _allowedAppPassThrough.value = null
        stopAmbientAudio()
        _timerState.update { current ->
            current.copy(
                isActive = false,
                isPaused = false,
            )
        }
        FocusOverlayService.stop(appContext)
    }

    /**
     * Launches a permitted external app from the Rules allowlist and transitions the
     * system overlay into a non-blocking floating timer pill so the app is usable.
     * Returns true if an Android activity was launched, false if unavailable on device.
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
                if (_timerState.value.isActive) {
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

    private fun startTicker(appContext: Context) {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            var ticksSinceSave = 0
            while (isActive) {
                delay(1000L)
                var completed = false
                var saveValue: Int? = null

                _timerState.update { current ->
                    if (!current.isActive) {
                        current
                    } else if (!current.isPaused && current.remainingSeconds > 0) {
                        val nextRemaining = current.remainingSeconds - 1
                        ticksSinceSave++
                        if (nextRemaining == 0) {
                            completed = true
                            saveValue = 0
                            current.copy(
                                remainingSeconds = 0,
                                isActive = false,
                                isPaused = false,
                            )
                        } else {
                            if (ticksSinceSave >= 5) {
                                ticksSinceSave = 0
                                saveValue = nextRemaining
                            }
                            current.copy(remainingSeconds = nextRemaining)
                        }
                    } else {
                        current
                    }
                }

                saveValue?.let { remaining ->
                    repository(appContext).saveRemainingSeconds(remaining)
                }

                if (completed) {
                    stopAmbientAudio()
                    FocusOverlayService.stop(appContext)
                    break
                }
            }
        }
    }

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

    private fun computeUntilLabel(durationMinutes: Int): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.MINUTE, durationMinutes.coerceAtLeast(1))
        val fmt = SimpleDateFormat("hh:mm a", Locale.US)
        return "Until ${fmt.format(cal.time)}"
    }
}
