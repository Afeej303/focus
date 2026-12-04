package com.example.service

import com.example.data.AppRule
import com.example.data.AppRuleMode
import com.example.data.PendingAppRuleChange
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

sealed class AppRuleChangeResolution {
    data class ApplyImmediately(
        val updatedRule: AppRule?,
        val cancelPendingForPackage: Boolean = true,
    ) : AppRuleChangeResolution()

    data class SchedulePendingLoosening(
        val pendingChange: PendingAppRuleChange,
    ) : AppRuleChangeResolution()
}

data class DuePendingApplyResult(
    val rules: List<AppRule>,
    val remainingPending: List<PendingAppRuleChange>,
    val appliedChanges: List<PendingAppRuleChange>,
)

/**
 * Pure policy engine for per-app blocking rules, daily usage limit math, and
 * 24-hour loosening delay enforcement.
 */
object AppRulePolicyEngine {

    /** All loosening changes wait 24 hours before taking effect. */
    const val LOOSENING_DELAY_MILLIS: Long = 24L * 60L * 60L * 1_000L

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
     *
     * Handles:
     * - Multiple open/close sessions during the day
     * - An app currently open in the foreground (accumulates up to [effectiveNowMillis])
     * - An app already open across local midnight (first event since midnight is BACKGROUND)
     * - Multi-activity transitions within the same package (via [UsageEventSample.className])
     * - Screen off / shutdown events terminating an open foreground interval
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
     * Loosening (returns `true`):
     * - Removing an existing rule
     * - Switching [AppRuleMode.BLOCKED] to [AppRuleMode.DAILY_LIMIT]
     * - Raising [AppRule.limitMinutes] on a [AppRuleMode.DAILY_LIMIT] rule
     *
     * Tightening or equal (returns `false`):
     * - Adding a new rule where none existed
     * - Switching [AppRuleMode.DAILY_LIMIT] to [AppRuleMode.BLOCKED]
     * - Lowering [AppRule.limitMinutes] on a [AppRuleMode.DAILY_LIMIT] rule
     */
    fun isLooseningChange(
        existing: AppRule?,
        proposed: AppRule?,
    ): Boolean {
        if (existing == null) return false
        if (proposed == null) return true

        return when (existing.mode) {
            AppRuleMode.BLOCKED -> proposed.mode == AppRuleMode.DAILY_LIMIT
            AppRuleMode.DAILY_LIMIT -> when (proposed.mode) {
                AppRuleMode.BLOCKED -> false
                AppRuleMode.DAILY_LIMIT -> proposed.limitMinutes > existing.limitMinutes
            }
        }
    }

    /**
     * Resolves a user's requested rule edit using the anchor-corrected [effectiveNowMillis].
     * Tightening applies immediately; loosening produces a [PendingAppRuleChange] effective
     * after [delayMillis] (24 hours by default).
     */
    fun resolveRuleChange(
        packageName: String,
        existing: AppRule?,
        proposedMode: AppRuleMode?,
        proposedLimitMinutes: Int?,
        effectiveNowMillis: Long,
        delayMillis: Long = LOOSENING_DELAY_MILLIS,
    ): AppRuleChangeResolution {
        val normalizedProposed = proposedMode?.let { mode ->
            val cleanLimit = (proposedLimitMinutes ?: 30).coerceIn(MIN_LIMIT_MINUTES, MAX_LIMIT_MINUTES)
            AppRule(
                packageName = packageName,
                mode = mode,
                limitMinutes = if (mode == AppRuleMode.BLOCKED) 0 else cleanLimit,
            )
        }

        if (isLooseningChange(existing, normalizedProposed)) {
            return AppRuleChangeResolution.SchedulePendingLoosening(
                PendingAppRuleChange(
                    packageName = packageName,
                    isRemoval = normalizedProposed == null,
                    targetMode = normalizedProposed?.mode,
                    targetLimitMinutes = normalizedProposed?.limitMinutes,
                    requestedAtMillis = effectiveNowMillis,
                    effectiveAtMillis = effectiveNowMillis + delayMillis,
                ),
            )
        }

        return AppRuleChangeResolution.ApplyImmediately(
            updatedRule = normalizedProposed,
            cancelPendingForPackage = true,
        )
    }

    /**
     * Applies all [pendingChanges] whose [PendingAppRuleChange.effectiveAtMillis] has been
     * reached according to the anchor-corrected [effectiveNowMillis].
     */
    fun applyDuePendingChanges(
        currentRules: List<AppRule>,
        pendingChanges: List<PendingAppRuleChange>,
        effectiveNowMillis: Long,
    ): DuePendingApplyResult {
        if (pendingChanges.isEmpty()) {
            return DuePendingApplyResult(
                rules = currentRules,
                remainingPending = emptyList(),
                appliedChanges = emptyList(),
            )
        }

        val ruleMap = currentRules.associateBy { it.packageName }.toMutableMap()
        val remaining = mutableListOf<PendingAppRuleChange>()
        val applied = mutableListOf<PendingAppRuleChange>()

        for (change in pendingChanges) {
            if (effectiveNowMillis >= change.effectiveAtMillis) {
                if (change.isRemoval || change.targetMode == null) {
                    ruleMap.remove(change.packageName)
                } else {
                    val limit = (change.targetLimitMinutes ?: 30)
                        .coerceIn(MIN_LIMIT_MINUTES, MAX_LIMIT_MINUTES)
                    ruleMap[change.packageName] = AppRule(
                        packageName = change.packageName,
                        mode = change.targetMode,
                        limitMinutes = if (change.targetMode == AppRuleMode.BLOCKED) 0 else limit,
                    )
                }
                applied.add(change)
            } else {
                remaining.add(change)
            }
        }

        return DuePendingApplyResult(
            rules = ruleMap.values.sortedBy { it.packageName },
            remainingPending = remaining.sortedBy { it.effectiveAtMillis },
            appliedChanges = applied,
        )
    }
}
