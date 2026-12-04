package com.example.service

import com.example.data.FocusScheduleEntity
import com.example.prayer.AdhanPrayerCalculator
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

enum class FocusWindowSource {
    MANUAL,
    SCHEDULE,
    PRAYER,
}

/**
 * Stateless representation of a currently active focus lock window defined by
 * wall-clock epoch millisecond boundaries.
 */
data class ActiveFocusWindow(
    val title: String,
    val startTimeMillis: Long,
    val endTimeMillis: Long,
    val source: FocusWindowSource,
    val isPaused: Boolean = false,
    val pausedRemainingMillis: Long? = null,
) {
    val durationMillis: Long
        get() = (endTimeMillis - startTimeMillis).coerceAtLeast(1_000L)
}

/**
 * Persisted DataStore state for a manual focus window and the monotonic clock anchor
 * used to detect wall-clock tampering during any active focus window.
 */
data class PersistedManualWindow(
    val title: String = "Deep Work",
    val startTimeMillis: Long = 0L,
    val endTimeMillis: Long = 0L,
    val isPaused: Boolean = false,
    val pausedRemainingMillis: Long = 0L,
    val clockAnchorWallMillis: Long = 0L,
    val clockAnchorElapsedMillis: Long = -1L,
    val clockAnchorBootCount: Int = -1,
    val dismissedUntilMillis: Long = 0L,
) {
    val hasActiveManualBounds: Boolean
        get() = endTimeMillis > startTimeMillis && startTimeMillis > 0L

    val hasClockAnchor: Boolean
        get() = clockAnchorWallMillis > 0L && clockAnchorElapsedMillis >= 0L
}

data class ClockEvaluation(
    val effectiveNowMillis: Long,
    val tampered: Boolean,
    val rebooted: Boolean,
)

data class FocusWindowEvaluation(
    val activeWindow: ActiveFocusWindow?,
    val clock: ClockEvaluation,
) {
    val isActive: Boolean
        get() = activeWindow != null
}

/**
 * Pure, stateless window evaluator that determines whether focus enforcement is active
 * at a given instant by comparing the clock (with monotonic tamper protection) against
 * all enabled schedules, prayer windows, and the persisted manual session.
 */
object FocusWindowEngine {

    /** Maximum focus window duration: 24 hours (1440 minutes). */
    const val MAX_WINDOW_MINUTES: Int = 24 * 60

    /** Tolerance before wall-clock vs elapsedRealtime divergence is treated as clock tampering. */
    const val CLOCK_TAMPER_TOLERANCE_MS: Long = 60_000L

    /**
     * Evaluates wall clock vs monotonic [nowElapsedMillis] relative to a previously stored
     * anchor pair.
     *
     * - If the device rebooted (detected by [currentBootCount] changing or [nowElapsedMillis]
     *   resetting below [anchorElapsedMillis]), elapsed deltas cannot be compared across boots,
     *   so [nowWallMillis] is used and [ClockEvaluation.rebooted] is set to true for re-anchoring.
     * - Within the same boot, if `|wallDelta - elapsedDelta| > toleranceMs`, wall-clock tampering
     *   is detected and [effectiveNowMillis] is computed monotonically from the anchor as
     *   `anchorWallMillis + elapsedDelta`, keeping active windows locked until their original end.
     */
    fun evaluateClock(
        nowWallMillis: Long,
        nowElapsedMillis: Long,
        anchorWallMillis: Long,
        anchorElapsedMillis: Long,
        anchorBootCount: Int = -1,
        currentBootCount: Int = -1,
        toleranceMs: Long = CLOCK_TAMPER_TOLERANCE_MS,
    ): ClockEvaluation {
        if (anchorWallMillis <= 0L || anchorElapsedMillis < 0L) {
            return ClockEvaluation(
                effectiveNowMillis = nowWallMillis,
                tampered = false,
                rebooted = false,
            )
        }

        val bootCountChanged = anchorBootCount >= 0 && currentBootCount >= 0 && currentBootCount != anchorBootCount
        val elapsedReset = nowElapsedMillis < anchorElapsedMillis
        if (bootCountChanged || elapsedReset) {
            return ClockEvaluation(
                effectiveNowMillis = nowWallMillis,
                tampered = false,
                rebooted = true,
            )
        }

        val wallDelta = nowWallMillis - anchorWallMillis
        val elapsedDelta = nowElapsedMillis - anchorElapsedMillis
        val drift = abs(wallDelta - elapsedDelta)
        if (drift > toleranceMs) {
            return ClockEvaluation(
                effectiveNowMillis = anchorWallMillis + elapsedDelta,
                tampered = true,
                rebooted = false,
            )
        }

        return ClockEvaluation(
            effectiveNowMillis = nowWallMillis,
            tampered = false,
            rebooted = false,
        )
    }

