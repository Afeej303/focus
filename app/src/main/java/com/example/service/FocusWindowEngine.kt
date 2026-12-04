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
) {
    val durationMillis: Long
        get() = (endTimeMillis - startTimeMillis).coerceAtLeast(1_000L)
}

/**
 * Earliest future scheduled or prayer focus window relative to a given instant.
 */
data class UpcomingFocusWindow(
    val title: String,
    val startTimeMillis: Long,
    val endTimeMillis: Long,
    val source: FocusWindowSource,
)

/**
 * Persisted DataStore state for a manual focus window and the always-on monotonic clock anchor
 * used to detect wall-clock tampering before or during any focus window.
 */
data class PersistedManualWindow(
    val title: String = "Deep Work",
    val startTimeMillis: Long = 0L,
    val endTimeMillis: Long = 0L,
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
    val nextBoundaryMillis: Long = Long.MAX_VALUE,
    val fromCache: Boolean = false,
) {
    val isActive: Boolean
        get() = activeWindow != null
}

/**
 * Caches the resolved active focus window and the next boundary timestamp (earliest future
 * start or end across manual windows, enabled schedules, and enabled prayer windows) so
 * repeated evaluations between boundaries avoid recomputing Adhan astronomical times and
 * schedule projections.
 *
 * Automatically recomputes whenever:
 * - Effective time passes [nextBoundaryMillis] or moves earlier than the cached span
 * - Clock tampering or reboot is detected
 * - Schedules, prayer settings, manual window bounds, or pinned timezone change
 * - [invalidate] is called explicitly (e.g., on clock/timezone broadcast or settings update)
 */
class FocusWindowBoundaryCache {

    private data class CacheKey(
        val manualTitle: String,
        val manualStartMillis: Long,
        val manualEndMillis: Long,
        val dismissedUntilMillis: Long,
        val schedules: List<FocusScheduleEntity>,
        val autoStartSchedules: Boolean,
        val prayerSettings: PrayerSettings,
        val timeZoneId: String,
    )

    private data class CachedEntry(
        val key: CacheKey,
        val validFromMillis: Long,
        val nextBoundaryMillis: Long,
        val activeWindow: ActiveFocusWindow?,
    )

    private val lock = Any()

    @Volatile
    private var entry: CachedEntry? = null

    @Volatile
    var recomputationCount: Int = 0
        private set

    fun invalidate() {
        synchronized(lock) {
            entry = null
        }
    }

    fun evaluate(
        nowWallMillis: Long,
        nowElapsedMillis: Long,
        manualWindow: PersistedManualWindow,
        schedules: List<FocusScheduleEntity>,
        autoStartSchedules: Boolean,
        prayerSettings: PrayerSettings,
        currentBootCount: Int = -1,
        timeZone: TimeZone,
    ): FocusWindowEvaluation {
        val clock = FocusWindowEngine.evaluateClock(
            nowWallMillis = nowWallMillis,
            nowElapsedMillis = nowElapsedMillis,
            anchorWallMillis = manualWindow.clockAnchorWallMillis,
            anchorElapsedMillis = manualWindow.clockAnchorElapsedMillis,
            anchorBootCount = manualWindow.clockAnchorBootCount,
            currentBootCount = currentBootCount,
        )
        val effectiveNow = clock.effectiveNowMillis
        val key = CacheKey(
            manualTitle = manualWindow.title,
            manualStartMillis = manualWindow.startTimeMillis,
            manualEndMillis = manualWindow.endTimeMillis,
            dismissedUntilMillis = manualWindow.dismissedUntilMillis,
            schedules = schedules,
            autoStartSchedules = autoStartSchedules,
            prayerSettings = prayerSettings,
            timeZoneId = timeZone.id,
        )

        synchronized(lock) {
            val cached = entry
            if (cached != null &&
                cached.key == key &&
                !clock.tampered &&
                !clock.rebooted &&
                effectiveNow >= cached.validFromMillis &&
                effectiveNow < cached.nextBoundaryMillis
            ) {
                return FocusWindowEvaluation(
                    activeWindow = cached.activeWindow,
                    clock = clock,
                    nextBoundaryMillis = cached.nextBoundaryMillis,
                    fromCache = true,
                )
            }

            val computed = FocusWindowEngine.computeWindowAndNextBoundary(
                effectiveNow = effectiveNow,
                manualWindow = manualWindow,
                schedules = schedules,
                autoStartSchedules = autoStartSchedules,
                prayerSettings = prayerSettings,
                timeZone = timeZone,
            )
            recomputationCount += 1

            // Only store cache when clock is untampered so tampered ticks always re-verify
            // against monotonic anchor boundaries.
            if (!clock.tampered) {
                entry = CachedEntry(
                    key = key,
                    validFromMillis = effectiveNow,
                    nextBoundaryMillis = computed.second,
                    activeWindow = computed.first,
                )
            } else {
                entry = null
            }

            return FocusWindowEvaluation(
                activeWindow = computed.first,
                clock = clock,
                nextBoundaryMillis = computed.second,
                fromCache = false,
            )
        }
    }
}

