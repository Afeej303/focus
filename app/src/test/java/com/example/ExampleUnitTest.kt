package com.example

import android.content.SharedPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.example.data.AllowedAppRuleEntity
import com.example.data.AppRule
import com.example.data.AppRuleMode
import com.example.data.FocusPreferences
import com.example.data.FocusPreferencesStore
import com.example.data.FocusScheduleEntity
import com.example.prayer.AdhanPrayerCalculator
import com.example.prayer.PrayerAsrMadhab
import com.example.prayer.PrayerCalcMethod
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import com.example.service.AdminReceiver
import com.example.service.AppRulePolicyEngine
import com.example.service.BlockReason
import com.example.service.EarlyUnlockResult
import com.example.service.FocusGuardEvaluator
import com.example.service.FocusScheduleScheduler
import com.example.service.FocusSessionController
import com.example.service.FocusWindowEngine
import com.example.service.FocusWindowSource
import com.example.service.ForegroundUsageCache
import com.example.service.PersistedManualWindow
import com.example.service.PrayerConfigMutation
import com.example.service.RemoveAdminDecision
import com.example.service.SettingsProtection
import com.example.service.TimeLockActivationResult
import com.example.service.TimeLockEngine
import com.example.service.TimeLockMode
import com.example.service.TimeLockPrerequisiteFailure
import com.example.service.TimeLockState
import com.example.service.UsageEventKind
import com.example.service.UsageEventSample
import com.example.ui.state.ActiveTimerState
import com.example.ui.state.SetupPermissionPromptState
import com.example.ui.state.VesperUiState
import com.example.ui.state.evaluateSetupPermissionPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
                appBlockingEnabled = true,
            )
        )
        assertTrue(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = "com.google.android.permissioncontroller",
                ownPackageName = ownPkg,
                allowedExternalPackages = allowed,
                activeImePackages = ime,
                isFocusActive = true,
                appBlockingEnabled = true,
            )
        )
        assertTrue(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = "com.google.android.youtube",
                ownPackageName = ownPkg,
                allowedExternalPackages = allowed,
                activeImePackages = ime,
                isFocusActive = true,
                appBlockingEnabled = true,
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
                appBlockingEnabled = true,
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
                appBlockingEnabled = true,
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
                appBlockingEnabled = true,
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
                appBlockingEnabled = true,
            )
        )
    }

    @Test
    fun focusGuard_focusWindowsAlwaysEnforceEvenWhenAppBlockingSwitchIsOff() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"

        // Inactive focus + no app rules -> does nothing
        assertFalse(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = "com.android.settings",
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = true,
            )
        )
        // Active focus window ALWAYS blocks Settings & unapproved apps even when appBlockingEnabled=false
        assertTrue(
            FocusGuardEvaluator.shouldBlockPackage(
                packageName = "com.android.settings",
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = true,
                appBlockingEnabled = false,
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
                    appBlockingEnabled = true,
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
                    appBlockingEnabled = true,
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
                accessibilityEnabled = true,
                usageAccessGranted = true,
                autoTimeEnabled = false,
            ),
        )
        assertTrue(
            FocusGuardEvaluator.isGuardArmed(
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
                appBlockingEnabled = true,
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
                appBlockingEnabled = true,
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
            appBlockingEnabled = true,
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
            appBlockingEnabled = true,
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
            appBlockingEnabled = true,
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
    fun appBlockingSwitch_gatesOnlyAppRulesNotFocusWindowsOrAutoTime() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val rules = mapOf(
            "com.tiktok.app" to AppRule("com.tiktok.app", AppRuleMode.BLOCKED, 0),
            "com.instagram.android" to AppRule("com.instagram.android", AppRuleMode.DAILY_LIMIT, 15),
        )

        // When App blocking is OFF and no focus window is active, per-app rules do NOT block
        val tiktokWhenOff = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.tiktok.app",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = false,
            autoTimeEnabled = true,
            appRulesByPackage = rules,
        )
        assertFalse("Per-app BLOCKED rule must pause when App blocking is off", tiktokWhenOff.shouldBlock)

        val igWhenOff = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.instagram.android",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = false,
            autoTimeEnabled = true,
            appRulesByPackage = rules,
            usedTodayMillisProvider = { 30 * 60_000L },
        )
        assertFalse("Per-app DAILY_LIMIT rule must pause when App blocking is off", igWhenOff.shouldBlock)

        // Turning App blocking OFF must NOT disable active focus windows
        val focusWhileAppBlockingOff = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.tiktok.app",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = true,
            appBlockingEnabled = false,
            autoTimeEnabled = true,
            appRulesByPackage = rules,
        )
        assertTrue("Active focus window must still block when App blocking is off", focusWhileAppBlockingOff.shouldBlock)
        assertEquals(BlockReason.FOCUS_SESSION, focusWhileAppBlockingOff.reason)

        // Turning App blocking OFF must NOT disable fail-closed AUTO_TIME
        val autoTimeWhileAppBlockingOff = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.tiktok.app",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = false,
            autoTimeEnabled = false,
            appRulesByPackage = rules,
        )
        assertTrue("Fail-closed AUTO_TIME must still block when App blocking is off", autoTimeWhileAppBlockingOff.shouldBlock)
        assertEquals(BlockReason.AUTO_TIME_DISABLED, autoTimeWhileAppBlockingOff.reason)
    }

    @Test
    fun timeLock_passwordPbkdf2UnlockAndExponentialOneHourLockoutAfterFiveFailures() {
        val t0 = 1_760_000_000_000L
        // Use lower iteration count in unit test for fast execution while exercising real PBKDF2-HMAC-SHA256
        var state = TimeLockEngine.createPasswordLock(
            durationDays = 14,
            password = "vesper-secret",
            effectiveNowMillis = t0,
            iterations = 2_000,
        )
        assertEquals(TimeLockMode.PASSWORD, state.mode)
        assertTrue(TimeLockEngine.isActive(state, t0))
        assertEquals(64, state.passwordHashHex.length)
        assertEquals(32, state.passwordSaltHex.length)

        // Attempts 1..4 fail without lockout
        for (attempt in 1..4) {
            val res = TimeLockEngine.attemptEarlyUnlock(state, "wrong-$attempt", t0 + attempt * 1_000L)
            assertTrue(res is EarlyUnlockResult.WrongPassword)
            val wrong = res as EarlyUnlockResult.WrongPassword
            assertEquals(5 - attempt, wrong.attemptsRemainingBeforeLockout)
            assertEquals(0L, wrong.lockoutTriggeredMillis)
            state = wrong.updatedState
        }

        // Attempt 5 triggers 1-hour lockout
        val t5 = t0 + 10_000L
        val res5 = TimeLockEngine.attemptEarlyUnlock(state, "wrong-5", t5)
        assertTrue(res5 is EarlyUnlockResult.WrongPassword)
        val wrong5 = res5 as EarlyUnlockResult.WrongPassword
        assertEquals(0, wrong5.attemptsRemainingBeforeLockout)
        assertEquals(TimeLockEngine.BASE_LOCKOUT_MILLIS, wrong5.lockoutTriggeredMillis)
        state = wrong5.updatedState

        // Even the CORRECT password is rejected during active lockout
        val duringLockout = TimeLockEngine.attemptEarlyUnlock(state, "vesper-secret", t5 + 30 * 60_000L)
        assertTrue("Correct password must be rejected during lockout", duringLockout is EarlyUnlockResult.LockedOut)

        // Attempt 6 after 1h lockout expires -> doubles lockout to 2 hours
        val t6 = t5 + TimeLockEngine.BASE_LOCKOUT_MILLIS + 1_000L
        val res6 = TimeLockEngine.attemptEarlyUnlock(state, "wrong-6", t6)
        assertTrue(res6 is EarlyUnlockResult.WrongPassword)
        val wrong6 = res6 as EarlyUnlockResult.WrongPassword
        assertEquals(TimeLockEngine.BASE_LOCKOUT_MILLIS * 2L, wrong6.lockoutTriggeredMillis)
        state = wrong6.updatedState

        // After 2h lockout expires, correct password unlocks cleanly
        val tUnlock = t6 + TimeLockEngine.BASE_LOCKOUT_MILLIS * 2L + 1_000L
        val unlocked = TimeLockEngine.attemptEarlyUnlock(state, "vesper-secret", tUnlock)
        assertTrue("Correct password after lockout must unlock", unlocked is EarlyUnlockResult.Unlocked)
        val cleared = (unlocked as EarlyUnlockResult.Unlocked).clearedState
        assertEquals(TimeLockMode.OFF, cleared.mode)
        assertFalse(TimeLockEngine.isActive(cleared, tUnlock))
    }

    @Test
    fun timeLock_noEarlyUnlockBlocksEarlyExitUntilAnchorExpiry() {
        val t0 = 1_760_000_000_000L
        val locked = TimeLockEngine.createNoEarlyUnlockLock(durationDays = 7, effectiveNowMillis = t0)
        assertEquals(TimeLockMode.NO_EARLY_UNLOCK, locked.mode)
        assertTrue(TimeLockEngine.isActive(locked, t0 + 6 * TimeLockEngine.DAY_MILLIS))

        val attempt = TimeLockEngine.attemptEarlyUnlock(locked, "", t0 + TimeLockEngine.DAY_MILLIS)
        assertTrue(attempt is EarlyUnlockResult.NotAllowed)

        // Extending lock works (tightening) and clamps to 90 days max
        val extended = TimeLockEngine.extendLock(locked, additionalDays = 100, effectiveNowMillis = t0)
        assertEquals(t0 + 90 * TimeLockEngine.DAY_MILLIS, extended.lockedUntilMillis)

        // Expires once anchor-corrected clock passes lockedUntilMillis
        assertFalse(TimeLockEngine.isActive(locked, t0 + 7 * TimeLockEngine.DAY_MILLIS))
    }

    @Test
    fun timeLock_blocksLooseningButAllowsTightening() {
        val t0 = 1_760_000_000_000L
        val locked = TimeLockEngine.createNoEarlyUnlockLock(durationDays = 3, effectiveNowMillis = t0)
        val existing30m = AppRule("com.instagram.android", AppRuleMode.DAILY_LIMIT, 30)
        val tighter15m = AppRule("com.instagram.android", AppRuleMode.DAILY_LIMIT, 15)
        val tighterBlocked = AppRule("com.instagram.android", AppRuleMode.BLOCKED, 0)
        val looser60m = AppRule("com.instagram.android", AppRuleMode.DAILY_LIMIT, 60)

        // Tightening is allowed while Time Lock is active
        assertFalse(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = AppRulePolicyEngine.isLooseningChange(existing30m, tighter15m),
                effectiveNowMillis = t0 + 1_000L,
            ),
        )
        assertFalse(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = AppRulePolicyEngine.isLooseningChange(existing30m, tighterBlocked),
                effectiveNowMillis = t0 + 1_000L,
            ),
        )

        // Loosening (raising limit, switching BLOCKED->DAILY_LIMIT, or removing rule) is blocked
        assertTrue(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = AppRulePolicyEngine.isLooseningChange(existing30m, looser60m),
                effectiveNowMillis = t0 + 1_000L,
            ),
        )
        assertTrue(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = AppRulePolicyEngine.isLooseningChange(tighterBlocked, existing30m),
                effectiveNowMillis = t0 + 1_000L,
            ),
        )
        assertTrue(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = AppRulePolicyEngine.isLooseningChange(existing30m, null),
                effectiveNowMillis = t0 + 1_000L,
            ),
        )
    }

    @Test
    fun focusGuard_autoTimeOffDuringActiveWindowAppliesNormalFocusRulesAndBlocksSettings() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val allowed = setOf("com.google.android.calendar")
        val ime = setOf("com.google.android.inputmethod.latin")
        val resolvedDateSettings = setOf("com.oem.datecontrol")

        // When AUTO_TIME is off AND a focus window is active, normal focus-window rules apply:
        // Settings and restricted system packages MUST remain blocked (cannot open Settings to bypass focus).
        listOf(
            "com.android.settings",
            "com.samsung.android.settings",
            "com.oem.datecontrol",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.youtube",
        ).forEach { pkg ->
            val decision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = allowed,
                activeImePackages = ime,
                isFocusActive = true,
                appBlockingEnabled = true,
                autoTimeEnabled = false,
                resolvedSettingsPackages = resolvedDateSettings,
            )
            assertTrue("Expected $pkg blocked when AUTO_TIME is off during active focus", decision.shouldBlock)
            assertEquals(BlockReason.FOCUS_SESSION, decision.reason)
        }

        // Normal focus allowlist (permitted app + IME + SystemUI) stays allowed during the active window
        listOf("com.google.android.calendar", "com.google.android.inputmethod.latin", "com.android.systemui").forEach { pkg ->
            val decision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = allowed,
                activeImePackages = ime,
                isFocusActive = true,
                appBlockingEnabled = true,
                autoTimeEnabled = false,
                resolvedSettingsPackages = resolvedDateSettings,
            )
            assertFalse("Expected $pkg to stay allowed under focus-window rules", decision.shouldBlock)
        }

        // Once the focus window ends, fail-closed AUTO_TIME state allows exact Settings packages
        // while blocking non-system apps (including previously permitted focus apps).
        val settingsAfterWindow = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.android.settings",
            ownPackageName = ownPkg,
            allowedExternalPackages = allowed,
            activeImePackages = ime,
            isFocusActive = false,
            appBlockingEnabled = true,
            autoTimeEnabled = false,
            resolvedSettingsPackages = resolvedDateSettings,
        )
        assertFalse("Settings must be reachable in fail-closed AUTO_TIME when no window is active", settingsAfterWindow.shouldBlock)

        val calendarAfterWindow = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.google.android.calendar",
            ownPackageName = ownPkg,
            allowedExternalPackages = allowed,
            activeImePackages = ime,
            isFocusActive = false,
            appBlockingEnabled = true,
            autoTimeEnabled = false,
            resolvedSettingsPackages = resolvedDateSettings,
        )
        assertTrue(calendarAfterWindow.shouldBlock)
        assertEquals(BlockReason.AUTO_TIME_DISABLED, calendarAfterWindow.reason)
    }

    @Test
    fun focusGuard_spoofedSettingsSuffixBlockedInFailClosedAutoTimeAndOnlyExactSettingsAllowed() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val resolvedOemSettings = setOf("com.oem.timesettings")

        // Spoofed packages ending in .settings MUST NOT pass exact Settings allowlist in fail-closed AUTO_TIME
        val spoofedPackages = listOf(
            "com.evil.browser.settings",
            "com.social.feed.settings",
            "org.bypass.SETTINGS",
        )
        spoofedPackages.forEach { spoofed ->
            assertFalse(
                "Spoofed package $spoofed must not match isSettingsPackage",
                FocusGuardEvaluator.isSettingsPackage(spoofed, resolvedOemSettings),
            )
            assertFalse(
                "Spoofed package $spoofed must not be allowed in fail-closed auto-time",
                FocusGuardEvaluator.isFailClosedAutoTimeAllowedPackage(
                    packageName = spoofed,
                    ownPackageName = ownPkg,
                    resolvedSettingsPackages = resolvedOemSettings,
                ),
            )
            val failClosedDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = spoofed,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = true,
                autoTimeEnabled = false,
                resolvedSettingsPackages = resolvedOemSettings,
            )
            assertTrue("Spoofed $spoofed must be blocked when AUTO_TIME is off", failClosedDecision.shouldBlock)
            assertEquals(BlockReason.AUTO_TIME_DISABLED, failClosedDecision.reason)

            // Blocking side MUST still treat .settings suffix as restricted even if listed in allowedExternalPackages
            assertTrue(
                "Blocking side must still catch suffix $spoofed",
                FocusGuardEvaluator.isSettingsOrRestrictedSystemPackage(spoofed, resolvedOemSettings),
            )
            val focusDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = spoofed,
                ownPackageName = ownPkg,
                allowedExternalPackages = setOf(spoofed),
                activeImePackages = emptySet(),
                isFocusActive = true,
                appBlockingEnabled = true,
                autoTimeEnabled = true,
                resolvedSettingsPackages = resolvedOemSettings,
            )
            assertTrue("Blocking side must block spoofed $spoofed during focus", focusDecision.shouldBlock)
            assertEquals(BlockReason.FOCUS_SESSION, focusDecision.reason)
        }

        // Exact known Settings + resolved ACTION_DATE_SETTINGS package ARE allowed in fail-closed AUTO_TIME
        listOf("com.android.settings", "com.samsung.android.settings", "com.oem.timesettings").forEach { legit ->
            assertTrue(FocusGuardEvaluator.isSettingsPackage(legit, resolvedOemSettings))
            val decision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = legit,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = true,
                autoTimeEnabled = false,
                resolvedSettingsPackages = resolvedOemSettings,
            )
            assertFalse("Exact Settings package $legit must be allowed when AUTO_TIME is off and focus inactive", decision.shouldBlock)
        }
    }

    @Test
    fun foregroundUsageCache_extrapolatesWithElapsedRealtimeFreezesOnBackgroundAndScreenOffAndResetsAtMidnight() {
        val cache = ForegroundUsageCache(cacheTtlMillis = 7_500L)
        val pkg = "com.instagram.android"
        val day1Midnight = 1_760_000_000_000L
        val day2Midnight = day1Midnight + 24 * 60 * 60_000L

        // Cold miss: returns 0L and requests background refresh
        assertTrue(cache.needsRefresh(pkg, nowElapsedMillis = 10_000L, currentMidnightMillis = day1Midnight))
        assertEquals(0L, cache.getEstimatedUsedMillis(pkg, nowElapsedMillis = 10_000L, currentMidnightMillis = day1Midnight))

        // App becomes foreground and background IO query returns 10 minutes used at elapsed=10_000ms
        cache.onForegroundPackageChanged(pkg, nowElapsedMillis = 10_000L, currentMidnightMillis = day1Midnight)
        cache.updateFromQuery(
            packageName = pkg,
            queriedUsedMillis = 600_000L,
            queryElapsedMillis = 10_000L,
            dayMidnightMillis = day1Midnight,
        )
        assertFalse(cache.needsRefresh(pkg, nowElapsedMillis = 14_000L, currentMidnightMillis = day1Midnight))

        // 4 seconds later while still in foreground -> extrapolates to 604_000ms without re-querying
        assertEquals(
            604_000L,
            cache.getEstimatedUsedMillis(pkg, nowElapsedMillis = 14_000L, currentMidnightMillis = day1Midnight),
        )

        // At TTL (7.5s later, elapsed=17_500ms) -> extrapolates to 607_500ms and flags needsRefresh=true
        assertEquals(
            607_500L,
            cache.getEstimatedUsedMillis(pkg, nowElapsedMillis = 17_500L, currentMidnightMillis = day1Midnight),
        )
        assertTrue(cache.needsRefresh(pkg, nowElapsedMillis = 17_500L, currentMidnightMillis = day1Midnight))

        // User switches away to another app at elapsed=18_000ms -> freezes at 608_000ms
        cache.onForegroundPackageChanged("com.other.app", nowElapsedMillis = 18_000L, currentMidnightMillis = day1Midnight)
        assertEquals(
            608_000L,
            cache.getEstimatedUsedMillis(pkg, nowElapsedMillis = 28_000L, currentMidnightMillis = day1Midnight),
        )

        // User returns to pkg at elapsed=30_000ms, uses for 3s until screen off at 33_000ms -> 611_000ms
        cache.onForegroundPackageChanged(pkg, nowElapsedMillis = 30_000L, currentMidnightMillis = day1Midnight)
        assertEquals(
            611_000L,
            cache.getEstimatedUsedMillis(pkg, nowElapsedMillis = 33_000L, currentMidnightMillis = day1Midnight),
        )
        cache.onScreenOff(nowElapsedMillis = 33_000L)
        // Screen stays off for 10 minutes -> usage MUST remain frozen at 611_000ms
        assertEquals(
            611_000L,
            cache.getEstimatedUsedMillis(pkg, nowElapsedMillis = 633_000L, currentMidnightMillis = day1Midnight),
        )

        // Midnight rollover to day 2 -> resets estimate to 0L and marks stale for refresh
        assertEquals(0L, cache.getEstimatedUsedMillis(pkg, nowElapsedMillis = 634_000L, currentMidnightMillis = day2Midnight))
        assertTrue(cache.needsRefresh(pkg, nowElapsedMillis = 634_000L, currentMidnightMillis = day2Midnight))
    }

    @Test
    fun degradedMode_activeOnlyWhenAccessibilityOffAppBlockingOnAndAppRulesExist() {
        assertFalse(FocusGuardEvaluator.isDegradedAppRulesMode(accessibilityRunning = true, appRuleCount = 0))
        assertFalse(FocusGuardEvaluator.isDegradedAppRulesMode(accessibilityRunning = true, appRuleCount = 3))
        assertFalse(FocusGuardEvaluator.isDegradedAppRulesMode(accessibilityRunning = false, appRuleCount = 0))
        assertFalse(
            FocusGuardEvaluator.isDegradedAppRulesMode(
                accessibilityRunning = false,
                appRuleCount = 3,
                appBlockingEnabled = false,
            ),
        )
        assertTrue(FocusGuardEvaluator.isDegradedAppRulesMode(accessibilityRunning = false, appRuleCount = 1))
        assertTrue(FocusGuardEvaluator.isDegradedAppRulesMode(accessibilityRunning = false, appRuleCount = 5))
    }

    @Test
    fun customAllowedApps_includedInFocusAllowlistAndRestrictedPackagesFilteredOut() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val customApps = listOf(
            com.example.data.CustomAllowedAppEntity("com.anki.flashcards", "AnkiDroid", 1_760_000_000_000L),
            com.example.data.CustomAllowedAppEntity("com.android.settings", "Settings", 1_760_000_000_000L),
            com.example.data.CustomAllowedAppEntity("com.spoof.settings", "Spoof", 1_760_000_000_000L),
            com.example.data.CustomAllowedAppEntity("com.google.android.permissioncontroller", "Perm", 1_760_000_000_000L),
            com.example.data.CustomAllowedAppEntity(ownPkg, "Vesper", 1_760_000_000_000L),
            com.example.data.CustomAllowedAppEntity("android", "Android", 1_760_000_000_000L),
        )
        val merged = FocusGuardEvaluator.mergeCustomAllowedPackages(
            basePackages = setOf("com.google.android.calendar"),
            customAllowedApps = customApps,
            ownPackageName = ownPkg,
        )
        assertTrue(merged.contains("com.google.android.calendar"))
        assertTrue(merged.contains("com.anki.flashcards"))
        assertFalse("Settings must never enter custom allowlist", merged.contains("com.android.settings"))
        assertFalse("Spoofed .settings must never enter custom allowlist", merged.contains("com.spoof.settings"))
        assertFalse("PermissionController must never enter custom allowlist", merged.contains("com.google.android.permissioncontroller"))
        assertFalse("Own package should not be duplicated in external set", merged.contains(ownPkg))
        assertFalse("android system package should not be in external set", merged.contains("android"))

        // Allowed during an active focus window
        val ankiDecision = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.anki.flashcards",
            ownPackageName = ownPkg,
            allowedExternalPackages = merged,
            activeImePackages = emptySet(),
            isFocusActive = true,
            appBlockingEnabled = true,
            autoTimeEnabled = true,
        )
        assertFalse("Custom allowed app must be permitted during focus window", ankiDecision.shouldBlock)
    }

    @Test
    fun customAllowedApps_blockedPerAppRuleWinsOverFocusAllowlistWhenAppBlockingEnabled() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val customPkg = "com.distracting.reader"
        val mergedAllowlist = FocusGuardEvaluator.mergeCustomAllowedPackages(
            basePackages = emptySet(),
            customAllowedApps = listOf(
                com.example.data.CustomAllowedAppEntity(customPkg, "Reader", 1_760_000_000_000L),
            ),
            ownPackageName = ownPkg,
        )
        val blockedRules = mapOf(
            customPkg to AppRule(customPkg, AppRuleMode.BLOCKED, 0),
        )

        // When App blocking is ON, BLOCKED rule wins over focus allowlist!
        val decisionWhenOn = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = customPkg,
            ownPackageName = ownPkg,
            allowedExternalPackages = mergedAllowlist,
            activeImePackages = emptySet(),
            isFocusActive = true,
            appBlockingEnabled = true,
            autoTimeEnabled = true,
            appRulesByPackage = blockedRules,
        )
        assertTrue("BLOCKED app rule must win over focus allowlist when App blocking is on", decisionWhenOn.shouldBlock)
        assertEquals(BlockReason.APP_RULE_BLOCKED, decisionWhenOn.reason)

        // When App blocking is OFF, custom allowed app is permitted during the focus window
        val decisionWhenOff = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = customPkg,
            ownPackageName = ownPkg,
            allowedExternalPackages = mergedAllowlist,
            activeImePackages = emptySet(),
            isFocusActive = true,
            appBlockingEnabled = false,
            autoTimeEnabled = true,
            appRulesByPackage = blockedRules,
        )
        assertFalse("Custom allowed app should be permitted when App blocking is off", decisionWhenOff.shouldBlock)
    }

    @Test
    fun customAllowedApps_addingIsLooseningAndRemovingIsTighteningUnderTimeLock() {
        val t0 = 1_760_000_000_000L
        val locked = TimeLockEngine.createNoEarlyUnlockLock(durationDays = 5, effectiveNowMillis = t0)
        // Adding a custom app widens focus access (loosening) -> blocked under Time Lock
        assertTrue(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = true,
                effectiveNowMillis = t0 + 1_000L,
            ),
        )
        // Removing a custom app narrows focus access (tightening) -> always allowed under Time Lock
        assertFalse(
            TimeLockEngine.isChangeBlockedByTimeLock(
                state = locked,
                isLoosening = false,
                effectiveNowMillis = t0 + 1_000L,
            ),
        )
    }

    @Test
    fun focusWindowEngine_computesNextUpcomingWindowAcrossSchedulesAndPrayers() {
        val tz = TimeZone.getTimeZone("Asia/Riyadh")
        val morningCal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JULY, 10, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nowMillis = morningCal.timeInMillis

        val lateSchedule = FocusScheduleEntity(
            id = 1L,
            label = "Evening Review",
            hour24 = 20,
            minute = 0,
            durationMinutes = 60,
            daysMask = "0,1,2,3,4,5,6",
            isEnabled = true,
        )
        val earlySchedule = FocusScheduleEntity(
            id = 2L,
            label = "Midday Sprint",
            hour24 = 10,
            minute = 30,
            durationMinutes = 45,
            daysMask = "0,1,2,3,4,5,6",
            isEnabled = true,
        )

        // With prayers off and autoStartSchedules off -> returns null
        assertNull(
            FocusWindowEngine.computeNextUpcomingWindow(
                nowMillis = nowMillis,
                schedules = listOf(lateSchedule, earlySchedule),
                autoStartSchedules = false,
                prayerSettings = PrayerSettings(enabled = false),
                timeZone = tz,
            ),
        )

        // Picks the earliest future schedule (10:30 before 20:00)
        val earliestSchedule = FocusWindowEngine.computeNextUpcomingWindow(
            nowMillis = nowMillis,
            schedules = listOf(lateSchedule, earlySchedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            timeZone = tz,
        )
        assertNotNull(earliestSchedule)
        assertEquals("Midday Sprint", earliestSchedule!!.title)
        assertEquals(FocusWindowSource.SCHEDULE, earliestSchedule.source)
        assertEquals(45 * 60_000L, earliestSchedule.endTimeMillis - earliestSchedule.startTimeMillis)

        // When only an evening schedule (20:00) is enabled and prayers are enabled at 08:00,
        // Dhuhr/Jumuah (~12:00 in Riyadh) arrives earlier than 20:00 -> picks prayer window!
        val prayerSettings = PrayerSettings(
            enabled = true,
            latitude = 24.7136,
            longitude = 46.6753,
        )
        val withPrayers = FocusWindowEngine.computeNextUpcomingWindow(
            nowMillis = nowMillis,
            schedules = listOf(lateSchedule),
            autoStartSchedules = true,
            prayerSettings = prayerSettings,
            timeZone = tz,
        )
        assertNotNull(withPrayers)
        assertEquals(FocusWindowSource.PRAYER, withPrayers!!.source)
        assertTrue(withPrayers.startTimeMillis > nowMillis)
    }

    @Test
    fun vesperNavRoutes_exposesExactlyFourTopLevelTabs() {
        assertEquals(
            listOf("focus", "plan", "apps", "settings"),
            com.example.ui.navigation.VesperNavRoutes.TOP_LEVEL_TABS,
        )
        assertEquals("focus", com.example.ui.navigation.VesperNavRoutes.ROUTE_FOCUS)
        assertEquals("plan", com.example.ui.navigation.VesperNavRoutes.ROUTE_PLAN)
        assertEquals("apps", com.example.ui.navigation.VesperNavRoutes.ROUTE_APPS)
        assertEquals("settings", com.example.ui.navigation.VesperNavRoutes.ROUTE_SETTINGS)
    }

    @Test
    fun timeLock_refusesReActivationWhileLockedAndAllowsOnlyExtend() {
        val t0 = 1_760_000_000_000L
        val activeNoEarly = TimeLockEngine.createNoEarlyUnlockLock(durationDays = 14, effectiveNowMillis = t0)
        val tMid = t0 + TimeLockEngine.DAY_MILLIS

        // While a No-Early-Unlock lock is active, attempting to activate a Password lock or
        // shorter No-Early-Unlock lock MUST be refused (returns null)
        assertNull(
            "Must refuse activating Password lock while No-Early-Unlock lock is active",
            TimeLockEngine.tryActivatePasswordLock(
                current = activeNoEarly,
                durationDays = 1,
                password = "bypass-password",
                effectiveNowMillis = tMid,
                iterations = 2_000,
            ),
        )
        assertNull(
            "Must refuse re-activating No-Early-Unlock lock while already locked",
            TimeLockEngine.tryActivateNoEarlyUnlockLock(
                current = activeNoEarly,
                durationDays = 1,
                effectiveNowMillis = tMid,
            ),
        )

        // While a Password lock is active, re-activating with a new password or mode MUST be refused
        val activePassword = TimeLockEngine.createPasswordLock(
            durationDays = 10,
            password = "original-secret",
            effectiveNowMillis = t0,
            iterations = 2_000,
        )
        assertNull(
            "Must refuse overwriting active Password lock with a new password",
            TimeLockEngine.tryActivatePasswordLock(
                current = activePassword,
                durationDays = 1,
                password = "new-secret",
                effectiveNowMillis = tMid,
                iterations = 2_000,
            ),
        )
        assertNull(
            "Must refuse overwriting active Password lock with No-Early-Unlock",
            TimeLockEngine.tryActivateNoEarlyUnlockLock(
                current = activePassword,
                durationDays = 1,
                effectiveNowMillis = tMid,
            ),
        )

        // Extending the existing active lock IS allowed
        val extended = TimeLockEngine.extendLock(activeNoEarly, additionalDays = 3, effectiveNowMillis = tMid)
        assertEquals(activeNoEarly.lockedUntilMillis + 3 * TimeLockEngine.DAY_MILLIS, extended.lockedUntilMillis)

        // Once the lock expires, activating a new lock succeeds again
        val afterExpiry = activeNoEarly.lockedUntilMillis + 1_000L
        val freshLock = TimeLockEngine.tryActivateNoEarlyUnlockLock(
            current = activeNoEarly,
            durationDays = 7,
            effectiveNowMillis = afterExpiry,
        )
        assertNotNull("Activating a new lock after expiry must succeed", freshLock)
        assertEquals(TimeLockMode.NO_EARLY_UNLOCK, freshLock!!.mode)
    }

    @Test
    fun timeLock_blocksPrayerCityGpsMethodMadhabAndOffsetChangesWhileLocked() {
        val t0 = 1_760_000_000_000L
        val locked = TimeLockEngine.createNoEarlyUnlockLock(durationDays = 7, effectiveNowMillis = t0)
        val tMid = t0 + TimeLockEngine.DAY_MILLIS
        val afterExpiry = locked.lockedUntilMillis + 1_000L

        PrayerConfigMutation.entries.forEach { mutation ->
            val isLoosening = TimeLockEngine.isPrayerConfigMutationLoosening(mutation)
            assertTrue("Expected $mutation to be treated as loosening", isLoosening)
            assertTrue(
                "Expected $mutation to be blocked while Time Lock is active",
                TimeLockEngine.isChangeBlockedByTimeLock(locked, isLoosening, tMid),
            )
            assertFalse(
                "Expected $mutation to be allowed after Time Lock expires",
                TimeLockEngine.isChangeBlockedByTimeLock(locked, isLoosening, afterExpiry),
            )
        }
    }

    @Test
    fun timeLock_blocksScheduleStartTimeChangeAndOtherLooseningEditsWhileLocked() {
        val t0 = 1_760_000_000_000L
        val locked = TimeLockEngine.createNoEarlyUnlockLock(durationDays = 7, effectiveNowMillis = t0)
        val tMid = t0 + TimeLockEngine.DAY_MILLIS

        val enabledSchedule = FocusScheduleEntity(
            id = 1L,
            label = "Morning Deep Work",
            hour24 = 8,
            minute = 30,
            durationMinutes = 90,
            daysMask = "0,1,2,3,4",
            isEnabled = true,
        )

        // Changing hour24 on an enabled schedule -> loosening & blocked
        val hourChanged = TimeLockEngine.isScheduleEditLoosening(
            existing = enabledSchedule,
            nextHour24 = 9,
            nextMinute = 30,
            nextDurationMinutes = 90,
            nextDaysMask = "0,1,2,3,4",
            nextIsEnabled = true,
        )
        assertTrue("Changing hour24 on enabled schedule must be loosening", hourChanged)
        assertTrue(TimeLockEngine.isChangeBlockedByTimeLock(locked, hourChanged, tMid))

        // Changing minute on an enabled schedule -> loosening & blocked
        val minuteChanged = TimeLockEngine.isScheduleEditLoosening(
            existing = enabledSchedule,
            nextHour24 = 8,
            nextMinute = 45,
            nextDurationMinutes = 90,
            nextDaysMask = "0,1,2,3,4",
            nextIsEnabled = true,
        )
        assertTrue("Changing minute on enabled schedule must be loosening", minuteChanged)
        assertTrue(TimeLockEngine.isChangeBlockedByTimeLock(locked, minuteChanged, tMid))

        // Shortening duration, removing a day, or disabling -> loosening & blocked
        assertTrue(
            TimeLockEngine.isScheduleEditLoosening(
                existing = enabledSchedule,
                nextHour24 = 8,
                nextMinute = 30,
                nextDurationMinutes = 60,
                nextDaysMask = "0,1,2,3,4",
                nextIsEnabled = true,
            ),
        )
        assertTrue(
            TimeLockEngine.isScheduleEditLoosening(
                existing = enabledSchedule,
                nextHour24 = 8,
                nextMinute = 30,
                nextDurationMinutes = 90,
                nextDaysMask = "0,1,2,3",
                nextIsEnabled = true,
            ),
        )
        assertTrue(
            TimeLockEngine.isScheduleEditLoosening(
                existing = enabledSchedule,
                nextHour24 = 8,
                nextMinute = 30,
                nextDurationMinutes = 90,
                nextDaysMask = "0,1,2,3,4",
                nextIsEnabled = false,
            ),
        )

        // Keeping exact start time while lengthening duration or adding days -> tightening (allowed!)
        val tightened = TimeLockEngine.isScheduleEditLoosening(
            existing = enabledSchedule,
            nextHour24 = 8,
            nextMinute = 30,
            nextDurationMinutes = 120,
            nextDaysMask = "0,1,2,3,4,5",
            nextIsEnabled = true,
        )
        assertFalse("Lengthening duration and adding days with same start time must be allowed", tightened)
        assertFalse(TimeLockEngine.isChangeBlockedByTimeLock(locked, tightened, tMid))

        // Editing a disabled schedule (including changing its start time and enabling it) -> allowed
        val disabledSchedule = enabledSchedule.copy(isEnabled = false)
        assertFalse(
            TimeLockEngine.isScheduleEditLoosening(
                existing = disabledSchedule,
                nextHour24 = 11,
                nextMinute = 0,
                nextDurationMinutes = 30,
                nextDaysMask = "0",
                nextIsEnabled = true,
            ),
        )
    }

    @Test
    fun timeLock_cycleAppPermissionModeBlocksWideningAndAllowsNarrowingWhileLocked() {
        val t0 = 1_760_000_000_000L
        val locked = TimeLockEngine.createNoEarlyUnlockLock(durationDays = 7, effectiveNowMillis = t0)
        val tMid = t0 + TimeLockEngine.DAY_MILLIS

        // Disabled built-in app: cycling mode would flip isPermitted=true -> widening (blocked)
        val blockedRule = AllowedAppRuleEntity(
            id = 5L,
            appName = "Messages",
            permissionMode = "Blocked",
            iconKey = "messages",
            isPermitted = false,
            isHighlighted = false,
            sortOrder = 4,
        )
        assertTrue(
            "Cycling a disabled app rule widens access and must be blocked under Time Lock",
            TimeLockEngine.isChangeBlockedByTimeLock(
                locked,
                TimeLockEngine.isAppPermissionModeCycleLoosening(blockedRule),
                tMid,
            ),
        )

        // Permitted app in Starred contacts -> Unrestricted widens access -> blocked
        val starredRule = blockedRule.copy(isPermitted = true, permissionMode = "Starred contacts")
        assertEquals("Unrestricted", TimeLockEngine.nextAppPermissionMode(starredRule.permissionMode))
        assertTrue(
            "Cycling from Starred contacts to Unrestricted widens access and must be blocked",
            TimeLockEngine.isChangeBlockedByTimeLock(
                locked,
                TimeLockEngine.isAppPermissionModeCycleLoosening(starredRule),
                tMid,
            ),
        )

        // Permitted app stepping to narrower modes (Unrestricted -> Background play -> View only -> Starred contacts) -> allowed
        listOf("Unrestricted", "Background play", "View only").forEach { mode ->
            val rule = blockedRule.copy(isPermitted = true, permissionMode = mode)
            assertFalse(
                "Narrowing cycle from $mode must be allowed under Time Lock",
                TimeLockEngine.isChangeBlockedByTimeLock(
                    locked,
                    TimeLockEngine.isAppPermissionModeCycleLoosening(rule),
                    tMid,
                ),
            )
        }
    }

    @Test
    fun oneTimeSchedule_firesOnceAtScheduledTimeAndDoesNotRepeatNextWeek() {
        val tz = TimeZone.getTimeZone("America/New_York")
        val nowCal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.AUGUST, 12, 14, 0, 0) // Wednesday 14:00
            set(Calendar.MILLISECOND, 0)
        }
        val nowMillis = nowCal.timeInMillis

        // 14:27 today is in the future -> schedules for today 14:27
        val startToday = FocusWindowEngine.computeNextOneTimeStartMillis(
            hour24 = 14,
            minute = 27,
            nowMillis = nowMillis,
            timeZone = tz,
        )
        assertEquals(nowMillis + 27 * 60_000L, startToday)

        // 13:59 already passed today -> schedules for tomorrow 13:59
        val startTomorrow = FocusWindowEngine.computeNextOneTimeStartMillis(
            hour24 = 13,
            minute = 59,
            nowMillis = nowMillis,
            timeZone = tz,
        )
        assertTrue("Passed time today must roll to tomorrow", startTomorrow > nowMillis)
        val tomorrowCal = Calendar.getInstance(tz).apply { timeInMillis = startTomorrow }
        assertEquals(13, tomorrowCal.get(Calendar.DAY_OF_MONTH))
        assertEquals(13, tomorrowCal.get(Calendar.HOUR_OF_DAY))
        assertEquals(59, tomorrowCal.get(Calendar.MINUTE))

        // Build a one-time schedule with custom minute (14:27) and custom duration (37m)
        val oneTimeSchedule = FocusScheduleEntity(
            id = 42L,
            label = "One-Time Exam Prep",
            hour24 = 14,
            minute = 27,
            durationMinutes = 37,
            daysMask = "",
            isEnabled = true,
            oneTimeStartMillis = startToday,
        )
        assertTrue(oneTimeSchedule.isOneTime)
        assertTrue(oneTimeSchedule.activeDays.isEmpty())

        // Before start: upcoming window & alarm trigger both point to startToday
        val upcomingBefore = FocusWindowEngine.computeNextUpcomingWindow(
            nowMillis = nowMillis,
            schedules = listOf(oneTimeSchedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            timeZone = tz,
        )
        assertNotNull(upcomingBefore)
        assertEquals(startToday, upcomingBefore!!.startTimeMillis)
        assertEquals(startToday + 37 * 60_000L, upcomingBefore.endTimeMillis)
        assertEquals(
            startToday,
            FocusScheduleScheduler.computeNextTriggerMillis(oneTimeSchedule, nowMillis = nowMillis, timeZone = tz),
        )

        // At start and mid-window: active!
        val atStartEval = FocusWindowEngine.evaluateActiveWindow(
            nowWallMillis = startToday,
            nowElapsedMillis = 10_000L,
            manualWindow = PersistedManualWindow(),
            schedules = listOf(oneTimeSchedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            timeZone = tz,
        )
        assertTrue("One-time schedule must be active at exact start time", atStartEval.isActive)
        assertEquals("One-Time Exam Prep", atStartEval.activeWindow!!.title)
        assertEquals(startToday + 37 * 60_000L, atStartEval.activeWindow!!.endTimeMillis)

        // Immediately after end (37m later): inactive!
        val afterEndEval = FocusWindowEngine.evaluateActiveWindow(
            nowWallMillis = startToday + 37 * 60_000L,
            nowElapsedMillis = 10_000L + 37 * 60_000L,
            manualWindow = PersistedManualWindow(),
            schedules = listOf(oneTimeSchedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            timeZone = tz,
        )
        assertFalse("One-time schedule must end at exact duration", afterEndEval.isActive)

        // Next week on the exact same weekday & time: MUST NOT repeat!
        val nextWeekMid = startToday + 7L * 24L * 60L * 60_000L + 10 * 60_000L
        val nextWeekEval = FocusWindowEngine.evaluateActiveWindow(
            nowWallMillis = nextWeekMid,
            nowElapsedMillis = 10_000L,
            manualWindow = PersistedManualWindow(),
            schedules = listOf(oneTimeSchedule),
            autoStartSchedules = true,
            prayerSettings = PrayerSettings(enabled = false),
            timeZone = tz,
        )
        assertFalse("One-time schedule must NEVER repeat next week", nextWeekEval.isActive)
        assertNull(
            "One-time schedule must not produce another alarm trigger after its start",
            FocusScheduleScheduler.computeNextTriggerMillis(oneTimeSchedule, nowMillis = startToday + 1_000L, timeZone = tz),
        )
    }

    @Test
    fun scheduleScheduler_triggersEvenWithinOneSecondOfScheduledMinute() {
        val tz = TimeZone.getTimeZone("UTC")
        val targetCal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.AUGUST, 12, 15, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val targetMillis = targetCal.timeInMillis
        val schedule = FocusScheduleEntity(
            id = 7L,
            label = "Exact Boundary",
            hour24 = 15,
            minute = 0,
            durationMinutes = 30,
            daysMask = "0,1,2,3,4,5,6",
            isEnabled = true,
        )
        val next = FocusScheduleScheduler.computeNextTriggerMillis(
            schedule = schedule,
            nowMillis = targetMillis - 500L,
            timeZone = tz,
        )
        assertEquals("Alarm 500ms away must still trigger today rather than skipping a day", targetMillis, next)
    }

    @Test
    fun timeLockGuard_blocksPackageInstallerAndUninstallDialogsWhileLocked() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val installerPackages = listOf(
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.samsung.android.packageinstaller",
        )
        val windowClasses = listOf(
            "com.android.packageinstaller.UninstallerActivity",
            "android.app.AlertDialog",
            null,
        )

        installerPackages.forEach { pkg ->
            windowClasses.forEach { cls ->
                val decision = FocusGuardEvaluator.evaluatePackageBlock(
                    packageName = pkg,
                    ownPackageName = ownPkg,
                    allowedExternalPackages = emptySet(),
                    activeImePackages = emptySet(),
                    isFocusActive = false,
                    appBlockingEnabled = false,
                    autoTimeEnabled = true,
                    className = cls,
                    isTimeLockActive = true,
                )
                assertTrue(
                    "Expected $pkg ($cls) to be blocked while Time Lock is active",
                    decision.shouldBlock,
                )
                assertEquals(BlockReason.TIME_LOCK_PROTECTED, decision.reason)
            }
        }
    }

    @Test
    fun timeLockGuard_settingsProtectionModesFullTargetedAndNone() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val resolvedOemSettings = setOf("com.oem.settingshub")
        val generalSettingsCases = listOf(
            "com.android.settings" to "com.android.settings.Settings",
            "com.android.settings" to "com.android.settings.wifi.WifiSettings",
            "com.android.settings" to null,
            "com.samsung.android.settings" to "com.samsung.android.settings.homepage.SettingsHomepageActivity",
            "com.oem.settingshub" to "com.oem.settingshub.MainActivity",
            "com.vendor.custom.settings" to "com.vendor.custom.settings.MainActivity",
        )

        // 1. NONE allows general Settings packages outside focus windows
        generalSettingsCases.forEach { (pkg, cls) ->
            val noneDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = true,
                autoTimeEnabled = true,
                resolvedSettingsPackages = resolvedOemSettings,
                className = cls,
                isTimeLockActive = true,
                settingsProtection = SettingsProtection.NONE,
                webGuardRunning = false,
            )
            assertFalse(
                "Expected Settings package $pkg ($cls) to be allowed when settingsProtection=NONE",
                noneDecision.shouldBlock,
            )
        }

        // 2. TARGETED with WebGuardService running does NOT block Settings at package level
        generalSettingsCases.forEach { (pkg, cls) ->
            val targetedRunningDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = true,
                autoTimeEnabled = true,
                resolvedSettingsPackages = resolvedOemSettings,
                className = cls,
                isTimeLockActive = true,
                settingsProtection = SettingsProtection.TARGETED,
                webGuardRunning = true,
            )
            assertFalse(
                "Expected Settings package $pkg ($cls) to pass package level in TARGETED when WebGuardService is running",
                targetedRunningDecision.shouldBlock,
            )
        }

        // 3. TARGETED with WebGuardService NOT running fails closed and blocks whole Settings package
        generalSettingsCases.forEach { (pkg, cls) ->
            val targetedStoppedDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = true,
                autoTimeEnabled = true,
                resolvedSettingsPackages = resolvedOemSettings,
                className = cls,
                isTimeLockActive = true,
                settingsProtection = SettingsProtection.TARGETED,
                webGuardRunning = false,
            )
            assertTrue(
                "Expected TARGETED without WebGuardService to fail closed and block $pkg ($cls)",
                targetedStoppedDecision.shouldBlock,
            )
            assertEquals(BlockReason.TIME_LOCK_PROTECTED, targetedStoppedDecision.reason)
        }

        // 4. Class-name token layer always blocks sensitive pages in NONE and TARGETED (even with WebGuard running)
        listOf(
            "com.android.settings" to "com.android.settings.applications.specialaccess.deviceadmin.DeviceAdminAdd",
            "com.android.settings" to "com.android.settings.accessibility.AccessibilitySettings",
            "com.android.settings" to "com.android.settings.applications.InstalledAppDetailsTop",
            "com.oem.custommanager" to "com.oem.custommanager.DeviceAdminSettingsActivity",
        ).forEach { (pkg, cls) ->
            listOf(SettingsProtection.NONE, SettingsProtection.TARGETED, SettingsProtection.FULL).forEach { mode ->
                val tamperDecision = FocusGuardEvaluator.evaluatePackageBlock(
                    packageName = pkg,
                    ownPackageName = ownPkg,
                    allowedExternalPackages = emptySet(),
                    activeImePackages = emptySet(),
                    isFocusActive = false,
                    appBlockingEnabled = true,
                    autoTimeEnabled = true,
                    resolvedSettingsPackages = resolvedOemSettings,
                    className = cls,
                    isTimeLockActive = true,
                    settingsProtection = mode,
                    webGuardRunning = true,
                )
                assertTrue(
                    "Expected tamper-sensitive screen $pkg ($cls) to stay blocked while locked (mode=$mode)",
                    tamperDecision.shouldBlock,
                )
                assertEquals(BlockReason.TIME_LOCK_PROTECTED, tamperDecision.reason)
            }
        }

        // 5. FULL blocks the entire Settings package outside focus windows regardless of WebGuardService
        generalSettingsCases.forEach { (pkg, cls) ->
            val decision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = true,
                autoTimeEnabled = true,
                resolvedSettingsPackages = resolvedOemSettings,
                className = cls,
                isTimeLockActive = true,
                settingsProtection = SettingsProtection.FULL,
                webGuardRunning = true,
            )
            assertTrue(
                "Expected Settings package $pkg ($cls) to be denied when settingsProtection=FULL",
                decision.shouldBlock,
            )
            assertEquals(BlockReason.TIME_LOCK_PROTECTED, decision.reason)
        }

        // 6. Quick Settings (SystemUI) remains allowed even when settingsProtection is FULL
        val quickSettingsDecision = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.android.systemui",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = true,
            autoTimeEnabled = true,
            className = "com.android.systemui.qs.QSPanel",
            isTimeLockActive = true,
            settingsProtection = SettingsProtection.FULL,
            webGuardRunning = false,
        )
        assertFalse("Quick Settings (SystemUI) must still work while locked", quickSettingsDecision.shouldBlock)
    }

    @Test
    fun timeLockGuard_deniesInstallersAndOemPackagesInAllSettingsProtectionModes() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val protectedPackages = listOf(
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.samsung.android.packageinstaller",
            "com.samsung.android.lool",
            "com.iqoo.secure",
            "com.vivo.permissionmanager",
            "com.huawei.systemmanager",
            "com.miui.securitycenter",
            "com.coloros.safecenter",
            "com.oplus.safecenter",
        )

        protectedPackages.forEach { pkg ->
            assertTrue(
                "Expected $pkg to be recognized as restricted system package",
                FocusGuardEvaluator.isSettingsOrRestrictedSystemPackage(pkg),
            )
            SettingsProtection.entries.forEach { protection ->
                listOf(true, false).forEach { webGuardRunning ->
                    val lockedDecision = FocusGuardEvaluator.evaluatePackageBlock(
                        packageName = pkg,
                        ownPackageName = ownPkg,
                        allowedExternalPackages = emptySet(),
                        activeImePackages = emptySet(),
                        isFocusActive = false,
                        appBlockingEnabled = false,
                        autoTimeEnabled = true,
                        className = "$pkg.MainActivity",
                        isTimeLockActive = true,
                        settingsProtection = protection,
                        webGuardRunning = webGuardRunning,
                    )
                    assertTrue(
                        "Expected $pkg to be denied while Time Lock is active (mode=$protection, webGuard=$webGuardRunning)",
                        lockedDecision.shouldBlock,
                    )
                    assertEquals(BlockReason.TIME_LOCK_PROTECTED, lockedDecision.reason)
                }
            }

            val unlockedDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = true,
                autoTimeEnabled = true,
                className = "$pkg.MainActivity",
                isTimeLockActive = false,
                settingsProtection = SettingsProtection.FULL,
                webGuardRunning = false,
            )
            assertFalse(
                "Expected $pkg to be allowed when no Time Lock is active",
                unlockedDecision.shouldBlock,
            )
        }
    }

    @Test
    fun settingsProtection_unchangedByExtendLockClearedOnUnlockAndExpiryAndRoundTripsPersistence() {
        val t0 = 1_760_000_000_000L

        // 1. extendLock must not alter settingsProtection for TARGETED, FULL, or NONE
        val targetedLock = TimeLockEngine.createPasswordLock(
            durationDays = 7,
            password = "secret",
            effectiveNowMillis = t0,
            iterations = 1_000,
            settingsProtection = SettingsProtection.TARGETED,
        )
        assertEquals(SettingsProtection.TARGETED, targetedLock.settingsProtection)
        val extendedTargeted = TimeLockEngine.extendLock(targetedLock, additionalDays = 5, effectiveNowMillis = t0 + 1_000L)
        assertEquals(SettingsProtection.TARGETED, extendedTargeted.settingsProtection)

        val fullLock = TimeLockEngine.createNoEarlyUnlockLock(
            durationDays = 7,
            effectiveNowMillis = t0,
            settingsProtection = SettingsProtection.FULL,
        )
        assertEquals(SettingsProtection.FULL, fullLock.settingsProtection)
        val extendedFull = TimeLockEngine.extendLock(fullLock, additionalDays = 5, effectiveNowMillis = t0 + 1_000L)
        assertEquals(SettingsProtection.FULL, extendedFull.settingsProtection)

        val noneLock = TimeLockEngine.createNoEarlyUnlockLock(
            durationDays = 7,
            effectiveNowMillis = t0,
            settingsProtection = SettingsProtection.NONE,
        )
        assertEquals(SettingsProtection.NONE, noneLock.settingsProtection)
        val extendedNone = TimeLockEngine.extendLock(noneLock, additionalDays = 5, effectiveNowMillis = t0 + 1_000L)
        assertEquals(SettingsProtection.NONE, extendedNone.settingsProtection)

        // 2. Early unlock resets settingsProtection back to NONE
        val unlockResult = TimeLockEngine.attemptEarlyUnlock(
            state = targetedLock,
            candidatePassword = "secret",
            effectiveNowMillis = t0 + TimeLockEngine.DAY_MILLIS,
        )
        assertTrue(unlockResult is EarlyUnlockResult.Unlocked)
        val unlockedState = (unlockResult as EarlyUnlockResult.Unlocked).clearedState
        assertEquals(TimeLockMode.OFF, unlockedState.mode)
        assertEquals(SettingsProtection.NONE, unlockedState.settingsProtection)

        // 3. Natural lock expiration clears settingsProtection back to NONE via clearIfExpired
        val stillActive = TimeLockEngine.clearIfExpired(fullLock, fullLock.lockedUntilMillis - 1L)
        assertEquals(SettingsProtection.FULL, stillActive.settingsProtection)
        val expiredCleared = TimeLockEngine.clearIfExpired(fullLock, fullLock.lockedUntilMillis)
        assertEquals(TimeLockMode.OFF, expiredCleared.mode)
        assertEquals(0L, expiredCleared.lockedUntilMillis)
        assertEquals(SettingsProtection.NONE, expiredCleared.settingsProtection)

        // 4. DataStore Preferences round-trip (TARGETED, FULL, NONE, plus cleared unlocked state)
        listOf(targetedLock, fullLock, noneLock, unlockedState).forEach { expected ->
            val prefs = mutablePreferencesOf()
            FocusPreferencesStore.writeTimeLockState(prefs, expected)
            val restored = FocusPreferencesStore.readTimeLockState(prefs)
            assertEquals(expected, restored)
        }

        // 5. SharedPreferences mirror round-trip (TARGETED, FULL, NONE, plus cleared unlocked state)
        listOf(targetedLock, fullLock, noneLock, unlockedState).forEach { expected ->
            val fakePrefs = InMemorySharedPreferences()
            val editor = fakePrefs.edit()
            FocusSessionController.writeTimeLockMirror(editor, expected)
            editor.apply()
            val restored = FocusSessionController.readTimeLockMirror(fakePrefs)
            assertEquals(expected.mode, restored.mode)
            assertEquals(expected.lockedUntilMillis, restored.lockedUntilMillis)
            assertEquals(expected.settingsProtection, restored.settingsProtection)
        }
    }

    @Test
    fun timeLockGuard_allowsSettingsInstallersAndOemPackagesWhenNoTimeLockIsActive() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"

        val cases = listOf(
            "com.google.android.packageinstaller" to "com.android.packageinstaller.UninstallerActivity",
            "com.android.packageinstaller" to null,
            "com.samsung.android.packageinstaller" to "android.app.AlertDialog",
            "com.android.settings" to "com.android.settings.applications.specialaccess.deviceadmin.DeviceAdminAdd",
            "com.android.settings" to "com.android.settings.accessibility.AccessibilitySettings",
            "com.android.settings" to "com.android.settings.applications.InstalledAppDetailsTop",
            "com.samsung.android.settings" to "com.samsung.android.settings.WifiSettings",
            "com.samsung.android.lool" to "com.samsung.android.lool.MainActivity",
            "com.iqoo.secure" to "com.iqoo.secure.MainActivity",
            "com.vivo.permissionmanager" to "com.vivo.permissionmanager.MainActivity",
            "com.huawei.systemmanager" to "com.huawei.systemmanager.MainActivity",
        )

        cases.forEach { (pkg, cls) ->
            val decision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = true,
                autoTimeEnabled = true,
                className = cls,
                isTimeLockActive = false,
            )
            assertFalse(
                "Expected $pkg ($cls) NOT to be blocked when no Time Lock is active",
                decision.shouldBlock,
            )
        }
    }

    @Test
    fun removeActiveAdmin_refusedWhileLockedAndAllowedWithPasswordOrWhenUnlocked() {
        val t0 = 1_760_000_000_000L
        val tMid = t0 + TimeLockEngine.DAY_MILLIS

        // 1. No-Early-Unlock lock active -> refuses and NEVER invokes removeActiveAdmin
        val noEarlyLock = TimeLockEngine.createNoEarlyUnlockLock(durationDays = 7, effectiveNowMillis = t0)
        var removedCount = 0
        val noEarlyDecision = AdminReceiver.removeActiveAdminIfAllowed(
            timeLockState = noEarlyLock,
            effectiveNowMillis = tMid,
            candidatePassword = null,
            performRemoveAdmin = { removedCount++ },
        )
        assertTrue("Expected RefusedLocked in No-Early-Unlock mode", noEarlyDecision is RemoveAdminDecision.RefusedLocked)
        val refusedNoEarly = noEarlyDecision as RemoveAdminDecision.RefusedLocked
        assertFalse(refusedNoEarly.requiresPassword)
        assertEquals(6 * TimeLockEngine.DAY_MILLIS, refusedNoEarly.remainingLockMillis)
        assertEquals(0, removedCount)

        // 2. Password lock active without password -> refuses with requiresPassword=true
        var passwordLock = TimeLockEngine.createPasswordLock(
            durationDays = 7,
            password = "admin-unlock-pass",
            effectiveNowMillis = t0,
            iterations = 2_000,
        )
        val noPassDecision = AdminReceiver.removeActiveAdminIfAllowed(
            timeLockState = passwordLock,
            effectiveNowMillis = tMid,
            candidatePassword = null,
            performRemoveAdmin = { removedCount++ },
        )
        assertTrue(noPassDecision is RemoveAdminDecision.RefusedLocked)
        assertTrue((noPassDecision as RemoveAdminDecision.RefusedLocked).requiresPassword)
        assertEquals(0, removedCount)

        // 3. Password lock active with wrong password -> refuses and does NOT remove admin
        val wrongDecision = AdminReceiver.removeActiveAdminIfAllowed(
            timeLockState = passwordLock,
            effectiveNowMillis = tMid,
            candidatePassword = "wrong-password",
            performRemoveAdmin = { removedCount++ },
        )
        assertTrue(wrongDecision is RemoveAdminDecision.WrongPassword)
        passwordLock = (wrongDecision as RemoveAdminDecision.WrongPassword).updatedState
        assertEquals(1, passwordLock.failedAttempts)
        assertEquals(0, removedCount)

        // 4. Password lock active with correct password -> allows and invokes removeActiveAdmin
        val correctDecision = AdminReceiver.removeActiveAdminIfAllowed(
            timeLockState = passwordLock,
            effectiveNowMillis = tMid + 1_000L,
            candidatePassword = "admin-unlock-pass",
            performRemoveAdmin = { removedCount++ },
        )
        assertTrue("Expected Allowed with valid password", correctDecision is RemoveAdminDecision.Allowed)
        assertEquals(1, removedCount)
        // Time Lock stays active while failed attempts are reset
        val updatedLock = (correctDecision as RemoveAdminDecision.Allowed).updatedLockState
        assertNotNull(updatedLock)
        assertTrue(TimeLockEngine.isActive(updatedLock!!, tMid + 1_000L))
        assertEquals(0, updatedLock.failedAttempts)

        // 5. After Time Lock expires (or when no lock is active) -> allowed with no password
        val afterExpiry = noEarlyLock.lockedUntilMillis + 1_000L
        val unlockedDecision = AdminReceiver.removeActiveAdminIfAllowed(
            timeLockState = noEarlyLock,
            effectiveNowMillis = afterExpiry,
            candidatePassword = null,
            performRemoveAdmin = { removedCount++ },
        )
        assertTrue("Expected Allowed once Time Lock has expired", unlockedDecision is RemoveAdminDecision.Allowed)
        assertEquals(2, removedCount)
    }

    @Test
    fun focusScheduleScheduler_startAlarmUsesAlarmClockAndFallsBackOnlyOnSecurityException() {
        // 1. Normal path: uses setAlarmClock and never invokes setAndAllowWhileIdle fallback
        var alarmClockCalls = 0
        var fallbackCalls = 0
        val normalStrategy = FocusScheduleScheduler.dispatchStartAlarm(
            scheduleAlarmClock = { alarmClockCalls++ },
            scheduleInexactFallback = { fallbackCalls++ },
        )
        assertEquals(FocusScheduleScheduler.StartAlarmStrategy.ALARM_CLOCK, normalStrategy)
        assertEquals(1, alarmClockCalls)
        assertEquals(0, fallbackCalls)

        // 2. SecurityException from setAlarmClock -> falls back to setAndAllowWhileIdle
        alarmClockCalls = 0
        fallbackCalls = 0
        val fallbackStrategy = FocusScheduleScheduler.dispatchStartAlarm(
            scheduleAlarmClock = {
                alarmClockCalls++
                throw SecurityException("Exact alarm denied")
            },
            scheduleInexactFallback = { fallbackCalls++ },
        )
        assertEquals(FocusScheduleScheduler.StartAlarmStrategy.INEXACT_FALLBACK, fallbackStrategy)
        assertEquals(1, alarmClockCalls)
        assertEquals(1, fallbackCalls)

        // 3. Non-SecurityException must NOT silently trigger inexact fallback
        fallbackCalls = 0
        var caughtIllegalState = false
        try {
            FocusScheduleScheduler.dispatchStartAlarm(
                scheduleAlarmClock = { throw IllegalStateException("Unexpected") },
                scheduleInexactFallback = { fallbackCalls++ },
            )
        } catch (_: IllegalStateException) {
            caughtIllegalState = true
        }
        assertTrue("Expected non-SecurityException to propagate", caughtIllegalState)
        assertEquals(0, fallbackCalls)
    }

    @Test
    fun setupPermissionPrompt_treatsExactAlarmAsRecommendedNotRequiredCore() {
        // 1. Missing required core permissions -> MissingPermissions counts only the 4 required core permissions
        val missingSome = evaluateSetupPermissionPrompt(
            hasOverlayPermission = false,
            hasAccessibilityGuard = true,
            hasUsageAccessPermission = false,
            hasExactAlarmPermission = false,
            hasAutoTimeEnabled = true,
            isDeviceAdminActive = false,
        )
        assertTrue(missingSome is SetupPermissionPromptState.MissingPermissions)
        val missing = missingSome as SetupPermissionPromptState.MissingPermissions
        assertEquals(2, missing.missingCount)
        assertTrue(missing.missingOverlay)
        assertFalse(missing.missingAccessibility)
        assertTrue(missing.missingUsageAccess)
        assertFalse(missing.missingAutoTime)
        assertTrue(missing.exactAlarmRecommended)

        // 2. All 4 required core permissions enabled (even with exact alarm OFF) -> EnableUninstallProtection
        val needUninstallProtection = evaluateSetupPermissionPrompt(
            hasOverlayPermission = true,
            hasAccessibilityGuard = true,
            hasUsageAccessPermission = true,
            hasExactAlarmPermission = false,
            hasAutoTimeEnabled = true,
            isDeviceAdminActive = false,
        )
        assertEquals(
            SetupPermissionPromptState.EnableUninstallProtection(exactAlarmRecommended = true),
            needUninstallProtection,
        )

        // 3. All 4 required core permissions + Uninstall protection enabled, exact alarm OFF -> RecommendedExactAlarm
        val recommendExactAlarm = evaluateSetupPermissionPrompt(
            hasOverlayPermission = true,
            hasAccessibilityGuard = true,
            hasUsageAccessPermission = true,
            hasExactAlarmPermission = false,
            hasAutoTimeEnabled = true,
            isDeviceAdminActive = true,
        )
        assertEquals(SetupPermissionPromptState.RecommendedExactAlarm, recommendExactAlarm)

        // 4. All 4 required core permissions, Uninstall protection, AND exact alarm enabled -> AllEnabled
        val allEnabled = evaluateSetupPermissionPrompt(
            hasOverlayPermission = true,
            hasAccessibilityGuard = true,
            hasUsageAccessPermission = true,
            hasExactAlarmPermission = true,
            hasAutoTimeEnabled = true,
            isDeviceAdminActive = true,
        )
        assertEquals(SetupPermissionPromptState.AllEnabled, allEnabled)

        // 5. VesperUiState keeps uninstallProtectionNotice isolated from global timeLockNotice
        val state = VesperUiState(
            timeLockNotice = null,
            uninstallProtectionNotice = "Uninstall protection cannot be disabled while Time Lock is active (1d remaining).",
        )
        assertNull(state.timeLockNotice)
        assertNotNull(state.uninstallProtectionNotice)
    }

    @Test
    fun defaults_revertedTo45Minutes() {
        val prefs = FocusPreferences()
        assertEquals(45, prefs.customDurationMinutes)
        assertEquals(45 * 60, prefs.activeSessionMaxSeconds)
        assertEquals(45 * 60, prefs.activeSessionRemainingSeconds)
        assertEquals("", prefs.activeSessionUntilLabel)

        val timer = ActiveTimerState()
        assertEquals(45 * 60, timer.remainingSeconds)
        assertEquals(45 * 60, timer.maxSeconds)
        assertEquals("45:00", timer.formattedTime)
        assertEquals("", timer.untilLabel)
    }

    @Test
    fun timeLockGuard_blocksSettingsBeforeAutoTimeBranchForFullAndFailClosedTargeted() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val settingsCases = listOf(
            "com.android.settings" to "com.android.settings.Settings\$DateTimeSettingsActivity",
            "com.android.settings" to "com.android.settings.SubSettings",
            "com.samsung.android.settings" to null,
        )

        // 1. FULL blocks Settings even with AUTO_TIME off (before the auto-time fail-closed branch)
        settingsCases.forEach { (pkg, cls) ->
            val decision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = true,
                autoTimeEnabled = false,
                className = cls,
                isTimeLockActive = true,
                settingsProtection = SettingsProtection.FULL,
                webGuardRunning = true,
            )
            assertTrue(
                "Expected FULL to deny $pkg ($cls) even with AUTO_TIME off",
                decision.shouldBlock,
            )
            assertEquals(BlockReason.TIME_LOCK_PROTECTED, decision.reason)
        }

        // 2. TARGETED with WebGuardService NOT running fails closed before auto-time branch too
        settingsCases.forEach { (pkg, cls) ->
            val decision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = true,
                autoTimeEnabled = false,
                className = cls,
                isTimeLockActive = true,
                settingsProtection = SettingsProtection.TARGETED,
                webGuardRunning = false,
            )
            assertTrue(
                "Expected TARGETED without WebGuardService to deny $pkg ($cls) even with AUTO_TIME off",
                decision.shouldBlock,
            )
            assertEquals(BlockReason.TIME_LOCK_PROTECTED, decision.reason)
        }

        // 3. TARGETED with WebGuardService running OR NONE keeps Date & Time Settings reachable when AUTO_TIME is off
        listOf(
            SettingsProtection.TARGETED to true,
            SettingsProtection.NONE to false,
        ).forEach { (mode, webGuardRunning) ->
            val allowedSettings = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = "com.android.settings",
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = true,
                autoTimeEnabled = false,
                className = "com.android.settings.Settings\$DateTimeSettingsActivity",
                isTimeLockActive = true,
                settingsProtection = mode,
                webGuardRunning = webGuardRunning,
            )
            assertFalse(
                "Date & Time Settings should remain reachable while locked (mode=$mode, webGuard=$webGuardRunning)",
                allowedSettings.shouldBlock,
            )
        }

        // 4. When no Time Lock is active, Date & Time Settings stays reachable when AUTO_TIME is off
        val unlockedSettings = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.android.settings",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = true,
            autoTimeEnabled = false,
            className = "com.android.settings.Settings\$DateTimeSettingsActivity",
            isTimeLockActive = false,
        )
        assertFalse(
            "Date & Time Settings should remain reachable when AUTO_TIME is off and no Time Lock is active",
            unlockedSettings.shouldBlock,
        )
    }

    @Test
    fun timeLockCreation_refusedWhenAutoTimeIsOff() {
        val t0 = 1_760_000_000_000L
        val unlocked = TimeLockState()

        val noEarlyResult = TimeLockEngine.evaluateNoEarlyUnlockActivation(
            current = unlocked,
            durationDays = 7,
            effectiveNowMillis = t0,
            autoTimeEnabled = false,
            accessibilityRunning = true,
        )
        assertEquals(
            TimeLockActivationResult.PrerequisitesNotMet(TimeLockPrerequisiteFailure.AUTO_TIME_OFF),
            noEarlyResult,
        )
        assertNull(
            TimeLockEngine.tryActivateNoEarlyUnlockLock(
                current = unlocked,
                durationDays = 7,
                effectiveNowMillis = t0,
                autoTimeEnabled = false,
                accessibilityRunning = true,
            ),
        )

        val passwordResult = TimeLockEngine.evaluatePasswordActivation(
            current = unlocked,
            durationDays = 7,
            password = "vesper-pass",
            effectiveNowMillis = t0,
            autoTimeEnabled = false,
            accessibilityRunning = true,
            iterations = 2_000,
        )
        assertEquals(
            TimeLockActivationResult.PrerequisitesNotMet(TimeLockPrerequisiteFailure.AUTO_TIME_OFF),
            passwordResult,
        )
        assertNull(
            TimeLockEngine.tryActivatePasswordLock(
                current = unlocked,
                durationDays = 7,
                password = "vesper-pass",
                effectiveNowMillis = t0,
                iterations = 2_000,
                autoTimeEnabled = false,
                accessibilityRunning = true,
            ),
        )
    }

    @Test
    fun timeLockCreation_refusedWhenAccessibilityServiceNotRunning() {
        val t0 = 1_760_000_000_000L
        val unlocked = TimeLockState()

        // Accessibility service not running -> refused for both modes
        val noEarlyResult = TimeLockEngine.evaluateNoEarlyUnlockActivation(
            current = unlocked,
            durationDays = 7,
            effectiveNowMillis = t0,
            autoTimeEnabled = true,
            accessibilityRunning = false,
        )
        assertEquals(
            TimeLockActivationResult.PrerequisitesNotMet(TimeLockPrerequisiteFailure.ACCESSIBILITY_NOT_RUNNING),
            noEarlyResult,
        )
        assertNull(
            TimeLockEngine.tryActivateNoEarlyUnlockLock(
                current = unlocked,
                durationDays = 7,
                effectiveNowMillis = t0,
                autoTimeEnabled = true,
                accessibilityRunning = false,
            ),
        )

        val passwordResult = TimeLockEngine.evaluatePasswordActivation(
            current = unlocked,
            durationDays = 7,
            password = "vesper-pass",
            effectiveNowMillis = t0,
            autoTimeEnabled = true,
            accessibilityRunning = false,
            iterations = 2_000,
        )
        assertEquals(
            TimeLockActivationResult.PrerequisitesNotMet(TimeLockPrerequisiteFailure.ACCESSIBILITY_NOT_RUNNING),
            passwordResult,
        )
        assertNull(
            TimeLockEngine.tryActivatePasswordLock(
                current = unlocked,
                durationDays = 7,
                password = "vesper-pass",
                effectiveNowMillis = t0,
                iterations = 2_000,
                autoTimeEnabled = true,
                accessibilityRunning = false,
            ),
        )

        // Both missing -> BOTH_MISSING
        val bothMissing = TimeLockEngine.evaluateNoEarlyUnlockActivation(
            current = unlocked,
            durationDays = 7,
            effectiveNowMillis = t0,
            autoTimeEnabled = false,
            accessibilityRunning = false,
        )
        assertEquals(
            TimeLockActivationResult.PrerequisitesNotMet(TimeLockPrerequisiteFailure.BOTH_MISSING),
            bothMissing,
        )

        // Both present -> activation succeeds
        val okResult = TimeLockEngine.evaluateNoEarlyUnlockActivation(
            current = unlocked,
            durationDays = 7,
            effectiveNowMillis = t0,
            autoTimeEnabled = true,
            accessibilityRunning = true,
            settingsProtection = SettingsProtection.TARGETED,
            webGuardRunning = true,
        )
        assertTrue(okResult is TimeLockActivationResult.Activated)
        assertTrue(TimeLockEngine.isActive((okResult as TimeLockActivationResult.Activated).state, t0))

        // TARGETED requires WebGuardService running -> WEB_GUARD_NOT_RUNNING when off
        val targetedNoWebGuard = TimeLockEngine.evaluateNoEarlyUnlockActivation(
            current = unlocked,
            durationDays = 7,
            effectiveNowMillis = t0,
            autoTimeEnabled = true,
            accessibilityRunning = true,
            settingsProtection = SettingsProtection.TARGETED,
            webGuardRunning = false,
        )
        assertEquals(
            TimeLockActivationResult.PrerequisitesNotMet(TimeLockPrerequisiteFailure.WEB_GUARD_NOT_RUNNING),
            targetedNoWebGuard,
        )

        // FULL and NONE do NOT require WebGuardService
        val fullNoWebGuard = TimeLockEngine.evaluateNoEarlyUnlockActivation(
            current = unlocked,
            durationDays = 7,
            effectiveNowMillis = t0,
            autoTimeEnabled = true,
            accessibilityRunning = true,
            settingsProtection = SettingsProtection.FULL,
            webGuardRunning = false,
        )
        assertTrue(fullNoWebGuard is TimeLockActivationResult.Activated)
        assertEquals(SettingsProtection.FULL, (fullNoWebGuard as TimeLockActivationResult.Activated).state.settingsProtection)

        val noneNoWebGuard = TimeLockEngine.evaluateNoEarlyUnlockActivation(
            current = unlocked,
            durationDays = 7,
            effectiveNowMillis = t0,
            autoTimeEnabled = true,
            accessibilityRunning = true,
            settingsProtection = SettingsProtection.NONE,
            webGuardRunning = false,
        )
        assertTrue(noneNoWebGuard is TimeLockActivationResult.Activated)
        assertEquals(SettingsProtection.NONE, (noneNoWebGuard as TimeLockActivationResult.Activated).state.settingsProtection)
    }

    @Test
    fun degradedMode_activeWhenTimeLockActiveWithNoAppRules() {
        // Time Lock active + Accessibility off + 0 app rules -> degraded regardless of App blocking switch
        assertTrue(
            FocusGuardEvaluator.isDegradedAppRulesMode(
                accessibilityRunning = false,
                appRuleCount = 0,
                appBlockingEnabled = true,
                isTimeLockActive = true,
            ),
        )
        assertTrue(
            FocusGuardEvaluator.isDegradedAppRulesMode(
                accessibilityRunning = false,
                appRuleCount = 0,
                appBlockingEnabled = false,
                isTimeLockActive = true,
            ),
        )
        // Accessibility running -> never degraded even with Time Lock active
        assertFalse(
            FocusGuardEvaluator.isDegradedAppRulesMode(
                accessibilityRunning = true,
                appRuleCount = 0,
                appBlockingEnabled = false,
                isTimeLockActive = true,
            ),
        )

        // Fallback evaluation with isTimeLockActive = true and no app rules always denies
        // package installers and OEM restricted packages even when App blocking is off
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"
        val restrictedPackages = listOf(
            "com.google.android.packageinstaller",
            "com.samsung.android.lool",
            "com.iqoo.secure",
            "com.vivo.permissionmanager",
            "com.huawei.systemmanager",
        )
        restrictedPackages.forEach { pkg ->
            val decision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                appBlockingEnabled = false,
                autoTimeEnabled = true,
                appRulesByPackage = emptyMap(),
                isTimeLockActive = true,
            )
            assertTrue("Expected degraded Time Lock fallback to deny $pkg", decision.shouldBlock)
            assertEquals(BlockReason.TIME_LOCK_PROTECTED, decision.reason)
        }

        // Degraded Time Lock fallback respects settingsProtection and webGuardRunning for Settings
        val noneSettingsDecision = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.android.settings",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = false,
            autoTimeEnabled = true,
            appRulesByPackage = emptyMap(),
            isTimeLockActive = true,
            settingsProtection = SettingsProtection.NONE,
            webGuardRunning = false,
        )
        assertFalse(noneSettingsDecision.shouldBlock)

        val targetedRunningDecision = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.android.settings",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = false,
            autoTimeEnabled = true,
            appRulesByPackage = emptyMap(),
            isTimeLockActive = true,
            settingsProtection = SettingsProtection.TARGETED,
            webGuardRunning = true,
        )
        assertFalse(targetedRunningDecision.shouldBlock)

        val targetedStoppedFailClosedDecision = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.android.settings",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = false,
            autoTimeEnabled = true,
            appRulesByPackage = emptyMap(),
            isTimeLockActive = true,
            settingsProtection = SettingsProtection.TARGETED,
            webGuardRunning = false,
        )
        assertTrue(targetedStoppedFailClosedDecision.shouldBlock)
        assertEquals(BlockReason.TIME_LOCK_PROTECTED, targetedStoppedFailClosedDecision.reason)

        val fullSettingsDecision = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.android.settings",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            appBlockingEnabled = false,
            autoTimeEnabled = true,
            appRulesByPackage = emptyMap(),
            isTimeLockActive = true,
            settingsProtection = SettingsProtection.FULL,
            webGuardRunning = true,
        )
        assertTrue(fullSettingsDecision.shouldBlock)
        assertEquals(BlockReason.TIME_LOCK_PROTECTED, fullSettingsDecision.reason)
    }

    @Test
    fun degradedMode_notActiveWhenNoTimeLockAndNoAppRules() {
        assertFalse(
            FocusGuardEvaluator.isDegradedAppRulesMode(
                accessibilityRunning = false,
                appRuleCount = 0,
                appBlockingEnabled = true,
                isTimeLockActive = false,
            ),
        )
        assertFalse(
            FocusGuardEvaluator.isDegradedAppRulesMode(
                accessibilityRunning = false,
                appRuleCount = 0,
                appBlockingEnabled = false,
                isTimeLockActive = false,
            ),
        )
        assertFalse(
            FocusGuardEvaluator.isDegradedAppRulesMode(
                accessibilityRunning = true,
                appRuleCount = 0,
                appBlockingEnabled = true,
                isTimeLockActive = false,
            ),
        )
    }

    @Test
    fun systemDialogClasses_allowedInFocusWindowAndFullTimeLock_withoutWeakeningProtections() {
        val ownPkg = "com.aistudio.vesperfocus.vqtrmn"

        // 1. Helper matching: case-insensitive contains, and false when combined with any sensitive token
        assertEquals(
            listOf("ConfirmDeviceCredential", "ConfirmLock", "GrantPermissions"),
            FocusGuardEvaluator.SYSTEM_DIALOG_CLASS_TOKENS,
        )
        assertTrue(FocusGuardEvaluator.isAllowedSystemDialogClass("com.android.settings.password.ConfirmDeviceCredentialActivity"))
        assertTrue(FocusGuardEvaluator.isAllowedSystemDialogClass("com.android.settings.password.confirmlockpattern"))
        assertTrue(FocusGuardEvaluator.isAllowedSystemDialogClass("com.android.permissioncontroller.permission.ui.GRANTPERMISSIONSACTIVITY"))
        assertFalse(FocusGuardEvaluator.isAllowedSystemDialogClass(null))
        assertFalse(FocusGuardEvaluator.isAllowedSystemDialogClass(""))
        assertFalse(FocusGuardEvaluator.isAllowedSystemDialogClass("com.android.settings.SubSettings"))
        assertFalse(FocusGuardEvaluator.isAllowedSystemDialogClass("com.android.settings.ConfirmDeviceCredentialDeviceAdmin"))
        assertFalse(FocusGuardEvaluator.isAllowedSystemDialogClass("com.android.settings.ConfirmLockAccessibility"))
        assertFalse(FocusGuardEvaluator.isAllowedSystemDialogClass("com.android.permissioncontroller.GrantPermissionsAppInfo"))

        // 2. ConfirmDeviceCredentialActivity and ConfirmLockPattern from Settings are allowed
        //    in a focus window, under FULL Time Lock, and under fail-closed TARGETED Time Lock
        val allowedSettingsDialogClasses = listOf(
            "com.android.settings.password.ConfirmDeviceCredentialActivity",
            "com.android.settings.password.ConfirmLockPattern",
        )
        allowedSettingsDialogClasses.forEach { dialogClass ->
            val focusDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = "com.android.settings",
                ownPackageName = ownPkg,
                allowedExternalPackages = setOf("com.phonepe.app"),
                activeImePackages = emptySet(),
                isFocusActive = true,
                className = dialogClass,
                isTimeLockActive = false,
            )
            assertFalse("Expected $dialogClass to be allowed in focus window", focusDecision.shouldBlock)
            assertEquals(BlockReason.NONE, focusDecision.reason)

            val fullLockDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = "com.android.settings",
                ownPackageName = ownPkg,
                allowedExternalPackages = setOf("com.phonepe.app"),
                activeImePackages = emptySet(),
                isFocusActive = false,
                className = dialogClass,
                isTimeLockActive = true,
                settingsProtection = SettingsProtection.FULL,
            )
            assertFalse("Expected $dialogClass to be allowed under FULL Time Lock", fullLockDecision.shouldBlock)
            assertEquals(BlockReason.NONE, fullLockDecision.reason)

            val fullLockAndFocusDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = "com.android.settings",
                ownPackageName = ownPkg,
                allowedExternalPackages = setOf("com.phonepe.app"),
                activeImePackages = emptySet(),
                isFocusActive = true,
                className = dialogClass,
                isTimeLockActive = true,
                settingsProtection = SettingsProtection.FULL,
            )
            assertFalse("Expected $dialogClass to be allowed in focus window + FULL Time Lock", fullLockAndFocusDecision.shouldBlock)

            val failClosedTargetedDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = "com.android.settings",
                ownPackageName = ownPkg,
                allowedExternalPackages = setOf("com.phonepe.app"),
                activeImePackages = emptySet(),
                isFocusActive = false,
                className = dialogClass,
                isTimeLockActive = true,
                settingsProtection = SettingsProtection.TARGETED,
                webGuardRunning = false,
            )
            assertFalse("Expected $dialogClass to be allowed under fail-closed TARGETED Time Lock", failClosedTargetedDecision.shouldBlock)
        }

        // 3. GrantPermissionsActivity from permissioncontroller is allowed in focus window & FULL Time Lock
        val permissionControllerPackages = listOf(
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.samsung.android.permissioncontroller",
        )
        permissionControllerPackages.forEach { pkg ->
            val focusDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = setOf("com.phonepe.app"),
                activeImePackages = emptySet(),
                isFocusActive = true,
                className = "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity",
                isTimeLockActive = false,
            )
            assertFalse("Expected GrantPermissionsActivity from $pkg to be allowed in focus window", focusDecision.shouldBlock)
            assertEquals(BlockReason.NONE, focusDecision.reason)

            val fullLockDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = setOf("com.phonepe.app"),
                activeImePackages = emptySet(),
                isFocusActive = true,
                className = "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity",
                isTimeLockActive = true,
                settingsProtection = SettingsProtection.FULL,
            )
            assertFalse("Expected GrantPermissionsActivity from $pkg to be allowed under FULL Time Lock", fullLockDecision.shouldBlock)
        }

        // 4. Plain SubSettings and DeviceAdmin classes are still blocked in focus window and FULL Time Lock
        val blockedSettingsClasses = listOf(
            "com.android.settings.SubSettings",
            "com.android.settings.applications.specialaccess.deviceadmin.DeviceAdminAdd",
            "com.android.settings.ConfirmDeviceCredentialDeviceAdmin",
        )
        blockedSettingsClasses.forEach { blockedClass ->
            val focusDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = "com.android.settings",
                ownPackageName = ownPkg,
                allowedExternalPackages = setOf("com.phonepe.app"),
                activeImePackages = emptySet(),
                isFocusActive = true,
                className = blockedClass,
                isTimeLockActive = false,
            )
            assertTrue("Expected $blockedClass to remain blocked in focus window", focusDecision.shouldBlock)
            assertEquals(BlockReason.FOCUS_SESSION, focusDecision.reason)

            val fullLockDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = "com.android.settings",
                ownPackageName = ownPkg,
                allowedExternalPackages = setOf("com.phonepe.app"),
                activeImePackages = emptySet(),
                isFocusActive = false,
                className = blockedClass,
                isTimeLockActive = true,
                settingsProtection = SettingsProtection.FULL,
            )
            assertTrue("Expected $blockedClass to remain blocked under FULL Time Lock", fullLockDecision.shouldBlock)
            assertEquals(BlockReason.TIME_LOCK_PROTECTED, fullLockDecision.reason)
        }

        // DeviceAdmin is also blocked under NONE Time Lock (class-token layer)
        val deviceAdminNoneLock = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.android.settings",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = false,
            className = "com.android.settings.applications.specialaccess.deviceadmin.DeviceAdminAdd",
            isTimeLockActive = true,
            settingsProtection = SettingsProtection.NONE,
        )
        assertTrue(deviceAdminNoneLock.shouldBlock)
        assertEquals(BlockReason.TIME_LOCK_PROTECTED, deviceAdminNoneLock.reason)

        // 5. Installers and OEM restricted packages are NEVER bypassed, even with matching dialog class names
        val neverBypassPackages = listOf(
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.samsung.android.packageinstaller",
            "com.miui.securitycenter",
            "com.vivo.permissionmanager",
            "com.samsung.android.lool",
        )
        neverBypassPackages.forEach { pkg ->
            val lockDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = false,
                className = "$pkg.GrantPermissionsActivity",
                isTimeLockActive = true,
                settingsProtection = SettingsProtection.FULL,
            )
            assertTrue("Expected $pkg to remain blocked under Time Lock", lockDecision.shouldBlock)
            assertEquals(BlockReason.TIME_LOCK_PROTECTED, lockDecision.reason)

            val focusDecision = FocusGuardEvaluator.evaluatePackageBlock(
                packageName = pkg,
                ownPackageName = ownPkg,
                allowedExternalPackages = emptySet(),
                activeImePackages = emptySet(),
                isFocusActive = true,
                className = "$pkg.ConfirmDeviceCredentialActivity",
                isTimeLockActive = false,
            )
            assertTrue("Expected $pkg to remain blocked in focus window", focusDecision.shouldBlock)
            assertEquals(BlockReason.FOCUS_SESSION, focusDecision.reason)
        }

        // 6. com.android.intentresolver is always allowed
        assertTrue("com.android.intentresolver" in FocusGuardEvaluator.ALWAYS_ALLOWED_SYSTEM_PACKAGES)
        val intentResolverFocus = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.android.intentresolver",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = true,
            isTimeLockActive = false,
        )
        assertFalse("Expected com.android.intentresolver to be allowed in focus window", intentResolverFocus.shouldBlock)
        assertEquals(BlockReason.NONE, intentResolverFocus.reason)

        val intentResolverFullLock = FocusGuardEvaluator.evaluatePackageBlock(
            packageName = "com.android.intentresolver",
            ownPackageName = ownPkg,
            allowedExternalPackages = emptySet(),
            activeImePackages = emptySet(),
            isFocusActive = true,
            isTimeLockActive = true,
            settingsProtection = SettingsProtection.FULL,
        )
        assertFalse("Expected com.android.intentresolver to be allowed under FULL Time Lock", intentResolverFullLock.shouldBlock)
    }
}

private class InMemorySharedPreferences : SharedPreferences {
    private val map = linkedMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = map.toMutableMap()
    override fun getString(key: String?, defValue: String?): String? = (map[key] as? String) ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = linkedMapOf<String, Any?>()
        private var clearRequested = false

        override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values?.toSet() }
        override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
        override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
        override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
        override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
        override fun clear() = apply { clearRequested = true }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearRequested) map.clear()
            pending.forEach { (k, v) ->
                if (v == null) map.remove(k) else map[k] = v
            }
        }
    }
}





