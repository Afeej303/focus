package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.FocusPreferencesStore
import com.example.data.FocusRepository
import com.example.data.VesperFocusDatabase
import com.example.prayer.PrayerName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Calendar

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

                when (intent.action) {
                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED,
                    Intent.ACTION_DATE_CHANGED -> {
                        val schedules = repo.schedules.first()
                        val prayerSettings = repo.prayerSettings.first()
                        FocusScheduleScheduler.syncAllSchedules(appContext, schedules)
                        FocusScheduleScheduler.syncPrayerAlarms(appContext, prayerSettings)
                    }
                    FocusScheduleScheduler.ACTION_TRIGGER_SCHEDULE -> {
                        val scheduleId = intent.getLongExtra(FocusScheduleScheduler.EXTRA_SCHEDULE_ID, -1L)
                        val fallbackLabel = intent.getStringExtra(FocusScheduleScheduler.EXTRA_SCHEDULE_LABEL)
                            ?: "Focus Session"
                        val fallbackDuration = intent.getIntExtra(FocusScheduleScheduler.EXTRA_SCHEDULE_DURATION_MIN, 45)

                        val prefs = repo.preferences.first()
                        val schedules = repo.schedules.first()
                        val matched = schedules.firstOrNull { it.id == scheduleId }

                        if (prefs.autoStartSchedules && (matched == null || matched.isEnabled)) {
                            FocusSessionController.startFocusSession(
                                context = appContext,
                                minutes = matched?.durationMinutes ?: fallbackDuration,
                                title = matched?.label ?: fallbackLabel,
                            )
                        }

                        // Reschedule all enabled alarms for their next occurrence
                        FocusScheduleScheduler.syncAllSchedules(appContext, schedules)
                    }
                    FocusScheduleScheduler.ACTION_TRIGGER_PRAYER -> {
                        val prayer = PrayerName.fromNameOrNull(
                            intent.getStringExtra(FocusScheduleScheduler.EXTRA_PRAYER_NAME)
                        )
                        val prayerSettings = repo.prayerSettings.first()
                        if (prayer != null && prayerSettings.enabled && prayerSettings.isPrayerEnabled(prayer)) {
                            val isFriday = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) == Calendar.FRIDAY
                            val durationMinutes = prayerSettings.durationFor(prayer, isFriday)
                            val sessionTitle = prayerSettings.sessionTitleFor(prayer, isFriday)
                            FocusSessionController.startOrExtendPrayerSession(
                                context = appContext,
                                minutes = durationMinutes,
                                title = sessionTitle,
                            )
                        }
                        // Immediately arm tomorrow's shifted solar prayer time
                        FocusScheduleScheduler.syncPrayerAlarms(appContext, prayerSettings)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
