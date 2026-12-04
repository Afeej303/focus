package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "focus_schedules")
data class FocusScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    val hour24: Int,
    val minute: Int,
    val durationMinutes: Int,
    val daysMask: String, // Comma-separated day indices 0 (Mon) .. 6 (Sun); blank = one-time (no repeat)
    val isEnabled: Boolean,
    val createdAt: Long = System.currentTimeMillis(),
    val oneTimeStartMillis: Long = 0L,
) {
    val activeDays: Set<Int>
        get() = daysMask
            .split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 0..6 }
            .toSet()

    val isOneTime: Boolean
        get() = activeDays.isEmpty()

    val isEveryDay: Boolean
        get() = activeDays.size == 7

    val formattedTime12: String
        get() {
            val h12 = if (hour24 % 12 == 0) 12 else hour24 % 12
            return "%02d:%02d".format(h12, minute)
        }

    val amPm: String
        get() = if (hour24 >= 12) "PM" else "AM"
}
