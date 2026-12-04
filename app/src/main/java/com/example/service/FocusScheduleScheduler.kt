package com.example.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.data.FocusScheduleEntity
import com.example.prayer.AdhanPrayerCalculator
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import java.util.Calendar

object FocusScheduleScheduler {

    const val ACTION_TRIGGER_SCHEDULE = "com.example.action.TRIGGER_FOCUS_SCHEDULE"
    const val EXTRA_SCHEDULE_ID = "extra_schedule_id"
    const val EXTRA_SCHEDULE_LABEL = "extra_schedule_label"
    const val EXTRA_SCHEDULE_DURATION_MIN = "extra_schedule_duration_min"

    const val ACTION_TRIGGER_PRAYER = "com.example.action.TRIGGER_PRAYER_FOCUS"
    const val EXTRA_PRAYER_NAME = "extra_prayer_name"

    fun syncAllSchedules(context: Context, schedules: List<FocusScheduleEntity>) {
        schedules.forEach { schedule ->
            if (schedule.isEnabled) {
                scheduleNextAlarm(context, schedule)
            } else {
                cancelAlarm(context, schedule.id)
            }
        }
    }

    fun syncPrayerAlarms(context: Context, settings: PrayerSettings) {
        if (!settings.enabled) {
            cancelAllPrayerAlarms(context)
            return
        }
        PrayerName.entries.forEach { prayer ->
            if (settings.isPrayerEnabled(prayer)) {
                schedulePrayerAlarm(context, prayer, settings)
            } else {
                cancelPrayerAlarm(context, prayer)
            }
        }
    }

    fun cancelAllPrayerAlarms(context: Context) {
        PrayerName.entries.forEach { prayer ->
            cancelPrayerAlarm(context, prayer)
        }
    }

    private fun schedulePrayerAlarm(
        context: Context,
        prayer: PrayerName,
        settings: PrayerSettings,
    ) {
        val triggerAtMillis = AdhanPrayerCalculator.computeNextTriggerMillis(prayer, settings)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildPrayerPendingIntent(context, prayer)

        runCatching {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent,
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent,
                )
            }
        }
    }

    private fun cancelPrayerAlarm(context: Context, prayer: PrayerName) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, FocusScheduleReceiver::class.java).apply {
            action = ACTION_TRIGGER_PRAYER
        }
        val existing = PendingIntent.getBroadcast(
            context,
            prayerRequestCodeFor(prayer),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        if (existing != null) {
            alarmManager.cancel(existing)
            existing.cancel()
        }
    }

    fun scheduleNextAlarm(context: Context, schedule: FocusScheduleEntity) {
        val triggerAtMillis = computeNextTriggerMillis(schedule) ?: return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildPendingIntent(context, schedule)

        runCatching {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent,
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent,
                )
            }
        }
    }

    fun cancelAlarm(context: Context, scheduleId: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, FocusScheduleReceiver::class.java).apply {
            action = ACTION_TRIGGER_SCHEDULE
        }
        val existing = PendingIntent.getBroadcast(
            context,
            requestCodeFor(scheduleId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        if (existing != null) {
            alarmManager.cancel(existing)
            existing.cancel()
        }
    }

    fun computeNextTriggerMillis(
        schedule: FocusScheduleEntity,
        nowMillis: Long = System.currentTimeMillis(),
    ): Long? {
        val activeDays = schedule.activeDays
        if (activeDays.isEmpty()) return null

        val candidate = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        // Check today through the next 7 days to find the earliest strict-future match
        for (offset in 0..7) {
            val probe = (candidate.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, offset)
                set(Calendar.HOUR_OF_DAY, schedule.hour24)
                set(Calendar.MINUTE, schedule.minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val dayIndex = calendarDayToMaskIndex(probe.get(Calendar.DAY_OF_WEEK))
            if (dayIndex in activeDays && probe.timeInMillis > nowMillis + 1_000L) {
                return probe.timeInMillis
            }
        }
        return null
    }

    private fun calendarDayToMaskIndex(dayOfWeek: Int): Int = when (dayOfWeek) {
        Calendar.MONDAY -> 0
        Calendar.TUESDAY -> 1
        Calendar.WEDNESDAY -> 2
        Calendar.THURSDAY -> 3
        Calendar.FRIDAY -> 4
        Calendar.SATURDAY -> 5
        Calendar.SUNDAY -> 6
        else -> 0
    }

    private fun buildPendingIntent(context: Context, schedule: FocusScheduleEntity): PendingIntent {
        val intent = Intent(context, FocusScheduleReceiver::class.java).apply {
            action = ACTION_TRIGGER_SCHEDULE
            putExtra(EXTRA_SCHEDULE_ID, schedule.id)
            putExtra(EXTRA_SCHEDULE_LABEL, schedule.label)
            putExtra(EXTRA_SCHEDULE_DURATION_MIN, schedule.durationMinutes)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCodeFor(schedule.id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildPrayerPendingIntent(context: Context, prayer: PrayerName): PendingIntent {
        val intent = Intent(context, FocusScheduleReceiver::class.java).apply {
            action = ACTION_TRIGGER_PRAYER
            putExtra(EXTRA_PRAYER_NAME, prayer.name)
        }
        return PendingIntent.getBroadcast(
            context,
            prayerRequestCodeFor(prayer),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun requestCodeFor(scheduleId: Long): Int = (40_000L + (scheduleId % 10_000L)).toInt()

    private fun prayerRequestCodeFor(prayer: PrayerName): Int = 50_000 + prayer.ordinal
}
