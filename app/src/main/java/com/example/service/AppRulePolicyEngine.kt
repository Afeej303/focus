package com.example.service

import com.example.data.AppRule
import com.example.data.AppRuleMode
import java.util.Calendar
import java.util.TimeZone

enum class UsageEventKind {
    FOREGROUND,
    BACKGROUND,
    SCREEN_OFF,
}

/**
 * Platform-independent representation of a UsageStatsManager event used to compute
 * foreground usage since local midnight in pure unit-testable Kotlin.
 */
data class UsageEventSample(
    val packageName: String,
    val kind: UsageEventKind,
    val timestampMillis: Long,
    val className: String = "",
)

/**
 * Pure policy engine for per-app blocking rules, daily usage limit math, and
 * tightening vs loosening classification (used with Time Lock).
 */
object AppRulePolicyEngine {

    const val MIN_LIMIT_MINUTES: Int = 1
    const val MAX_LIMIT_MINUTES: Int = 24 * 60

    /**
     * Returns local midnight (00:00:00.000) for the calendar day containing [effectiveNowMillis]
     * in the [pinnedTimeZone].
     */
    fun localMidnightMillis(
        effectiveNowMillis: Long,
        pinnedTimeZone: TimeZone,
    ): Long {
        val cal = Calendar.getInstance(pinnedTimeZone).apply {
            timeInMillis = effectiveNowMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    /**
     * Computes foreground time in milliseconds accumulated by [targetPackage] between
     * [midnightMillis] and [effectiveNowMillis] strictly from usage events (never from
     * internal counters).
     */
    fun computeForegroundUsageMillis(
        targetPackage: String,
        events: List<UsageEventSample>,
        midnightMillis: Long,
        effectiveNowMillis: Long,
    ): Long {
        if (effectiveNowMillis <= midnightMillis || targetPackage.isBlank()) return 0L

        val sorted = events
            .asSequence()
            .filter { it.timestampMillis in midnightMillis..effectiveNowMillis }
            .sortedBy { it.timestampMillis }
            .toList()

        var totalMillis = 0L
        var foregroundStart: Long? = null
        var seenAnyTargetEvent = false
        val openActivities = mutableSetOf<String>()

        for (event in sorted) {
            val ts = event.timestampMillis.coerceIn(midnightMillis, effectiveNowMillis)
            if (event.kind == UsageEventKind.SCREEN_OFF) {
                val start = foregroundStart
                if (start != null) {
                    totalMillis += (ts - start).coerceAtLeast(0L)
                    foregroundStart = null
                    openActivities.clear()
                }
                continue
            }

            if (event.packageName != targetPackage) continue

            when (event.kind) {
                UsageEventKind.FOREGROUND -> {
                    seenAnyTargetEvent = true
                    if (event.className.isNotBlank()) {
                        openActivities.add(event.className)
                    }
                    if (foregroundStart == null) {
                        foregroundStart = ts
                    }
                }
                UsageEventKind.BACKGROUND -> {
                    val start = foregroundStart
                    if (start != null) {
                        if (event.className.isNotBlank() && openActivities.isNotEmpty()) {
                            openActivities.remove(event.className)
                        }
                        if (openActivities.isEmpty()) {
                            totalMillis += (ts - start).coerceAtLeast(0L)
                            foregroundStart = null
                        }
                    } else if (!seenAnyTargetEvent) {
                        // App was already in foreground when local midnight occurred
                        totalMillis += (ts - midnightMillis).coerceAtLeast(0L)
                    }
                    seenAnyTargetEvent = true
                }
                UsageEventKind.SCREEN_OFF -> Unit
            }
        }

        // If the app is still in the foreground at effectiveNowMillis, count elapsed active time
        val stillOpenStart = foregroundStart
        if (stillOpenStart != null) {
            totalMillis += (effectiveNowMillis - stillOpenStart).coerceAtLeast(0L)
        }

        return totalMillis.coerceAtLeast(0L)
    }

    fun dailyLimitMillis(limitMinutes: Int): Long =
        limitMinutes.coerceIn(MIN_LIMIT_MINUTES, MAX_LIMIT_MINUTES) * 60_000L

    fun isDailyLimitReached(
        usedTodayMillis: Long,
        limitMinutes: Int,
    ): Boolean = usedTodayMillis >= dailyLimitMillis(limitMinutes)

    fun remainingDailyLimitMillis(
        usedTodayMillis: Long,
        limitMinutes: Int,
    ): Long = (dailyLimitMillis(limitMinutes) - usedTodayMillis).coerceAtLeast(0L)

    /**
     * Classifies a requested rule change from [existing] to [proposed] (where `null` means
     * removing the rule / unrestricted).
     *
     * Loosening (returns `true` — blocked while Time Lock is active):
     * - Removing an existing rule
     * - Switching [AppRuleMode.BLOCKED] to [AppRuleMode.DAILY_LIMIT]
     * - Raising [AppRule.limitMinutes] on a [AppRuleMode.DAILY_LIMIT] rule
     * - Turning off [AppRule.blockWebsite] (`true` -> `false`)
     *
     * Tightening or equal (returns `false` — applies immediately):
     * - Adding a new rule where none existed
     * - Switching [AppRuleMode.DAILY_LIMIT] to [AppRuleMode.BLOCKED]
     * - Lowering [AppRule.limitMinutes] on a [AppRuleMode.DAILY_LIMIT] rule
     * - Turning on [AppRule.blockWebsite] (`false` -> `true`)
     */
    fun isLooseningChange(
        existing: AppRule?,
        proposed: AppRule?,
    ): Boolean {
        if (existing == null) return false
        if (proposed == null) return true

        val modeOrLimitLoosened = when (existing.mode) {
            AppRuleMode.BLOCKED -> proposed.mode == AppRuleMode.DAILY_LIMIT
            AppRuleMode.DAILY_LIMIT -> when (proposed.mode) {
                AppRuleMode.BLOCKED -> false
                AppRuleMode.DAILY_LIMIT -> proposed.limitMinutes > existing.limitMinutes
            }
        }
        val websiteLoosened = existing.blockWebsite && !proposed.blockWebsite
        return modeOrLimitLoosened || websiteLoosened
    }

    /** Adding a custom blocked website domain is always tightening (allowed under Time Lock). */
    fun isBlockedDomainAddLoosening(): Boolean = false

    /** Removing a custom blocked website domain is always loosening (blocked under Time Lock). */
    fun isBlockedDomainRemoveLoosening(): Boolean = true

    /** Turning off "Block installed web apps" is loosening (blocked under Time Lock); turning on is tightening. */
    fun isBlockInstalledWebAppsChangeLoosening(
        currentlyEnabled: Boolean,
        proposedEnabled: Boolean,
    ): Boolean = currentlyEnabled && !proposedEnabled

    fun normalizeRule(
        packageName: String,
        mode: AppRuleMode?,
        limitMinutes: Int?,
        blockWebsite: Boolean = true,
    ): AppRule? {
        if (mode == null) return null
        val cleanLimit = (limitMinutes ?: 30).coerceIn(MIN_LIMIT_MINUTES, MAX_LIMIT_MINUTES)
        return AppRule(
            packageName = packageName,
            mode = mode,
            limitMinutes = if (mode == AppRuleMode.BLOCKED) 0 else cleanLimit,
            blockWebsite = blockWebsite,
        )
    }
}
