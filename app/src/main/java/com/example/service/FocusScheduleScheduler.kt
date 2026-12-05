package com.example.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.MainActivity
import com.example.data.FocusScheduleEntity
import com.example.prayer.AdhanPrayerCalculator
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import java.util.Calendar
import java.util.TimeZone

object FocusScheduleScheduler {

    const val ACTION_TRIGGER_SCHEDULE = "com.example.action.TRIGGER_FOCUS_SCHEDULE"
    const val EXTRA_SCHEDULE_ID = "extra_schedule_id"
    const val EXTRA_SCHEDULE_LABEL = "extra_schedule_label"
    const val EXTRA_SCHEDULE_DURATION_MIN = "extra_schedule_duration_min"

    const val ACTION_TRIGGER_PRAYER = "com.example.action.TRIGGER_PRAYER_FOCUS"
    const val EXTRA_PRAYER_NAME = "extra_prayer_name"

    const val ACTION_WINDOW_END = "com.example.action.FOCUS_WINDOW_END"

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
    }

    fun syncAllSchedules(
        context: Context,
        schedules: List<FocusScheduleEntity>,
        timeZone: TimeZone = TimeZone.getDefault(),
    ) {
        schedules.forEach { schedule ->
            if (schedule.isEnabled) {
                scheduleNextAlarm(context, schedule, timeZone)
            } else {
                cancelAlarm(context, schedule.id)
            }
        }
    }

    fun syncPrayerAlarms(
        context: Context,
        settings: PrayerSettings,
        timeZone: TimeZone = TimeZone.getDefault(),
    ) {
        if (!settings.enabled) {
            cancelAllPrayerAlarms(context)
            return
        }
        PrayerName.entries.forEach { prayer ->
            if (settings.isPrayerEnabled(prayer)) {
                schedulePrayerAlarm(context, prayer, settings, timeZone)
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

    fun scheduleWindowEndAlarm(context: Context, endTimeMillis: Long) {
        val now = System.currentTimeMillis()
        if (endTimeMillis <= now + 500L) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildWindowEndPendingIntent(context)
        scheduleExactOrInexact(alarmManager, endTimeMillis, pendingIntent)
    }

    fun cancelWindowEndAlarm(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, FocusScheduleReceiver::class.java).apply {
            action = ACTION_WINDOW_END
        }
        val existing = PendingIntent.getBroadcast(
            context,
            WINDOW_END_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        if (existing != null) {
            alarmManager.cancel(existing)
            existing.cancel()
        }
    }

    private fun schedulePrayerAlarm(
        context: Context,
        prayer: PrayerName,
        settings: PrayerSettings,
        timeZone: TimeZone,
    ) {
        val triggerAtMillis = AdhanPrayerCalculator.computeNextTriggerMillis(
            prayer = prayer,
            settings = settings,
            timeZone = timeZone,
        )
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildPrayerPendingIntent(context, prayer)
        scheduleStartAlarm(context, alarmManager, triggerAtMillis, pendingIntent)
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

    fun scheduleNextAlarm(
        context: Context,
        schedule: FocusScheduleEntity,
        timeZone: TimeZone = TimeZone.getDefault(),
    ) {
        val triggerAtMillis = computeNextTriggerMillis(schedule, timeZone = timeZone)
        if (triggerAtMillis == null) {
            cancelAlarm(context, schedule.id)
            return
        }
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildPendingIntent(context, schedule)
        scheduleStartAlarm(context, alarmManager, triggerAtMillis, pendingIntent)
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
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Long? {
        if (schedule.isOneTime) {
            return schedule.oneTimeStartMillis.takeIf { it > nowMillis }
        }
        val activeDays = schedule.activeDays
        if (activeDays.isEmpty()) return null

        val candidate = Calendar.getInstance(timeZone).apply {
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
            val dayIndex = FocusWindowEngine.calendarDayToMaskIndex(probe.get(Calendar.DAY_OF_WEEK))
            if (dayIndex in activeDays && probe.timeInMillis > nowMillis) {
                return probe.timeInMillis
            }
        }
        return null
    }

    enum class StartAlarmStrategy {
        ALARM_CLOCK,
        INEXACT_FALLBACK,
    }

    /**
     * Always attempts [scheduleAlarmClock] first without checking `canScheduleExactAlarms()`,
     * falling back to [scheduleInexactFallback] only when a [SecurityException] is thrown.
     */
    internal fun dispatchStartAlarm(
        scheduleAlarmClock: () -> Unit,
        scheduleInexactFallback: () -> Unit,
    ): StartAlarmStrategy {
        return try {
            scheduleAlarmClock()
            StartAlarmStrategy.ALARM_CLOCK
        } catch (_: SecurityException) {
            scheduleInexactFallback()
            StartAlarmStrategy.INEXACT_FALLBACK
        }
    }

    /**
     * Schedules a schedule/prayer start alarm using [AlarmManager.setAlarmClock] unconditionally
     * (without gating on `canScheduleExactAlarms()`) so the alarm fires at the exact scheduled
     * second even in Doze and carries a background foreground-service start exemption on
     * Android 12–16. Falls back to [AlarmManager.setAndAllowWhileIdle] only if `setAlarmClock`
     * throws [SecurityException].
     */
    private fun scheduleStartAlarm(
        context: Context,
        alarmManager: AlarmManager,
        triggerAtMillis: Long,
        pendingIntent: PendingIntent,
    ) {
        val showIntent = buildShowAlarmPendingIntent(context)
        runCatching {
            dispatchStartAlarm(
                scheduleAlarmClock = {
                    alarmManager.setAlarmClock(
                        AlarmManager.AlarmClockInfo(triggerAtMillis, showIntent),
                        pendingIntent,
                    )
                },
                scheduleInexactFallback = {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent,
                    )
                },
            )
        }
    }

    private fun scheduleExactOrInexact(
        alarmManager: AlarmManager,
        triggerAtMillis: Long,
        pendingIntent: PendingIntent,
    ) {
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

    private fun buildShowAlarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            SHOW_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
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

    private fun buildWindowEndPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, FocusScheduleReceiver::class.java).apply {
            action = ACTION_WINDOW_END
        }
        return PendingIntent.getBroadcast(
            context,
            WINDOW_END_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun requestCodeFor(scheduleId: Long): Int = (40_000L + (scheduleId % 10_000L)).toInt()

    private fun prayerRequestCodeFor(prayer: PrayerName): Int = 50_000 + prayer.ordinal

    private const val WINDOW_END_REQUEST_CODE = 59_999
    private const val SHOW_ALARM_REQUEST_CODE = 59_998
}
