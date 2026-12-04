package com.example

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
import com.example.service.FocusScheduleScheduler
import com.example.ui.screens.FocusRulesScreen
import com.example.ui.screens.FocusSessionOverlayScreen
import com.example.ui.screens.SchedulesAndTimersScreen
import com.example.ui.state.ActiveTimerState
import com.example.ui.state.VesperUiState
import com.example.ui.theme.VesperFocusTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
            assertEquals(4, permitted.size)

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
                isPaused = false,
                isActive = true,
                untilLabel = "Until 09:00 AM",
            ),
            hasOverlayPermission = true,
            isLoaded = true,
        )

        var pausedClicked = false
        composeRule.setContent {
            VesperFocusTheme {
                FocusSessionOverlayScreen(
                    uiState = sampleState,
                    onStartFocus = {},
                    onTogglePause = { pausedClicked = true },
                    onAddFiveMinutes = {},
                    onResetTimer = {},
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
        composeRule.onNodeWithTag("pause_resume_button").performClick()
        assertTrue(pausedClicked)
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
        var grantedRequested = false
        composeRule.setContent {
            VesperFocusTheme {
                FocusSessionOverlayScreen(
                    uiState = sampleState,
                    onStartFocus = { started = true },
                    onTogglePause = {},
                    onAddFiveMinutes = {},
                    onResetTimer = {},
                    onSaveNotes = {},
                    onSelectAmbientTrack = {},
                    onOpenRules = {},
                    onRequestOverlayPermission = { grantedRequested = true },
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("overlay_permission_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("grant_overlay_permission_button").performClick()
        composeRule.onNodeWithTag("start_focus_lock_button").performClick()
        assertTrue(grantedRequested)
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
                    onDurationChange = {},
                    onStartTimer = {},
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
    fun rulesScreen_rendersShieldAndOverlayPermissionCard() {
        val rulesWithIds = FocusRepository.defaultAppRules().mapIndexed { index, entity ->
            entity.copy(id = (index + 1).toLong())
        }
        val sampleState = VesperUiState(
            allAppRules = rulesWithIds,
            permittedAppRules = rulesWithIds.filter { it.isPermitted },
            hasOverlayPermission = false,
            isLoaded = true,
        )

        var toggledApp = ""
        composeRule.setContent {
            VesperFocusTheme {
                FocusRulesScreen(
                    uiState = sampleState,
                    onToggleBlockNotifications = {},
                    onToggleDimLockScreen = {},
                    onToggleAutoStartSchedules = {},
                    onToggleAppPermitted = { toggledApp = it.appName },
                    onCycleAppMode = {},
                    onRequestOverlayPermission = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Focus rules").assertIsDisplayed()
        composeRule.onNodeWithTag("rules_overlay_permission_card").assertIsDisplayed()
        composeRule.onNodeWithTag("rule_app_toggle_notes").performClick()
        composeRule.waitForIdle()
        assertEquals("Notes", toggledApp)
    }
}