/**
 * Pure, stateless window evaluator that determines whether focus enforcement is active
 * at a given instant by comparing the clock (with always-on monotonic tamper protection and
 * a pinned timezone) against all enabled schedules, prayer windows, and the persisted
 * manual session.
 */
object FocusWindowEngine {

    /** Maximum focus window duration: 24 hours (1440 minutes). */
    const val MAX_WINDOW_MINUTES: Int = 24 * 60

    /** Tolerance before wall-clock vs elapsedRealtime divergence is treated as clock tampering. */
    const val CLOCK_TAMPER_TOLERANCE_MS: Long = 60_000L

    private const val MAX_CACHE_SPAN_MS: Long = 12 * 60 * 60_000L

    fun resolvePinnedTimeZone(pinnedTimeZoneId: String?): TimeZone {
        val clean = pinnedTimeZoneId?.trim().orEmpty()
        return if (clean.isNotEmpty()) TimeZone.getTimeZone(clean) else TimeZone.getDefault()
    }

    /**
     * Evaluates wall clock vs monotonic [nowElapsedMillis] relative to a previously stored
     * anchor pair.
     *
     * - If the device rebooted (detected by [currentBootCount] changing or [nowElapsedMillis]
     *   resetting below [anchorElapsedMillis]), elapsed deltas cannot be compared across boots,
     *   so [nowWallMillis] is used and [ClockEvaluation.rebooted] is set to true for re-anchoring.
     * - Within the same boot, if `|wallDelta - elapsedDelta| > toleranceMs`, wall-clock tampering
     *   is detected and [effectiveNowMillis] is computed monotonically from the anchor as
     *   `anchorWallMillis + elapsedDelta`, ignoring the spoofed device wall clock.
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
     * Refreshes the persisted monotonic clock anchor whenever no tampering is detected (or on
     * first observation / after reboot), preserving the existing anchor if tampering is active
     * and never clearing the anchor when a window ends.
     */
    fun refreshAnchorIfUntampered(
        current: PersistedManualWindow,
        clock: ClockEvaluation,
        nowWallMillis: Long,
        nowElapsedMillis: Long,
        currentBootCount: Int,
    ): PersistedManualWindow {
        if (clock.tampered) return current
        return current.copy(
            clockAnchorWallMillis = nowWallMillis,
            clockAnchorElapsedMillis = nowElapsedMillis,
            clockAnchorBootCount = currentBootCount,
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
     * enabled prayer windows — checking yesterday, today, and tomorrow in [timeZone] so
     * midnight-crossing windows up to 24 hours and upcoming boundaries are always exact) and
     * returns the active window with the latest end time plus the next boundary timestamp.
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
        val (activeWindow, nextBoundaryMillis) = computeWindowAndNextBoundary(
            effectiveNow = clock.effectiveNowMillis,
            manualWindow = manualWindow,
            schedules = schedules,
            autoStartSchedules = autoStartSchedules,
            prayerSettings = prayerSettings,
            timeZone = timeZone,
        )
        return FocusWindowEvaluation(
            activeWindow = activeWindow,
            clock = clock,
            nextBoundaryMillis = nextBoundaryMillis,
            fromCache = false,
        )
    }