    /**
     * Stateless check answering whether ANY focus window (manual, enabled schedule, or
     * enabled Islamic prayer window) is currently active at the given clock instant.
     */
    fun isFocusActiveNow(
        nowWallMillis: Long,
        nowElapsedMillis: Long,
        manualWindow: PersistedManualWindow,
        schedules: List<FocusScheduleEntity>,
        autoStartSchedules: Boolean,
        prayerSettings: PrayerSettings,
        currentBootCount: Int = -1,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Boolean = evaluateActiveWindow(
        nowWallMillis = nowWallMillis,
        nowElapsedMillis = nowElapsedMillis,
        manualWindow = manualWindow,
        schedules = schedules,
        autoStartSchedules = autoStartSchedules,
        prayerSettings = prayerSettings,
        currentBootCount = currentBootCount,
        timeZone = timeZone,
    ).isActive

    /**
     * Evaluates all candidate windows (persisted manual session, all enabled schedules, and all
     * enabled prayer windows — checking both yesterday and today so midnight-crossing windows
     * up to 24 hours are always detected) and returns the active window with the latest end time.
     */
    fun evaluateActiveWindow(
        nowWallMillis: Long,
        nowElapsedMillis: Long,
        manualWindow: PersistedManualWindow,
        schedules: List<FocusScheduleEntity>,
        autoStartSchedules: Boolean,
        prayerSettings: PrayerSettings,
        currentBootCount: Int = -1,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): FocusWindowEvaluation {
        val clock = evaluateClock(
            nowWallMillis = nowWallMillis,
            nowElapsedMillis = nowElapsedMillis,
            anchorWallMillis = manualWindow.clockAnchorWallMillis,
            anchorElapsedMillis = manualWindow.clockAnchorElapsedMillis,
            anchorBootCount = manualWindow.clockAnchorBootCount,
            currentBootCount = currentBootCount,
        )
        val effectiveNow = clock.effectiveNowMillis
        val candidates = mutableListOf<ActiveFocusWindow>()

        // 1. Persisted manual focus window
        if (manualWindow.hasActiveManualBounds) {
            if (manualWindow.isPaused && manualWindow.pausedRemainingMillis > 0L) {
                val endFromPause = effectiveNow + manualWindow.pausedRemainingMillis
                candidates.add(
                    ActiveFocusWindow(
                        title = manualWindow.title.ifBlank { "Deep Work" },
                        startTimeMillis = manualWindow.startTimeMillis,
                        endTimeMillis = maxOf(manualWindow.endTimeMillis, endFromPause),
                        source = FocusWindowSource.MANUAL,
                        isPaused = true,
                        pausedRemainingMillis = manualWindow.pausedRemainingMillis,
                    )
                )
            } else if (effectiveNow >= manualWindow.startTimeMillis && effectiveNow < manualWindow.endTimeMillis) {
                candidates.add(
                    ActiveFocusWindow(
                        title = manualWindow.title.ifBlank { "Deep Work" },
                        startTimeMillis = manualWindow.startTimeMillis,
                        endTimeMillis = manualWindow.endTimeMillis,
                        source = FocusWindowSource.MANUAL,
                        isPaused = false,
                    )
                )
            }
        }

        // 2. Enabled recurring schedules (check yesterday and today to support crossing midnight)
        if (autoStartSchedules) {
            val baseCal = Calendar.getInstance(timeZone).apply {
                timeInMillis = effectiveNow
            }
            schedules
                .filter { it.isEnabled && it.activeDays.isNotEmpty() }
                .forEach { schedule ->
                    val durationMinutes = schedule.durationMinutes.coerceIn(1, MAX_WINDOW_MINUTES)
                    val durationMillis = durationMinutes * 60_000L
                    for (dayOffset in -1..0) {
                        val probe = (baseCal.clone() as Calendar).apply {
                            add(Calendar.DAY_OF_YEAR, dayOffset)
                            set(Calendar.HOUR_OF_DAY, schedule.hour24.coerceIn(0, 23))
                            set(Calendar.MINUTE, schedule.minute.coerceIn(0, 59))
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        val dayIndex = calendarDayToMaskIndex(probe.get(Calendar.DAY_OF_WEEK))
                        if (dayIndex !in schedule.activeDays) continue

                        val startMillis = probe.timeInMillis
                        val endMillis = startMillis + durationMillis
                        if (effectiveNow >= startMillis && effectiveNow < endMillis &&
                            endMillis > manualWindow.dismissedUntilMillis
                        ) {
                            candidates.add(
                                ActiveFocusWindow(
                                    title = schedule.label.ifBlank { "Focus Session" },
                                    startTimeMillis = startMillis,
                                    endTimeMillis = endMillis,
                                    source = FocusWindowSource.SCHEDULE,
                                )
                            )
                        }
                    }
                }
        }

        // 3. Enabled Islamic prayer windows (check yesterday and today to support crossing midnight)
        if (prayerSettings.enabled) {
            val baseCal = Calendar.getInstance(timeZone).apply {
                timeInMillis = effectiveNow
            }
            val offsetMillis = prayerSettings.offsetMinutes.coerceIn(-15, 15) * 60_000L
            for (dayOffset in -1..0) {
                val probe = (baseCal.clone() as Calendar).apply {
                    add(Calendar.DAY_OF_YEAR, dayOffset)
                }
                val isFriday = probe.get(Calendar.DAY_OF_WEEK) == Calendar.FRIDAY
                val prayerTimes = AdhanPrayerCalculator.computePrayerTimesForCalendar(probe, prayerSettings)

                PrayerName.entries.forEach { prayer ->
                    if (!prayerSettings.isPrayerEnabled(prayer)) return@forEach
                    val startMillis = AdhanPrayerCalculator.adhanMillisFor(prayerTimes, prayer) + offsetMillis
                    val durationMinutes = prayerSettings.durationFor(prayer, isFriday)
                        .coerceIn(1, MAX_WINDOW_MINUTES)
                    val endMillis = startMillis + durationMinutes * 60_000L
                    if (effectiveNow >= startMillis && effectiveNow < endMillis &&
                        endMillis > manualWindow.dismissedUntilMillis
                    ) {
                        candidates.add(
                            ActiveFocusWindow(
                                title = prayerSettings.sessionTitleFor(prayer, isFriday),
                                startTimeMillis = startMillis,
                                endTimeMillis = endMillis,
                                source = FocusWindowSource.PRAYER,
                            )
                        )
                    }
                }
            }
        }

        if (candidates.isEmpty()) {
            return FocusWindowEvaluation(activeWindow = null, clock = clock)
        }

        // Prefer active (unpaused) windows over paused ones; among them pick the latest end time
        // so overlapping sessions (e.g., prayer inside a long scheduled window) never end early.
        val unpaused = candidates.filterNot { it.isPaused }
        val selected = if (unpaused.isNotEmpty()) {
            unpaused.maxBy { it.endTimeMillis }
        } else {
            candidates.maxBy { it.endTimeMillis }
        }

        return FocusWindowEvaluation(activeWindow = selected, clock = clock)
    }

    /**
     * Computes remaining seconds strictly from the window's end timestamp and effective clock,
     * never from a decremented counter.
     */
    fun remainingSecondsFor(
        window: ActiveFocusWindow,
        effectiveNowMillis: Long,
    ): Int {
        val remainingMillis = if (window.isPaused && window.pausedRemainingMillis != null) {
            window.pausedRemainingMillis
        } else {
            window.endTimeMillis - effectiveNowMillis
        }
        if (remainingMillis <= 0L) return 0
        return ((remainingMillis + 999L) / 1_000L).toInt()
    }

    fun calendarDayToMaskIndex(dayOfWeek: Int): Int = when (dayOfWeek) {
        Calendar.MONDAY -> 0
        Calendar.TUESDAY -> 1
        Calendar.WEDNESDAY -> 2
        Calendar.THURSDAY -> 3
        Calendar.FRIDAY -> 4
        Calendar.SATURDAY -> 5
        Calendar.SUNDAY -> 6
        else -> 0
    }
}
