package com.example

import android.app.AlarmManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.FocusPreferencesStore
import com.example.data.FocusRepository
import com.example.data.FocusScheduleEntity
import com.example.data.VesperFocusDatabase
import com.example.prayer.PrayerSettings
import com.example.service.FocusScheduleScheduler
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
        composeRule.onNodeWithTag("rule_block_notifications").performClick()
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
    fun timeLockSetupDialog_whenStrictLockOff_showsPromptAndDefaultsStrictLockToOn() {
        var activatedStrictLock: Boolean? = null

        composeRule.setContent {
            VesperFocusTheme {
                TimeLockSetupDialog(
                    onDismiss = {},
                    onActivatePassword = { _, _, strict -> activatedStrictLock = strict },
                    onActivateNoEarlyUnlock = { _, strict -> activatedStrictLock = strict },
                    isTimeLockActive = false,
                    isStrictLockCurrentlyEnabled = false,
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("time_lock_setup_strict_lock_prompt").assertIsDisplayed()
        composeRule.onNodeWithTag("time_lock_setup_strict_lock_toggle").assertIsDisplayed()
        composeRule.onNodeWithText("best-effort", substring = true).assertIsDisplayed()

        // Activate without toggling Strict Lock -> defaults to ON (true)
        composeRule.onNodeWithTag("time_lock_mode_no_early").performClick()
        composeRule.onNodeWithTag("time_lock_confirm_activate").performClick()
        composeRule.waitForIdle()
        assertEquals(true, activatedStrictLock)
    }

    @Test
    fun timeLockSetupDialog_whenStrictLockOffAndToggledOff_passesStrictLockFalse() {
        var activatedStrictLock: Boolean? = null

        composeRule.setContent {
            VesperFocusTheme {
                TimeLockSetupDialog(
                    onDismiss = {},
                    onActivatePassword = { _, _, strict -> activatedStrictLock = strict },
                    onActivateNoEarlyUnlock = { _, strict -> activatedStrictLock = strict },
                    isTimeLockActive = false,
                    isStrictLockCurrentlyEnabled = false,
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("time_lock_setup_strict_lock_toggle").performClick()
        composeRule.onNodeWithTag("time_lock_mode_no_early").performClick()
        composeRule.onNodeWithTag("time_lock_confirm_activate").performClick()
        composeRule.waitForIdle()
        assertFalse(activatedStrictLock ?: true)
    }

    @Test
    fun timeLockSetupDialog_whenStrictLockAlreadyOn_hidesPromptAndKeepsStrictLockOn() {
        var activatedStrictLock: Boolean? = null

        composeRule.setContent {
            VesperFocusTheme {
                TimeLockSetupDialog(
                    onDismiss = {},
                    onActivatePassword = { _, _, strict -> activatedStrictLock = strict },
                    onActivateNoEarlyUnlock = { _, strict -> activatedStrictLock = strict },
                    isTimeLockActive = false,
                    isStrictLockCurrentlyEnabled = true,
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("time_lock_setup_strict_lock_prompt").assertDoesNotExist()
        composeRule.onNodeWithTag("time_lock_mode_no_early").performClick()
        composeRule.onNodeWithTag("time_lock_confirm_activate").performClick()
        composeRule.waitForIdle()
        assertEquals(true, activatedStrictLock)
    }
}
