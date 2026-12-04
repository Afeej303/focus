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

                val schedules = repo.schedules.first()
                val prayerSettings = repo.prayerSettings.first()

                when (intent.action) {
                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED,
                    Intent.ACTION_DATE_CHANGED -> {
                        FocusScheduleScheduler.syncAllSchedules(appContext, schedules)
                        FocusScheduleScheduler.syncPrayerAlarms(appContext, prayerSettings)
                        // Statelessly evaluate all active windows (with tamper/reboot handling)
                        // and restart FocusOverlayService immediately if a window is active.
                        FocusSessionController.onBootOrAlarmEvent(appContext)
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

                        // Reschedule all enabled alarms for their next occurrence
                        FocusScheduleScheduler.syncAllSchedules(appContext, schedules)
                        FocusScheduleScheduler.syncPrayerAlarms(appContext, prayerSettings)
                    }
                    FocusScheduleScheduler.ACTION_WINDOW_END -> {
                        FocusSessionController.onBootOrAlarmEvent(appContext)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
