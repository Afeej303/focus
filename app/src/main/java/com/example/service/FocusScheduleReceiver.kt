package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.FocusPreferencesStore
import com.example.data.FocusRepository
import com.example.data.VesperFocusDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class FocusScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = FocusRepository(
                    VesperFocusDatabase.getInstance(appContext).focusDao(),
                    FocusPreferencesStore(appContext),
                )
                repo.ensureSeeded()
                val pinnedTimeZone = FocusWindowEngine.resolvePinnedTimeZone(repo.ensurePinnedTimeZoneId())

                val schedules = repo.schedules.first()
                val prayerSettings = repo.prayerSettings.first()

                when (intent.action) {
                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED,
                    Intent.ACTION_DATE_CHANGED,
                    ACTION_SCHEDULE_EXACT_ALARM_STATE_CHANGED -> {
                        FocusScheduleScheduler.syncAllSchedules(appContext, schedules, pinnedTimeZone)
                        FocusScheduleScheduler.syncPrayerAlarms(appContext, prayerSettings, pinnedTimeZone)
                        // Statelessly evaluate all active windows (with tamper/reboot handling)
                        // and restart FocusOverlayService immediately if a window is active.
                        FocusSessionController.onBootOrAlarmEvent(
                            context = appContext,
                            resetScheduledAlarm = true,
                        )
                    }
                    FocusScheduleScheduler.ACTION_TRIGGER_SCHEDULE,
                    FocusScheduleScheduler.ACTION_TRIGGER_PRAYER -> {
                        // AlarmManager can occasionally deliver an exact alarm a few hundred ms
                        // early; if the window isn't active yet on the first check, wait briefly
                        // for the boundary second and re-evaluate statelessly.
                        FocusSessionController.onBootOrAlarmEvent(appContext)
                        if (!FocusSessionController.isFocusActiveNow(appContext)) {
                            delay(1_200L)
                            FocusSessionController.onBootOrAlarmEvent(appContext)
                        }

                        // Reschedule all enabled alarms for their next occurrence using pinned timezone
                        FocusScheduleScheduler.syncAllSchedules(appContext, schedules, pinnedTimeZone)
                        FocusScheduleScheduler.syncPrayerAlarms(appContext, prayerSettings, pinnedTimeZone)
                    }
                    FocusScheduleScheduler.ACTION_WINDOW_END -> {
                        FocusSessionController.onBootOrAlarmEvent(
                            context = appContext,
                            resetScheduledAlarm = true,
                        )
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val ACTION_SCHEDULE_EXACT_ALARM_STATE_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
    }
}
