package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.TypeConverter

enum class AppRuleMode {
    BLOCKED,
    DAILY_LIMIT,
}

/**
 * Per-package app restriction rule persisted in Room.
 *
 * - [AppRuleMode.BLOCKED]: package is blocked at all times while App blocking is enabled.
 * - [AppRuleMode.DAILY_LIMIT]: package is blocked once foreground usage since local midnight
 *   in the pinned timezone reaches [limitMinutes].
 */
@Entity(tableName = "app_rules")
data class AppRule(
    @PrimaryKey val packageName: String,
    val mode: AppRuleMode,
    val limitMinutes: Int = 30,
)

class AppRuleConverters {
    @TypeConverter
    fun fromAppRuleMode(mode: AppRuleMode?): String? = mode?.name

    @TypeConverter
    fun toAppRuleMode(value: String?): AppRuleMode? = value?.let { raw ->
        AppRuleMode.entries.firstOrNull { it.name == raw }
    }
}
