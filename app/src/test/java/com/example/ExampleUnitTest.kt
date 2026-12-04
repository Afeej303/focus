package com.example

import com.example.data.FocusScheduleEntity
import com.example.prayer.AdhanPrayerCalculator
import com.example.prayer.PrayerAsrMadhab
import com.example.prayer.PrayerCalcMethod
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import com.example.service.FocusGuardEvaluator
import com.example.service.FocusScheduleScheduler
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
}
