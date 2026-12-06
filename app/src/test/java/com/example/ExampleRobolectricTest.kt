package com.example

import android.app.AlarmManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppRuleMode
import com.example.data.BlockedDomainEntity
import com.example.data.FocusPreferencesStore
import com.example.data.FocusRepository
import com.example.data.FocusScheduleEntity
import com.example.data.VesperFocusDatabase
import com.example.prayer.PrayerSettings
import com.example.service.FocusScheduleScheduler
import com.example.service.FocusSessionController
import com.example.service.SettingsProtection
import com.example.service.TimeLockEngine
import com.example.service.TimeLockState
import com.example.ui.components.TimeLockCard
import com.example.ui.components.TimeLockSetupDialog
import com.example.ui.screens.FocusSessionOverlayScreen
import com.example.ui.screens.SchedulesAndTimersScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.state.ActiveTimerState
import com.example.ui.state.VesperUiState
import com.example.ui.theme.VesperFocusTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun appName_matchesVesperFocus() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Vesper Focus", appName)
    }

    @Test
    fun focusRepository_seedsAndPersistsSchedulesAndRules() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, VesperFocusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = FocusRepository(db.focusDao(), FocusPreferencesStore(context))
            repo.ensureSeeded()

            val schedules = repo.schedules.first()
            assertEquals(3, schedules.size)
            assertEquals("Morning Deep Work", schedules[0].label)

            val permitted = repo.permittedAppRules.first()
            assertTrue(permitted.isEmpty())
            assertTrue(repo.customAllowedApps.first().isEmpty())
            repo.addCustomAllowedApp("com.example.reader", "Reader", addedAtMillis = 1_000L)
            assertEquals(1, repo.customAllowedApps.first().size)

            repo.saveSchedule(
                label = "Late Night Review",
                hour24 = 21,
                minute = 15,
                durationMinutes = 30,
                daysMask = "0,1,2,3,4",
            )
            val updatedSchedules = repo.schedules.first()
            assertEquals(4, updatedSchedules.size)
            assertTrue(updatedSchedules.any { it.label == "Late Night Review" })
        } finally {
            db.close()
        }
    }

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
    fun focusOverlayScreen_whenActive_showsLockdownAndHoldToEnd() {
        val rulesWithIds = FocusRepository.defaultAppRules().mapIndexed { index, entity ->
            entity.copy(id = (index + 1).toLong())
        }
        val sampleState = VesperUiState(
            schedules = FocusRepository.defaultSchedules().mapIndexed { index, entity ->
                entity.copy(id = (index + 1).toLong())
            },
            allAppRules = rulesWithIds,
            permittedAppRules = rulesWithIds.filter { it.isPermitted },
            timer = ActiveTimerState(
                sessionTitle = "Deep Work",
                remainingSeconds = 23 * 60 + 40,
                maxSeconds = 45 * 60,
                isActive = true,
                untilLabel = "Until 09:00 AM",
            ),
            hasOverlayPermission = true,
            isLoaded = true,
        )

        composeRule.setContent {
            VesperFocusTheme {
                FocusSessionOverlayScreen(
                    uiState = sampleState,
                    onStartFocus = {},
                    onSaveNotes = {},
                    onSelectAmbientTrack = {},
                    onOpenRules = {},
                    onRequestOverlayPermission = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("overlay_session_title").assertTextContains("Deep Work")
        composeRule.onNodeWithTag("strict_lock_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("time_left_display").assertTextContains("23:40")
        composeRule.onNodeWithTag("pause_resume_button").assertDoesNotExist()
        composeRule.onNodeWithTag("add_five_min_button").assertDoesNotExist()
        composeRule.onNodeWithTag("reset_timer_button").assertDoesNotExist()
    }

    @Test
    fun focusOverlayScreen_whenIdle_showsStartLockAndPermissionBanner() {
        val rulesWithIds = FocusRepository.defaultAppRules().mapIndexed { index, entity ->
            entity.copy(id = (index + 1).toLong())
        }
        val sampleState = VesperUiState(
            allAppRules = rulesWithIds,
            permittedAppRules = rulesWithIds.filter { it.isPermitted },
            timer = ActiveTimerState(isActive = false),
            hasOverlayPermission = false,
            isLoaded = true,
        )

        var started = false
        var openedSettings = false
        composeRule.setContent {
            VesperFocusTheme {
                FocusSessionOverlayScreen(
                    uiState = sampleState,
                    onStartFocus = { started = true },
                    onSaveNotes = {},
                    onSelectAmbientTrack = {},
                    onOpenRules = { openedSettings = true },
                    onRequestOverlayPermission = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("setup_permissions_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("setup_permissions_action_button").performClick()
        composeRule.onNodeWithTag("start_focus_lock_button").performClick()
        assertTrue(openedSettings)
        assertTrue(started)
    }

    @Test
    fun schedulesScreen_rendersAndOpensModal() {
        val sampleState = VesperUiState(
            schedules = FocusRepository.defaultSchedules().mapIndexed { index, entity ->
                entity.copy(id = (index + 1).toLong())
            },
            allAppRules = FocusRepository.defaultAppRules().mapIndexed { index, entity ->
                entity.copy(id = (index + 1).toLong())
            },
            permittedAppRules = FocusRepository.defaultAppRules().filter { it.isPermitted },
            isLoaded = true,
        )

        var savedLabel = ""
        composeRule.setContent {
            VesperFocusTheme {
                SchedulesAndTimersScreen(
                    uiState = sampleState,
                    onToggleSchedule = {},
                    onSaveSchedule = { _, label, _, _, _, _, _ -> savedLabel = label },
                    onDeleteSchedule = {},
                    onStartSchedule = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Morning Deep Work").assertIsDisplayed()
        composeRule.onNodeWithText("Afternoon Sprint").assertIsDisplayed()
        composeRule.onNodeWithTag("create_schedule_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("save_schedule_button").performClick()
        composeRule.waitForIdle()
        assertEquals("Afternoon Review", savedLabel)
    }

    @Test
    fun settingsScreen_rendersSetupChecklistAndOverlayPermissionCard() {
        val rulesWithIds = FocusRepository.defaultAppRules().mapIndexed { index, entity ->
            entity.copy(id = (index + 1).toLong())
        }
        val sampleState = VesperUiState(
            allAppRules = rulesWithIds,
            permittedAppRules = rulesWithIds.filter { it.isPermitted },
            hasOverlayPermission = false,
            isLoaded = true,
        )

        var blockNotificationsToggled = false
        composeRule.setContent {
            VesperFocusTheme {
                SettingsScreen(
                    uiState = sampleState,
                    onToggleBlockNotifications = { blockNotificationsToggled = true },
                    onToggleDimLockScreen = {},
                    onToggleAutoStartSchedules = {},
                    onRequestOverlayPermission = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Settings").assertIsDisplayed()
        composeRule.onNodeWithTag("rules_overlay_permission_card").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasTestTag("rule_block_notifications"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rule_block_notifications").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(blockNotificationsToggled)
    }

    @Test
    fun scheduleAndPrayerStartAlarms_useSetAlarmClockEvenWhenExactAlarmFlagIsFalse() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarmManager = Shadows.shadowOf(alarmManager)

        val schedule = FocusScheduleEntity(
            id = 42L,
            label = "Deep Work",
            hour24 = 9,
            minute = 15,
            durationMinutes = 45,
            daysMask = "0,1,2,3,4,5,6",
            isEnabled = true,
        )
        FocusScheduleScheduler.scheduleNextAlarm(context, schedule)
        assertNotNull(
            "Expected schedule start alarm to register via AlarmManager.setAlarmClock",
            alarmManager.nextAlarmClock,
        )

        shadowAlarmManager.scheduledAlarms.clear()
        val prayerSettings = PrayerSettings(
            enabled = true,
            fajrEnabled = true,
            dhuhrEnabled = false,
            asrEnabled = false,
            maghribEnabled = false,
            ishaEnabled = false,
        )
        FocusScheduleScheduler.syncPrayerAlarms(context, prayerSettings)
        assertNotNull(
            "Expected prayer start alarm to register via AlarmManager.setAlarmClock",
            alarmManager.nextAlarmClock,
        )
    }

    @Test
    fun timeLockSetupDialog_settingsProtectionDefaultsTargetedShowsWarningForNoneAndOffersFullWhenWebGuardOff() {
        var activatedDays: Int? = null
        var activatedProtection: SettingsProtection? = null

        composeRule.setContent {
            VesperFocusTheme {
                TimeLockSetupDialog(
                    onDismiss = {},
                    onActivatePassword = { days, _, protection ->
                        activatedDays = days
                        activatedProtection = protection
                    },
                    onActivateNoEarlyUnlock = { days, protection ->
                        activatedDays = days
                        activatedProtection = protection
                    },
                    isTimeLockActive = false,
                    isAutoTimeEnabled = true,
                    isAccessibilityServiceRunning = true,
                    isWebGuardServiceRunning = false,
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("time_lock_setup_settings_targeted").assertIsDisplayed()
        composeRule.onNodeWithTag("time_lock_setup_settings_full").assertIsDisplayed()
        composeRule.onNodeWithTag("time_lock_setup_settings_none").assertIsDisplayed()
        // TARGETED is default, and WebGuardService is off -> prerequisite notice + switch-to-FULL offer displayed
        composeRule.onNodeWithTag("time_lock_setup_prereq_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("time_lock_setup_switch_to_full").assertIsDisplayed()

        // Selecting NONE shows the required warning and enables activation
        composeRule.onNodeWithTag("time_lock_setup_settings_none").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("time_lock_setup_settings_none_warning").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Accessibility, App info and Device admin stay reachable, so the lock and guard can be switched off by hand",
        ).assertIsDisplayed()

        composeRule.onNodeWithTag("time_lock_mode_no_early").performClick()
        composeRule.onNodeWithTag("time_lock_confirm_activate").performClick()
        composeRule.waitForIdle()
        assertEquals(7, activatedDays)
        assertEquals(SettingsProtection.NONE, activatedProtection)
    }

    @Test
    fun timeLockCard_displaysChosenSettingsProtectionStatusReadOnly() {
        val now = 1_760_000_000_000L
        val lockedTargeted = TimeLockEngine.createNoEarlyUnlockLock(
            durationDays = 7,
            effectiveNowMillis = now,
            settingsProtection = SettingsProtection.TARGETED,
        )

        composeRule.setContent {
            VesperFocusTheme {
                TimeLockCard(
                    timeLockState = lockedTargeted,
                    effectiveNowMillis = now + 1_000L,
                    onEnableClick = {},
                    onExtendClick = {},
                    onUnlockClick = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("time_lock_card_settings_lock_status").assertIsDisplayed()
        composeRule.onNodeWithText("Vesper's own Settings pages", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("time_lock_setup_settings_targeted").assertDoesNotExist()
    }

    @Test
    fun timeLockState_settingsProtectionRoundTripsDataStoreAndSharedPrefsMirror() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = FocusPreferencesStore(context)
        val t0 = 1_760_000_000_000L

        val mirrorSp = context.getSharedPreferences("vesper_focus_mirror_test", Context.MODE_PRIVATE)
        listOf(SettingsProtection.TARGETED, SettingsProtection.FULL, SettingsProtection.NONE).forEach { mode ->
            val state = TimeLockEngine.createNoEarlyUnlockLock(
                durationDays = 7,
                effectiveNowMillis = t0,
                settingsProtection = mode,
            )
            store.saveTimeLockState(state)
            assertEquals(mode, store.timeLockFlow.first().settingsProtection)

            mirrorSp.edit().apply {
                FocusSessionController.writeTimeLockMirror(this, state)
                apply()
            }
            assertEquals(mode, FocusSessionController.readTimeLockMirror(mirrorSp).settingsProtection)
        }

        val cleared = TimeLockState()
        store.saveTimeLockState(cleared)
        assertEquals(SettingsProtection.NONE, store.timeLockFlow.first().settingsProtection)
        mirrorSp.edit().apply {
            FocusSessionController.writeTimeLockMirror(this, cleared)
            apply()
        }
        assertEquals(SettingsProtection.NONE, FocusSessionController.readTimeLockMirror(mirrorSp).settingsProtection)
    }

    @Test
    fun roomMigration_5To6_preservesAppRulesWithBlockWebsiteTrueAndCreatesBlockedDomainsTable() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "vesper_migration_5_6_test.db"
        context.deleteDatabase(dbName)

        // Create a version-5 schema matching VesperFocusDatabase v5 prior to MIGRATION_5_6
        val v5Callback = object : SupportSQLiteOpenHelper.Callback(5) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `focus_schedules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `label` TEXT NOT NULL,
                        `hour24` INTEGER NOT NULL,
                        `minute` INTEGER NOT NULL,
                        `durationMinutes` INTEGER NOT NULL,
                        `daysMask` TEXT NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `oneTimeStartMillis` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `allowed_app_rules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `appName` TEXT NOT NULL,
                        `permissionMode` TEXT NOT NULL,
                        `iconKey` TEXT NOT NULL,
                        `isPermitted` INTEGER NOT NULL,
                        `isHighlighted` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `app_rules` (
                        `packageName` TEXT NOT NULL,
                        `mode` TEXT NOT NULL,
                        `limitMinutes` INTEGER NOT NULL,
                        PRIMARY KEY(`packageName`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `custom_allowed_apps` (
                        `packageName` TEXT NOT NULL,
                        `appName` TEXT NOT NULL,
                        `addedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`packageName`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "INSERT INTO `app_rules` (`packageName`, `mode`, `limitMinutes`) VALUES ('com.google.android.youtube', 'BLOCKED', 0)",
                )
                db.execSQL(
                    "INSERT INTO `app_rules` (`packageName`, `mode`, `limitMinutes`) VALUES ('com.instagram.android', 'DAILY_LIMIT', 30)",
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(v5Callback)
                .build(),
        )
        helper.writableDatabase.close()
        helper.close()

        // Open with Room at version 6 using MIGRATION_5_6 (validates full schema match!)
        val migratedDb = Room.databaseBuilder(context, VesperFocusDatabase::class.java, dbName)
            .addMigrations(VesperFocusDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migratedDb.focusDao()
            val rules = dao.getAllPackageRulesOnce().associateBy { it.packageName }
            assertEquals(2, rules.size)
            val yt = rules["com.google.android.youtube"]
            assertNotNull(yt)
            assertEquals(AppRuleMode.BLOCKED, yt!!.mode)
            assertTrue("Existing app_rules rows must default blockWebsite=true after 5->6 migration", yt.blockWebsite)

            val ig = rules["com.instagram.android"]
            assertNotNull(ig)
            assertEquals(AppRuleMode.DAILY_LIMIT, ig!!.mode)
            assertEquals(30, ig.limitMinutes)
            assertTrue(ig.blockWebsite)

            // Verify blocked_domains table CRUD works cleanly
            assertTrue(dao.getAllBlockedDomainsOnce().isEmpty())
            dao.upsertBlockedDomain(BlockedDomainEntity("reddit.com"))
            assertEquals(listOf("reddit.com"), dao.getAllBlockedDomainsOnce().map { it.domain })
            dao.deleteBlockedDomain("reddit.com")
            assertTrue(dao.getAllBlockedDomainsOnce().isEmpty())
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }
}

