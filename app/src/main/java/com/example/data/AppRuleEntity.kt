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
 * - [AppRuleMode.BLOCKED]: package is blocked at all times.
 * - [AppRuleMode.DAILY_LIMIT]: package is blocked once foreground usage since local midnight
 *   in the pinned timezone reaches [limitMinutes].
 */
@Entity(tableName = "app_rules")
data class AppRule(
    @PrimaryKey val packageName: String,
    val mode: AppRuleMode,
    val limitMinutes: Int = 30,
)

/**
 * Persisted 24-hour delayed loosening change for an [AppRule].
 *
 * Loosening actions (raising a daily limit, switching [AppRuleMode.BLOCKED] to
 * [AppRuleMode.DAILY_LIMIT], or removing a rule) are stored here and take effect once
 * the anchor-corrected effective clock reaches [effectiveAtMillis].
 */
@Entity(tableName = "pending_app_rule_changes")
data class PendingAppRuleChange(
    @PrimaryKey val packageName: String,
    val isRemoval: Boolean,
    val targetMode: AppRuleMode?,
    val targetLimitMinutes: Int?,
    val requestedAtMillis: Long,
    val effectiveAtMillis: Long,
)

class AppRuleConverters {
    @TypeConverter
    fun fromAppRuleMode(mode: AppRuleMode?): String? = mode?.name

    @TypeConverter
    fun toAppRuleMode(value: String?): AppRuleMode? = value?.let { raw ->
        AppRuleMode.entries.firstOrNull { it.name == raw }
    }
}