    internal fun computeWindowAndNextBoundary(
        effectiveNow: Long,
        manualWindow: PersistedManualWindow,
        schedules: List<FocusScheduleEntity>,
        autoStartSchedules: Boolean,
        prayerSettings: PrayerSettings,
        timeZone: TimeZone,
    ): Pair<ActiveFocusWindow?, Long> {
        val candidates = mutableListOf<ActiveFocusWindow>()
        var nextBoundary = effectiveNow + MAX_CACHE_SPAN_MS

        fun considerBoundary(timestampMillis: Long) {
            if (timestampMillis > effectiveNow && timestampMillis < nextBoundary) {
                nextBoundary = timestampMillis
            }
        }

        // 1. Persisted manual focus window
        if (manualWindow.hasActiveManualBounds) {
            considerBoundary(manualWindow.startTimeMillis)
            considerBoundary(manualWindow.endTimeMillis)
            if (effectiveNow >= manualWindow.startTimeMillis && effectiveNow < manualWindow.endTimeMillis) {
                candidates.add(
                    ActiveFocusWindow(
                        title = manualWindow.title.ifBlank { "Deep Work" },
                        startTimeMillis = manualWindow.startTimeMillis,
                        endTimeMillis = manualWindow.endTimeMillis,
                        source = FocusWindowSource.MANUAL,
                    )
                )
            }
        }

        // 2. Enabled schedules (one-time and recurring in pinned timeZone)
        if (autoStartSchedules) {
            val baseCal = Calendar.getInstance(timeZone).apply {
                timeInMillis = effectiveNow
            }
            schedules
                .filter { it.isEnabled }
                .forEach { schedule ->
                    val durationMinutes = schedule.durationMinutes.coerceIn(1, MAX_WINDOW_MINUTES)
                    val durationMillis = durationMinutes * 60_000L
                    if (schedule.isOneTime) {
                        val startMillis = schedule.oneTimeStartMillis
                        if (startMillis > 0L) {
                            val endMillis = startMillis + durationMillis
                            if (endMillis > manualWindow.dismissedUntilMillis) {
                                considerBoundary(startMillis)
                                considerBoundary(endMillis)
                            }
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
                    } else {
                        for (dayOffset in -1..1) {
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
                            if (endMillis > manualWindow.dismissedUntilMillis) {
                                considerBoundary(startMillis)
                                considerBoundary(endMillis)
                            }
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
        }

        // 3. Enabled Islamic prayer windows (check yesterday, today, and tomorrow in pinned timeZone)
        if (prayerSettings.enabled) {
            val baseCal = Calendar.getInstance(timeZone).apply {
                timeInMillis = effectiveNow
            }
            val offsetMillis = prayerSettings.offsetMinutes.coerceIn(-15, 15) * 60_000L
            for (dayOffset in -1..1) {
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
                    if (endMillis > manualWindow.dismissedUntilMillis) {
                        considerBoundary(startMillis)
                        considerBoundary(endMillis)
                    }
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

        val selected = candidates.maxByOrNull { it.endTimeMillis }
        return selected to nextBoundary
    }

    /**
     * Computes remaining seconds strictly from the window's end timestamp and effective clock,
     * never from a decremented counter.
     */
    fun remainingSecondsFor(
        window: ActiveFocusWindow,
        effectiveNowMillis: Long,
    ): Int {
        val remainingMillis = window.endTimeMillis - effectiveNowMillis
        if (remainingMillis <= 0L) return 0
        return ((remainingMillis + 999L) / 1_000L).toInt()
    }

    /**
     * Finds the earliest upcoming scheduled or prayer focus window whose start time is strictly
     * after [nowMillis] in the pinned [timeZone]. Returns null if no schedules or prayers are active.
     */
    fun computeNextUpcomingWindow(
        nowMillis: Long,
        schedules: List<FocusScheduleEntity>,
        autoStartSchedules: Boolean,
        prayerSettings: PrayerSettings,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): UpcomingFocusWindow? {
        var earliest: UpcomingFocusWindow? = null

        fun consider(candidate: UpcomingFocusWindow) {
            if (candidate.startTimeMillis <= nowMillis) return
            val current = earliest
            if (current == null || candidate.startTimeMillis < current.startTimeMillis) {
                earliest = candidate
            }
        }

        val baseCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
        }

        if (autoStartSchedules) {
            schedules
                .filter { it.isEnabled }
                .forEach { schedule ->
                    val durationMillis = schedule.durationMinutes.coerceIn(1, MAX_WINDOW_MINUTES) * 60_000L
                    if (schedule.isOneTime) {
                        val startMillis = schedule.oneTimeStartMillis
                        if (startMillis > nowMillis) {
                            consider(
                                UpcomingFocusWindow(
                                    title = schedule.label.ifBlank { "Focus Session" },
                                    startTimeMillis = startMillis,
                                    endTimeMillis = startMillis + durationMillis,
                                    source = FocusWindowSource.SCHEDULE,
                                ),
                            )
                        }
                    } else {
                        for (dayOffset in 0..7) {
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
                            if (startMillis > nowMillis) {
                                consider(
                                    UpcomingFocusWindow(
                                        title = schedule.label.ifBlank { "Focus Session" },
                                        startTimeMillis = startMillis,
                                        endTimeMillis = startMillis + durationMillis,
                                        source = FocusWindowSource.SCHEDULE,
                                    ),
                                )
                                break
                            }
                        }
                    }
                }
        }

        if (prayerSettings.enabled) {
            val offsetMillis = prayerSettings.offsetMinutes.coerceIn(-15, 15) * 60_000L
            for (dayOffset in 0..1) {
                val probe = (baseCal.clone() as Calendar).apply {
                    add(Calendar.DAY_OF_YEAR, dayOffset)
                }
                val isFriday = probe.get(Calendar.DAY_OF_WEEK) == Calendar.FRIDAY
                val prayerTimes = AdhanPrayerCalculator.computePrayerTimesForCalendar(probe, prayerSettings)
                PrayerName.entries.forEach { prayer ->
                    if (!prayerSettings.isPrayerEnabled(prayer)) return@forEach
                    val startMillis = AdhanPrayerCalculator.adhanMillisFor(prayerTimes, prayer) + offsetMillis
                    if (startMillis > nowMillis) {
                        val durationMillis = prayerSettings.durationFor(prayer, isFriday)
                            .coerceIn(1, MAX_WINDOW_MINUTES) * 60_000L
                        consider(
                            UpcomingFocusWindow(
                                title = prayerSettings.sessionTitleFor(prayer, isFriday),
                                startTimeMillis = startMillis,
                                endTimeMillis = startMillis + durationMillis,
                                source = FocusWindowSource.PRAYER,
                            ),
                        )
                    }
                }
            }
        }

        return earliest
    }

    /**
     * Computes the next strict-future start timestamp for a one-time schedule at [hour24]:[minute]
     * in the pinned [timeZone] (today if strictly after [nowMillis], otherwise tomorrow).
     */
    fun computeNextOneTimeStartMillis(
        hour24: Int,
        minute: Int,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Long {
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, hour24.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= nowMillis) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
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

