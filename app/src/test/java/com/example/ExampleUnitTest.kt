package com.example

import com.example.data.AppRule
import com.example.data.AppRuleMode
import com.example.data.FocusScheduleEntity
import com.example.prayer.AdhanPrayerCalculator
import com.example.prayer.PrayerAsrMadhab
import com.example.prayer.PrayerCalcMethod
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import com.example.service.AppRuleChangeResolution
import com.example.service.AppRulePolicyEngine
import com.example.service.BlockReason
import com.example.service.FocusGuardEvaluator
import com.example.service.FocusScheduleScheduler
import com.example.service.UsageEventKind
import com.example.service.UsageEventSample
import com.example.ui.state.ActiveTimerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ExampleUnitTest {

    @Test
    fun scheduleScheduler_computesFutureTriggerTime() {
        val now = 1_700_000_000_000L
        val schedule = FocusScheduleEntity(
            id = 1L,
            label = "Morning Deep Work",
            hour24 = 8,
            minute = 30,
            durationMinutes = 90,
            daysMask = "0,1,2,3,4,5,6",
            isEnabled = true,
        )
        val next = FocusScheduleScheduler.computeNextTriggerMillis(schedule, nowMillis = now)
        assertNotNull(next)
        assertTrue(next!! > now)
    }

    @Test
    fun activeTimerState_formatsTimeAndProgressAccurately() {
        val timer = ActiveTimerState(
            sessionTitle = "Deep Work",
            remainingSeconds = 23 * 60 + 40,
            maxSeconds = 45 * 60,
            isActive = true,
        )
        assertEquals("23:40", timer.formattedTime)
        assertEquals((23 * 60 + 40).toFloat() / (45 * 60).toFloat(), timer.progressFraction, 0.001f)
    }

    @Test
    fun adhanCalculator_ordersFiveDailyPrayersChronologically() {
        val tz = TimeZone.getTimeZone("Asia/Riyadh")
        val cal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.MARCH, 15, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val settings = PrayerSettings(
            enabled = true,
            locationName = "Makkah, Saudi Arabia",
            latitude = 21.4225,
            longitude = 39.8262,
            calcMethod = PrayerCalcMethod.UMM_AL_QURA,
            asrMadhab = PrayerAsrMadhab.STANDARD,
        )

        val slots = AdhanPrayerCalculator.computeTodaySlots(settings, cal.timeInMillis, tz)
        assertEquals(5, slots.size)
        for (i in 0 until slots.lastIndex) {
            assertTrue(
                "Expected ${slots[i].prayer} before ${slots[i + 1].prayer}",
                slots[i].adhanTimeMillis < slots[i + 1].adhanTimeMillis,
            )
        }
    }

    @Test
    fun adhanCalculator_hanafiAsrIsLaterThanStandardShafiAsr() {
        val tz = TimeZone.getTimeZone("America/New_York")
        val cal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JUNE, 21, 9, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val base = PrayerSettings(
            enabled = true,
            locationName = "New York, USA",
            latitude = 40.7128,
            longitude = -74.0060,
            calcMethod = PrayerCalcMethod.ISNA,
        )

        val standardSlots = AdhanPrayerCalculator.computeTodaySlots(
            base.copy(asrMadhab = PrayerAsrMadhab.STANDARD),
            cal.timeInMillis,
            tz,
        )
        val hanafiSlots = AdhanPrayerCalculator.computeTodaySlots(
            base.copy(asrMadhab = PrayerAsrMadhab.HANAFI),
            cal.timeInMillis,
            tz,
        )

        val standardAsr = standardSlots.first { it.prayer == PrayerName.ASR }.adhanTimeMillis
        val hanafiAsr = hanafiSlots.first { it.prayer == PrayerName.ASR }.adhanTimeMillis
        assertTrue("Expected Hanafi Asr ($hanafiAsr) > Standard Asr ($standardAsr)", hanafiAsr > standardAsr)
    }

    @Test
    fun adhanCalculator_appliesOffsetAndFridayJumuahDuration() {
        val tz = TimeZone.getTimeZone("Asia/Karachi")
        // 2026-06-19 is a Friday
        val fridayCal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JUNE, 19, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals(Calendar.FRIDAY, fridayCal.get(Calendar.DAY_OF_WEEK))

        val settings = PrayerSettings(
            enabled = true,
            locationName = "Karachi, Pakistan",
            latitude = 24.8607,
            longitude = 67.0011,
            calcMethod = PrayerCalcMethod.KARACHI,
            offsetMinutes = -10,
            dhuhrDurationMinutes = 15,
            jumuahDurationMinutes = 50,
        )

        val slots = AdhanPrayerCalculator.computeTodaySlots(settings, fridayCal.timeInMillis, tz)
        val dhuhr = slots.first { it.prayer == PrayerName.DHUHR }
        assertTrue(dhuhr.isFridayJumuah)
        assertEquals("Jumu'ah", dhuhr.displayTitle)
        assertEquals("Jumu'ah Prayer", dhuhr.sessionTitle)
        assertEquals(50, dhuhr.durationMinutes)
        assertEquals(dhuhr.adhanTimeMillis - 10 * 60_000L, dhuhr.triggerTimeMillis)
    }

    @Test
    fun adhanCalculator_nextTriggerMillisIsAlwaysStrictlyInFuture() {
        val tz = TimeZone.getTimeZone("UTC")
        val lateNight = Calendar.getInstance(tz).apply {
            set(2026, Calendar.APRIL, 10, 23, 55, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val settings = PrayerSettings(
            enabled = true,
            locationName = "London, UK",
            latitude = 51.5072,
            longitude = -0.1276,
            calcMethod = PrayerCalcMethod.MWL,
        )

        PrayerName.entries.forEach { prayer ->
            val next = AdhanPrayerCalculator.computeNextTriggerMillis(prayer, settings, lateNight, tz)
            assertTrue("Expected $prayer trigger ($next) > now ($lateNight)", next > lateNight)
        }
    }

    @Test
    fun focusGuard_blocksSettingsAndUnapprovedAppsDuringActiveFocus() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val allowed = setOf("com.google.android.dialer", "com.google.android.calendar")
        val ime = setOf("com.google.android.inputmethod.latin")

        assertTrue(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = "com.android.settings",
                ownPackageName = ownPkg,
                allowedExternalPackages = allowed,
                activeImePackages = ime,
                isFocusActive = true,
                guardEnabled = true,
            )
        )
        assertTrue(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = "com.google.android.permissioncontroller",
                ownPackageName = ownPkg,
                allowedExternalPackages = allowed,
                activeImePackages = ime,
                isFocusActive = true,
                guardEnabled = true,
            )
        )
        assertTrue(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = "com.google.android.youtube",
                ownPackageName = ownPkg,
                allowedExternalPackages = allowed,
                activeImePackages = ime,
                isFocusActive = true,
                guardEnabled = true,
            )
        )
    }

    @Test
    fun focusGuard_allowsSystemUiNotificationShadeImeAndPermittedApps() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val allowed = setOf("com.google.android.dialer", "com.google.android.calendar")
        val ime = setOf("com.google.android.inputmethod.latin")

        // Notification shade / Wi-Fi / clock stay usable
        assertFalse(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = "com.android.systemui",
                ownPackageName = ownPkg,
                allowedExternalPackages = allowed,
                activeImePackages = ime,
                isFocusActive = true,
                guardEnabled = true,
            )
        )
        // Active keyboard stays usable
        assertFalse(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = "com.google.android.inputmethod.latin",
                ownPackageName = ownPkg,
                allowedExternalPackages = allowed,
                activeImePackages = ime,
                isFocusActive = true,
                guardEnabled = true,
            )
        )
        // Rules-permitted external app stays usable
        assertFalse(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = "com.google.android.dialer",
                ownPackageName = ownPkg,
                allowedExternalPackages = allowed,
                activeImePackages = ime,
                isFocusActive = true,
                guardEnabled = true,
            )
        )
        // Own app is always allowed
        assertFalse(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = ownPkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = allowed,
                activeImePackages = ime,
                isFocusActive = true,
                guardEnabled = true,
            )
        )
    }

    @Test
    fun focusGuard_doesNothingWhenFocusIsInactiveOrGuardDisabled() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"

        assertFalse(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = "com.android.settings",
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                guardEnabled = true,
            )
        )
        assertFalse(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = "com.android.settings",
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = true,
                guardEnabled = false,
            )
        )
    }

    @Test
    fun isFocusActiveNow_handlesScheduledWindowCrossingMidnight() {
        val tz = TimeZone.getTimeZone("UTC")
        // 2026-06-15 is a Monday (dayIndex = 0). Window starts Mon 22:00 for 10 hours -> Tue 08:00.
        val schedule = FocusScheduleEntity(
            id = 10L,
            label = "Night Lockdown",
            hour24 = 22,
            minute = 0,
            durationMinutes = 10 * 60, // 600 min (> 180 min)
            daysMask = "0", // Monday only
            isEnabled = true,
        )

        val beforeStart = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JUNE, 15, 21, 59, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val afterMidnight = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JUNE, 16, 1, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val afterEnd = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JUNE, 16, 8, 1, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        assertFalse(
            com.example.service.FocusWindowEngine.isFocusActiveNow(
                nowWallMillis = beforeStart,
                nowElapsedMillis = 100_000L,
                manualWindow = com.example.service.PersistedManualWindow(),
                schedules = listOf(schedule),
                autoStartSchedules = true,
                prayerSettings = PrayerSettings(enabled = false),
                timeZone = tz,
            )
        )
        assertTrue(
            com.example.service.FocusWindowEngine.isFocusActiveNow(
                nowWallMillis = afterMidnight,
                nowElapsedMillis = 200_000L,
                manualWindow = com.example.service.PersistedManualWindow(),
                schedules = listOf(schedule),
                autoStartSchedules = true,
                prayerSettings = PrayerSettings(enabled = false),
                timeZone = tz,
            )
        )
        assertFalse(
            com.example.service.FocusWindowEngine.isFocusActiveNow(
                nowWallMillis = afterEnd,
                nowElapsedMillis = 300_000L,
                manualWindow = com.example.service.PersistedManualWindow(),
                schedules = listOf(schedule),
                autoStartSchedules = true,
                prayerSettings = PrayerSettings(enabled = false),
                timeZone = tz,
            )
        )
    }

    @Test
    fun isFocusActiveNow_handlesPrayerWindowCrossingMidnight() {
        val tz = TimeZone.getTimeZone("Asia/Riyadh")
        // Enable Maghrib for 14 hours (840 min, Maghrib ~18:30 -> next morning ~08:30)
        val settings = PrayerSettings(
            enabled = true,
            locationName = "Makkah, Saudi Arabia",
            latitude = 21.4225,
            longitude = 39.8262,
            calcMethod = PrayerCalcMethod.UMM_AL_QURA,
            fajrEnabled = false,
            dhuhrEnabled = false,
            asrEnabled = false,
            maghribEnabled = true,
            maghribDurationMinutes = 14 * 60,
            ishaEnabled = false,
        )

        val nextMorning0300 = Calendar.getInstance(tz).apply {
            set(2026, Calendar.MARCH, 16, 3, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val eval = com.example.service.FocusWindowEngine.evaluateActiveWindow(
            nowWallMillis = nextMorning0300,
            nowElapsedMillis = 500_000L,
            manualWindow = com.example.service.PersistedManualWindow(),
            schedules = emptyList(),
            autoStartSchedules = false,
            prayerSettings = settings,
            timeZone = tz,
        )
        assertTrue("Expected Maghrib-to-morning window to remain active at 03:00", eval.isActive)
        assertEquals("Maghrib Prayer", eval.activeWindow?.title)
    }

    @Test
    fun isFocusActiveNow_survivesRebootMidWindow() {
        val startWall = 1_750_000_000_000L
        val endWall = startWall + 6 * 60 * 60_000L // 6-hour manual window
        val persistedBeforeReboot = com.example.service.PersistedManualWindow(
            title = "Deep Work",
            startTimeMillis = startWall,
            endTimeMillis = endWall,
            clockAnchorWallMillis = startWall,
            clockAnchorElapsedMillis = 9_000_000L,
            clockAnchorBootCount = 12,
        )

        // Device reboots 2 hours into the window: elapsedRealtime resets to 30s (< 9_000_000L)
        // and bootCount increments to 13.
        val afterRebootWall = startWall + 2 * 60 * 60_000L
        val afterRebootElapsed = 30_000L

        val eval = com.example.service.FocusWindowEngine.evaluateActiveWindow(
            nowWallMillis = afterRebootWall,
            nowElapsedMillis = afterRebootElapsed,
            manualWindow = persistedBeforeReboot,
            schedules = emptyList(),
            autoStartSchedules = false,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 13,
        )

        assertTrue("Expected window to stay active after reboot mid-window", eval.isActive)
        assertTrue("Expected reboot to be detected", eval.clock.rebooted)
        assertFalse("Reboot should not be flagged as clock tampering", eval.clock.tampered)
        val remainingSeconds = com.example.service.FocusWindowEngine.remainingSecondsFor(
            eval.activeWindow!!,
            eval.clock.effectiveNowMillis,
        )
        assertEquals(4 * 3600, remainingSeconds)
    }

    @Test
    fun isFocusActiveNow_detectsClockTamperingAndKeepsWindowActiveUntilOriginalEnd() {
        val startWall = 1_750_000_000_000L
        val durationMs = 60 * 60_000L // 60 minutes
        val endWall = startWall + durationMs
        val anchorElapsed = 500_000L

        val persisted = com.example.service.PersistedManualWindow(
            title = "Deep Work",
            startTimeMillis = startWall,
            endTimeMillis = endWall,
            clockAnchorWallMillis = startWall,
            clockAnchorElapsedMillis = anchorElapsed,
            clockAnchorBootCount = 7,
        )

        // 10 real minutes pass (elapsed + 10m), but user sets device clock FORWARD by 3 hours
        val tamperedForwardWall = startWall + 3 * 60 * 60_000L
        val elapsedPlus10m = anchorElapsed + 10 * 60_000L
        val forwardEval = com.example.service.FocusWindowEngine.evaluateActiveWindow(
            nowWallMillis = tamperedForwardWall,
            nowElapsedMillis = elapsedPlus10m,
            manualWindow = persisted,
            schedules = emptyList(),
            autoStartSchedules = false,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 7,
        )
        assertTrue("Window must stay active when clock jumps forward", forwardEval.isActive)
        assertTrue("Forward clock jump must be flagged as tampering", forwardEval.clock.tampered)
        assertEquals(
            50 * 60,
            com.example.service.FocusWindowEngine.remainingSecondsFor(
                forwardEval.activeWindow!!,
                forwardEval.clock.effectiveNowMillis,
            ),
        )

        // User sets device clock BACKWARD by 2 hours while only 15 real minutes have elapsed
        val tamperedBackwardWall = startWall - 2 * 60 * 60_000L
        val elapsedPlus15m = anchorElapsed + 15 * 60_000L
        val backwardEval = com.example.service.FocusWindowEngine.evaluateActiveWindow(
            nowWallMillis = tamperedBackwardWall,
            nowElapsedMillis = elapsedPlus15m,
            manualWindow = persisted,
            schedules = emptyList(),
            autoStartSchedules = false,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 7,
        )
        assertTrue("Window must stay active when clock jumps backward", backwardEval.isActive)
        assertTrue("Backward clock jump must be flagged as tampering", backwardEval.clock.tampered)

        // Once the real 60 minutes actually elapse monotonically, the window ends cleanly
        val elapsedPlus61m = anchorElapsed + 61 * 60_000L
        val expiredAfterRealDuration = com.example.service.FocusWindowEngine.isFocusActiveNow(
            nowWallMillis = tamperedForwardWall + 51 * 60_000L,
            nowElapsedMillis = elapsedPlus61m,
            manualWindow = persisted,
            schedules = emptyList(),
            autoStartSchedules = false,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 7,
        )
        assertFalse("Window should end once original monotonic duration elapses", expiredAfterRealDuration)
    }

    @Test
    fun focusGuard_systemAllowlistAllowsEssentialPackagesAndBlocksRestrictedPackages() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val ime = setOf("com.google.android.inputmethod.latin")

        val alwaysAllowed = listOf(
            "com.android.dialer",
            "com.google.android.dialer",
            "com.android.server.telecom",
            "com.android.incallui",
            "com.samsung.android.dialer",
            "com.samsung.android.incallui",
            "com.samsung.android.telecom",
            "com.android.emergency",
            "com.android.phone",
            "com.android.systemui",
            "android",
            "com.google.android.inputmethod.latin",
            "com.google.android.gms",
            "com.android.documentsui",
            "com.google.android.documentsui",
            "com.google.android.providers.media.module",
        )
        alwaysAllowed.forEach { pkg ->
            assertFalse(
                "Expected system package $pkg to be allowed during focus",
                FocusGuardEvaluator.shouldBlockPackage(
                    packageName = pkg,
                    ownPackageName = ownPkg,
                    allowedExternalPackages = emptySet(),
                    activeImePackages = ime,
                    isFocusActive = true,
                    guardEnabled = true,
                ),
            )
        }

        val alwaysBlocked = listOf(
            "com.android.settings",
            "com.samsung.android.settings",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
        )
        alwaysBlocked.forEach { pkg ->
            assertTrue(
                "Expected restricted package $pkg to remain blocked during focus",
                FocusGuardEvaluator.shouldBlockPackage(
                    packageName = pkg,
                    ownPackageName = ownPkg,
                    allowedExternalPackages = setOf(pkg), // Even if somehow passed in, must stay blocked
                    activeImePackages = ime,
                    isFocusActive = true,
                    guardEnabled = true,
                ),
            )
        }
    }

    @Test
    fun isFocusActiveNow_clockMovedForwardBeforeWindowCannotBypassScheduledWindow() {
        val tz = TimeZone.getTimeZone("UTC")
        // Monday 2026-06-15, scheduled 10:00 - 11:00 UTC
        val schedule = FocusScheduleEntity(
            id = 20L,
            label = "Midday Lock",
            hour24 = 10,
            minute = 0,
            durationMinutes = 60,
            daysMask = "0",
            isEnabled = true,
        )

        val t0900 = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JUNE, 15, 9, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val anchor0 = com.example.service.PersistedManualWindow(
            clockAnchorWallMillis = t0900,
            clockAnchorElapsedMillis = 100_000L,
            clockAnchorBootCount = 4,
        )

        // Untampered check at 09:05 (5 real minutes later) refreshes the persistent anchor even though no window is active
        val t0905 = t0900 + 5 * 60_000L
        val elapsed0905 = 100_000L + 5 * 60_000L
        val eval0905 = com.example.service.FocusWindowEngine.evaluateActiveWindow(
            nowWallMillis = t0905,
            nowElapsedMillis = elapsed0905,
            manualWindow = anchor0,
            schedules = listOf(schedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 4,
            timeZone = tz,
        )
        assertFalse(eval0905.isActive)
        assertFalse(eval0905.clock.tampered)
        val refreshedAnchor = com.example.service.FocusWindowEngine.refreshAnchorIfUntampered(
            current = anchor0,
            clock = eval0905.clock,
            nowWallMillis = t0905,
            nowElapsedMillis = elapsed0905,
            currentBootCount = 4,
        )
        assertEquals(t0905, refreshedAnchor.clockAnchorWallMillis)

        // At 09:10 real time (before window starts), user jumps device clock FORWARD to 11:30
        val spoofed1130 = t0900 + 150 * 60_000L
        val elapsed0910 = 100_000L + 10 * 60_000L
        val eval0910 = com.example.service.FocusWindowEngine.evaluateActiveWindow(
            nowWallMillis = spoofed1130,
            nowElapsedMillis = elapsed0910,
            manualWindow = refreshedAnchor,
            schedules = listOf(schedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 4,
            timeZone = tz,
        )
        assertTrue("Pre-window forward clock jump must be detected", eval0910.clock.tampered)
        assertFalse("Real time is 09:10 so 10:00 window is not active yet", eval0910.isActive)
        val anchorAfterTamper = com.example.service.FocusWindowEngine.refreshAnchorIfUntampered(
            current = refreshedAnchor,
            clock = eval0910.clock,
            nowWallMillis = spoofed1130,
            nowElapsedMillis = elapsed0910,
            currentBootCount = 4,
        )
        // Anchor must NOT be overwritten when tampered
        assertEquals(t0905, anchorAfterTamper.clockAnchorWallMillis)

        // 55 real minutes later (real time 10:05, spoofed device wall clock 12:25):
        // window MUST activate on schedule despite clock having been jumped past 11:00 earlier!
        val spoofed1225 = spoofed1130 + 55 * 60_000L
        val elapsed1005 = elapsed0910 + 55 * 60_000L
        val eval1005 = com.example.service.FocusWindowEngine.evaluateActiveWindow(
            nowWallMillis = spoofed1225,
            nowElapsedMillis = elapsed1005,
            manualWindow = anchorAfterTamper,
            schedules = listOf(schedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 4,
            timeZone = tz,
        )
        assertTrue("10:00-11:00 window must activate at real time 10:05 even with spoofed wall clock", eval1005.isActive)
        assertEquals("Midday Lock", eval1005.activeWindow?.title)
    }

    @Test
    fun isFocusActiveNow_timezoneChangedBeforeWindowDoesNotMovePinnedWindow() {
        val originalDefault = TimeZone.getDefault()
        try {
            val pinnedTzId = "Asia/Riyadh" // UTC+3
            val pinnedTz = com.example.service.FocusWindowEngine.resolvePinnedTimeZone(pinnedTzId)
            // Monday 2026-06-15 22:00 - 23:00 in pinned timezone (Asia/Riyadh)
            val schedule = FocusScheduleEntity(
                id = 21L,
                label = "Pinned Evening Lock",
                hour24 = 22,
                minute = 0,
                durationMinutes = 60,
                daysMask = "0",
                isEnabled = true,
            )

            // User changes device timezone to America/Los_Angeles (UTC-7 in June) before the window
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))

            // 22:15 in Asia/Riyadh (12:15 in Los Angeles): MUST still be active under pinned timezone
            val riyadh2215 = Calendar.getInstance(pinnedTz).apply {
                set(2026, Calendar.JUNE, 15, 22, 15, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            assertTrue(
                "Changing device timezone must not shift the pinned window",
                com.example.service.FocusWindowEngine.isFocusActiveNow(
                    nowWallMillis = riyadh2215,
                    nowElapsedMillis = 500_000L,
                    manualWindow = com.example.service.PersistedManualWindow(),
                    schedules = listOf(schedule),
                    autoStartSchedules = true,
                    prayerSettings = PrayerSettings(enabled = false),
                    timeZone = pinnedTz,
                ),
            )

            // 22:15 in America/Los_Angeles (08:15 next morning in Riyadh): MUST NOT trigger pinned window
            val la2215 = Calendar.getInstance(TimeZone.getTimeZone("America/Los_Angeles")).apply {
                set(2026, Calendar.JUNE, 15, 22, 15, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            assertFalse(
                "Device local 22:15 after timezone change must not trigger pinned Asia/Riyadh window",
                com.example.service.FocusWindowEngine.isFocusActiveNow(
                    nowWallMillis = la2215,
                    nowElapsedMillis = 600_000L,
                    manualWindow = com.example.service.PersistedManualWindow(),
                    schedules = listOf(schedule),
                    autoStartSchedules = true,
                    prayerSettings = PrayerSettings(enabled = false),
                    timeZone = pinnedTz,
                ),
            )
        } finally {
            TimeZone.setDefault(originalDefault)
        }
    }

    @Test
    fun focusGuard_autoTimeOffTreatsGuardAsNotArmed() {
        assertFalse(
            FocusGuardEvaluator.isGuardArmed(
                guardEnabled = true,
                accessibilityEnabled = true,
                usageAccessGranted = true,
                autoTimeEnabled = false,
            ),
        )
        assertTrue(
            FocusGuardEvaluator.isGuardArmed(
                guardEnabled = true,
                accessibilityEnabled = true,
                usageAccessGranted = false,
                autoTimeEnabled = true,
            ),
        )
    }

    @Test
    fun boundaryCache_reusesCachedResultUntilBoundaryThenRecomputesOnBoundarySettingsOrClockChange() {
        val tz = TimeZone.getTimeZone("UTC")
        val cache = com.example.service.FocusWindowBoundaryCache()
        val schedule = FocusScheduleEntity(
            id = 30L,
            label = "Cached Block",
            hour24 = 10,
            minute = 0,
            durationMinutes = 60,
            daysMask = "0", // Monday
            isEnabled = true,
        )

        val t0930 = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JUNE, 15, 9, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val t1000 = t0930 + 30 * 60_000L
        val t1100 = t1000 + 60 * 60_000L

        val anchor = com.example.service.PersistedManualWindow(
            clockAnchorWallMillis = t0930,
            clockAnchorElapsedMillis = 100_000L,
            clockAnchorBootCount = 2,
        )

        // 1. Initial call at 09:30 computes and sets nextBoundary = 10:00
        val first = cache.evaluate(
            nowWallMillis = t0930,
            nowElapsedMillis = 100_000L,
            manualWindow = anchor,
            schedules = listOf(schedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 2,
            timeZone = tz,
        )
        assertFalse(first.isActive)
        assertFalse(first.fromCache)
        assertEquals(t1000, first.nextBoundaryMillis)
        assertEquals(1, cache.recomputationCount)

        // 2. Subsequent calls before 10:00 hit cache with zero extra recomputations
        val at0945 = cache.evaluate(
            nowWallMillis = t0930 + 15 * 60_000L,
            nowElapsedMillis = 100_000L + 15 * 60_000L,
            manualWindow = anchor,
            schedules = listOf(schedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 2,
            timeZone = tz,
        )
        assertFalse(at0945.isActive)
        assertTrue("Expected cache hit before boundary", at0945.fromCache)
        assertEquals(1, cache.recomputationCount)

        // 3. Crossing the 10:00 start boundary forces recomputation and caches until 11:00
        val at1000 = cache.evaluate(
            nowWallMillis = t1000,
            nowElapsedMillis = 100_000L + 30 * 60_000L,
            manualWindow = anchor,
            schedules = listOf(schedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 2,
            timeZone = tz,
        )
        assertTrue(at1000.isActive)
        assertFalse(at1000.fromCache)
        assertEquals(t1100, at1000.nextBoundaryMillis)
        assertEquals(2, cache.recomputationCount)

        // 4. Mid-window check at 10:20 hits cache
        val at1020 = cache.evaluate(
            nowWallMillis = t1000 + 20 * 60_000L,
            nowElapsedMillis = 100_000L + 50 * 60_000L,
            manualWindow = anchor,
            schedules = listOf(schedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 2,
            timeZone = tz,
        )
        assertTrue(at1020.isActive)
        assertTrue("Expected cache hit mid-window", at1020.fromCache)
        assertEquals(2, cache.recomputationCount)

        // 5. Settings change forces recomputation
        val updatedSchedule = schedule.copy(durationMinutes = 90)
        val afterSettingsChange = cache.evaluate(
            nowWallMillis = t1000 + 21 * 60_000L,
            nowElapsedMillis = 100_000L + 51 * 60_000L,
            manualWindow = anchor,
            schedules = listOf(updatedSchedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 2,
            timeZone = tz,
        )
        assertTrue(afterSettingsChange.isActive)
        assertFalse("Settings change must bypass cache", afterSettingsChange.fromCache)
        assertEquals(t1000 + 90 * 60_000L, afterSettingsChange.nextBoundaryMillis)
        assertEquals(3, cache.recomputationCount)

        // 6. Clock tamper forces recomputation and keeps window active
        val afterClockJump = cache.evaluate(
            nowWallMillis = t1000 + 5 * 60 * 60_000L, // jumped 5 hours ahead
            nowElapsedMillis = 100_000L + 52 * 60_000L, // only 22 min into window
            manualWindow = anchor,
            schedules = listOf(updatedSchedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 2,
            timeZone = tz,
        )
        assertTrue(afterClockJump.isActive)
        assertTrue(afterClockJump.clock.tampered)
        assertFalse("Clock jump must bypass cache", afterClockJump.fromCache)
        assertEquals(4, cache.recomputationCount)

        // 7. Passing end boundary (11:30) with untampered clock recomputes to inactive
        val afterEnd = cache.evaluate(
            nowWallMillis = t1000 + 90 * 60_000L,
            nowElapsedMillis = 100_000L + 120 * 60_000L,
            manualWindow = anchor,
            schedules = listOf(updatedSchedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            currentBootCount = 2,
            timeZone = tz,
        )
        assertFalse(afterEnd.isActive)
        assertFalse(afterEnd.fromCache)
        assertEquals(5, cache.recomputationCount)
    }

    @Test
    fun focusGuard_failClosedWhenAutoTimeOffBlocksEverythingExceptSettingsSystemUiDialerAndOwnApp() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val allowedDuringFocus = setOf("com.google.android.calendar", "com.example.allowed")
        val ime = setOf("com.google.android.inputmethod.latin")

        // Allowed in fail-closed AUTO_TIME restricted mode
        val permitted = listOf(
            ownPkg,
            "com.android.settings",
            "com.samsung.android.settings",
            "com.android.systemui",
            "com.android.dialer",
            "com.google.android.dialer",
            "com.samsung.android.dialer",
            "com.android.emergency",
            "com.android.incallui",
            "com.android.server.telecom",
        )
        permitted.forEach { pkg ->
            val decision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = allowedDuringFocus,
                activeImePackages = ime,
                isFocusActive = false,
                guardEnabled = true,
                autoTimeEnabled = false,
            )
            assertFalse("Expected $pkg to remain reachable when AUTO_TIME is off", decision.shouldBlock)
        }

        // Blocked in fail-closed AUTO_TIME restricted mode (even outside focus windows and even if previously allowed)
        val blocked = listOf(
            "com.google.android.youtube",
            "com.instagram.android",
            "com.google.android.calendar",
            "com.example.allowed",
            "com.google.android.apps.nexuslauncher",
        )
        blocked.forEach { pkg ->
            val decision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = allowedDuringFocus,
                activeImePackages = ime,
                isFocusActive = false,
                guardEnabled = true,
                autoTimeEnabled = false,
            )
            assertTrue("Expected $pkg to be blocked when AUTO_TIME is off", decision.shouldBlock)
            assertEquals(BlockReason.AUTO_TIME_DISABLED, decision.reason)
        }
    }

    @Test
    fun appRuleLimitMath_computesForegroundUsageSincePinnedMidnightAndEnforcesDailyLimit() {
        val pinnedTz = TimeZone.getTimeZone("Asia/Riyadh") // UTC+3
        val midnight = Calendar.getInstance(pinnedTz).apply {
            set(2026, Calendar.JULY, 10, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val now = midnight + 14 * 60 * 60_000L // 14:00 local in pinned TZ

        assertEquals(midnight, AppRulePolicyEngine.localMidnightMillis(now, pinnedTz))

        val pkg = "com.instagram.android"
        val events = listOf(
            // Yesterday's usage (must be ignored)
            UsageEventSample(pkg, UsageEventKind.FOREGROUND, midnight - 40 * 60_000L),
            UsageEventSample(pkg, UsageEventKind.BACKGROUND, midnight - 10 * 60_000L),
            // Session 1: 09:00 -> 09:10 (10 min)
            UsageEventSample(pkg, UsageEventKind.FOREGROUND, midnight + 9 * 60 * 60_000L, "MainActivity"),
            UsageEventSample(pkg, UsageEventKind.BACKGROUND, midnight + (9 * 60 + 10) * 60_000L, "MainActivity"),
            // Unrelated app (must be ignored)
            UsageEventSample("com.other.app", UsageEventKind.FOREGROUND, midnight + 10 * 60 * 60_000L),
            UsageEventSample("com.other.app", UsageEventKind.BACKGROUND, midnight + 11 * 60 * 60_000L),
            // Session 2: 12:00 -> 12:12 ended by screen off (12 min)
            UsageEventSample(pkg, UsageEventKind.FOREGROUND, midnight + 12 * 60 * 60_000L, "MainActivity"),
            UsageEventSample("", UsageEventKind.SCREEN_OFF, midnight + (12 * 60 + 12) * 60_000L),
            // Session 3: opened at 13:55 and STILL in foreground at 14:00 (5 min)
            UsageEventSample(pkg, UsageEventKind.FOREGROUND, now - 5 * 60_000L, "FeedActivity"),
        )

        val usedMillis = AppRulePolicyEngine.computeForegroundUsageMillis(
            targetPackage = pkg,
            events = events,
            midnightMillis = midnight,
            effectiveNowMillis = now,
        )
        assertEquals(27 * 60_000L, usedMillis)
        assertFalse(AppRulePolicyEngine.isDailyLimitReached(usedMillis, limitMinutes = 30))
        assertEquals(3 * 60_000L, AppRulePolicyEngine.remainingDailyLimitMillis(usedMillis, limitMinutes = 30))

        val rules = mapOf(
            pkg to AppRule(packageName = pkg, mode = AppRuleMode.DAILY_LIMIT, limitMinutes = 30),
            "com.tiktok.app" to AppRule(packageName = "com.tiktok.app", mode = AppRuleMode.BLOCKED, limitMinutes = 0),
        )

        // Under daily limit -> allowed (3m remaining)
        val underLimit = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = pkg,
            ownPackageName = "com.aistudio.vesperfocus.vqtrmn",
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            guardEnabled = true,
            autoTimeEnabled = true,
            appRulesByPackage = rules,
            usedTodayMillisProvider = { usedMillis },
        )
        assertFalse(underLimit.shouldBlock)

        // 3 more minutes pass (total 30m >= 30m limit) -> blocked!
        val atLimitMillis = AppRulePolicyEngine.computeForegroundUsageMillis(
            targetPackage = pkg,
            events = events,
            midnightMillis = midnight,
            effectiveNowMillis = now + 3 * 60_000L,
        )
        assertEquals(30 * 60_000L, atLimitMillis)
        assertTrue(AppRulePolicyEngine.isDailyLimitReached(atLimitMillis, limitMinutes = 30))
        assertEquals(0L, AppRulePolicyEngine.remainingDailyLimitMillis(atLimitMillis, limitMinutes = 30))

        val atLimit = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = pkg,
            ownPackageName = "com.aistudio.vesperfocus.vqtrmn",
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            guardEnabled = true,
            autoTimeEnabled = true,
            appRulesByPackage = rules,
            usedTodayMillisProvider = { atLimitMillis },
        )
        assertTrue(atLimit.shouldBlock)
        assertEquals(BlockReason.APP_RULE_DAILY_LIMIT_REACHED, atLimit.reason)

        // BLOCKED app is always blocked even with 0 usage and no active focus session
        val alwaysBlocked = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.tiktok.app",
            ownPackageName = "com.aistudio.vesperfocus.vqtrmn",
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            guardEnabled = true,
            autoTimeEnabled = true,
            appRulesByPackage = rules,
            usedTodayMillisProvider = { 0L },
        )
        assertTrue(alwaysBlocked.shouldBlock)
        assertEquals(BlockReason.APP_RULE_BLOCKED, alwaysBlocked.reason)
    }

    @Test
    fun appRuleLimitMath_countsForegroundSessionSpanningLocalMidnight() {
        val tz = TimeZone.getTimeZone("UTC")
        val midnight = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JULY, 10, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val now = midnight + 60 * 60_000L

        val pkg = "com.reddit.frontpage"
        // First event after midnight is BACKGROUND at 00:18 -> counts 18 min since midnight
        val events = listOf(
            UsageEventSample(pkg, UsageEventKind.BACKGROUND, midnight + 18 * 60_000L),
        )
        val used = AppRulePolicyEngine.computeForegroundUsageMillis(pkg, events, midnight, now)
        assertEquals(18 * 60_000L, used)
    }

    @Test
    fun appRuleLooseningDelay_tighteningAppliesImmediatelyAndLooseningWaits24Hours() {
        val t0 = 1_760_000_000_000L
        val pkg = "com.twitter.android"

        // 1. Adding a new DAILY_LIMIT rule is tightening -> applies immediately
        val addRes = AppRulePolicyEngine.resolveRuleChange(
            packageName = pkg,
            existing = null,
            proposedMode = AppRuleMode.DAILY_LIMIT,
            proposedLimitMinutes = 30,
            effectiveNowMillis = t0,
        )
        assertTrue(addRes is AppRuleChangeResolution.ApplyImmediately)
        val rule30 = (addRes as AppRuleChangeResolution.ApplyImmediately).updatedRule!!
        assertEquals(AppRuleMode.DAILY_LIMIT, rule30.mode)
        assertEquals(30, rule30.limitMinutes)

        // 2. Lowering daily limit (30m -> 15m) is tightening -> applies immediately
        val lowerRes = AppRulePolicyEngine.resolveRuleChange(
            packageName = pkg,
            existing = rule30,
            proposedMode = AppRuleMode.DAILY_LIMIT,
            proposedLimitMinutes = 15,
            effectiveNowMillis = t0 + 1_000L,
        )
        assertTrue(lowerRes is AppRuleChangeResolution.ApplyImmediately)
        val rule15 = (lowerRes as AppRuleChangeResolution.ApplyImmediately).updatedRule!!
        assertEquals(15, rule15.limitMinutes)

        // 3. Switching DAILY_LIMIT -> BLOCKED is tightening -> applies immediately
        val toBlockedRes = AppRulePolicyEngine.resolveRuleChange(
            packageName = pkg,
            existing = rule15,
            proposedMode = AppRuleMode.BLOCKED,
            proposedLimitMinutes = null,
            effectiveNowMillis = t0 + 2_000L,
        )
        assertTrue(toBlockedRes is AppRuleChangeResolution.ApplyImmediately)
        val blockedRule = (toBlockedRes as AppRuleChangeResolution.ApplyImmediately).updatedRule!!
        assertEquals(AppRuleMode.BLOCKED, blockedRule.mode)

        // 4. Switching BLOCKED -> DAILY_LIMIT (45m) is loosening -> pending 24h change
        val toDailyRes = AppRulePolicyEngine.resolveRuleChange(
            packageName = pkg,
            existing = blockedRule,
            proposedMode = AppRuleMode.DAILY_LIMIT,
            proposedLimitMinutes = 45,
            effectiveNowMillis = t0 + 10_000L,
        )
        assertTrue(toDailyRes is AppRuleChangeResolution.SchedulePendingLoosening)
        val pendingToDaily = (toDailyRes as AppRuleChangeResolution.SchedulePendingLoosening).pendingChange
        assertFalse(pendingToDaily.isRemoval)
        assertEquals(AppRuleMode.DAILY_LIMIT, pendingToDaily.targetMode)
        assertEquals(45, pendingToDaily.targetLimitMinutes)
        assertEquals(
            t0 + 10_000L + AppRulePolicyEngine.LOOSENING_DELAY_MILLIS,
            pendingToDaily.effectiveAtMillis,
        )

        // Before 24h (23h 59m later): still BLOCKED, pending remains
        val before24h = AppRulePolicyEngine.applyDuePendingChanges(
            currentRules = listOf(blockedRule),
            pendingChanges = listOf(pendingToDaily),
            effectiveNowMillis = pendingToDaily.effectiveAtMillis - 60_000L,
        )
        assertEquals(AppRuleMode.BLOCKED, before24h.rules.single().mode)
        assertEquals(1, before24h.remainingPending.size)
        assertTrue(before24h.appliedChanges.isEmpty())

        // At 24h: switches to DAILY_LIMIT 45m and clears pending
        val at24h = AppRulePolicyEngine.applyDuePendingChanges(
            currentRules = listOf(blockedRule),
            pendingChanges = listOf(pendingToDaily),
            effectiveNowMillis = pendingToDaily.effectiveAtMillis,
        )
        val rule45 = at24h.rules.single()
        assertEquals(AppRuleMode.DAILY_LIMIT, rule45.mode)
        assertEquals(45, rule45.limitMinutes)
        assertTrue(at24h.remainingPending.isEmpty())
        assertEquals(1, at24h.appliedChanges.size)

        // 5. Raising limit (45m -> 90m) is loosening -> pending 24h change
        val raiseTime = pendingToDaily.effectiveAtMillis + 5_000L
        val raiseRes = AppRulePolicyEngine.resolveRuleChange(
            packageName = pkg,
            existing = rule45,
            proposedMode = AppRuleMode.DAILY_LIMIT,
            proposedLimitMinutes = 90,
            effectiveNowMillis = raiseTime,
        )
        assertTrue(raiseRes is AppRuleChangeResolution.SchedulePendingLoosening)
        val pendingRaise = (raiseRes as AppRuleChangeResolution.SchedulePendingLoosening).pendingChange
        assertEquals(90, pendingRaise.targetLimitMinutes)
        assertEquals(raiseTime + AppRulePolicyEngine.LOOSENING_DELAY_MILLIS, pendingRaise.effectiveAtMillis)

        // 6. Removing an app rule is loosening -> pending 24h change; once due, rule is deleted
        val removeTime = raiseTime + 1_000L
        val removeRes = AppRulePolicyEngine.resolveRuleChange(
            packageName = pkg,
            existing = rule45,
            proposedMode = null,
            proposedLimitMinutes = null,
            effectiveNowMillis = removeTime,
        )
        assertTrue(removeRes is AppRuleChangeResolution.SchedulePendingLoosening)
        val pendingRemove = (removeRes as AppRuleChangeResolution.SchedulePendingLoosening).pendingChange
        assertTrue(pendingRemove.isRemoval)
        assertEquals(removeTime + AppRulePolicyEngine.LOOSENING_DELAY_MILLIS, pendingRemove.effectiveAtMillis)

        val afterRemoveDue = AppRulePolicyEngine.applyDuePendingChanges(
            currentRules = listOf(rule45),
            pendingChanges = listOf(pendingRemove),
            effectiveNowMillis = pendingRemove.effectiveAtMillis,
        )
        assertTrue("Rule must be removed once 24h delay elapses", afterRemoveDue.rules.isEmpty())
        assertTrue(afterRemoveDue.remainingPending.isEmpty())
    }
}
