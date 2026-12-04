package com.example.data

import com.example.prayer.PrayerAsrMadhab
import com.example.prayer.PrayerCalcMethod
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class FocusRepository(
    private val dao: FocusDao,
    private val prefsStore: FocusPreferencesStore,
) {
    private val seedMutex = Mutex()

    val schedules: Flow<List<FocusScheduleEntity>> = dao.getAllSchedules()
    val allAppRules: Flow<List<AllowedAppRuleEntity>> = dao.getAllAppRules()
    val permittedAppRules: Flow<List<AllowedAppRuleEntity>> = dao.getPermittedAppRules()
    val packageRules: Flow<List<AppRule>> = dao.getAllPackageRules()
    val pendingAppRuleChanges: Flow<List<PendingAppRuleChange>> = dao.getAllPendingAppRuleChanges()
    val preferences: Flow<FocusPreferences> = prefsStore.preferencesFlow
    val manualWindow: Flow<com.example.service.PersistedManualWindow> = prefsStore.manualWindowFlow
    val prayerSettings: Flow<PrayerSettings> = prefsStore.prayerSettingsFlow

    suspend fun saveManualWindow(window: com.example.service.PersistedManualWindow) {
        prefsStore.saveManualWindow(window)
    }

    suspend fun ensurePinnedTimeZoneId(): String = prefsStore.ensurePinnedTimeZoneId()

    suspend fun ensureSeeded() {
        seedMutex.withLock {
            if (dao.getScheduleCount() == 0) {
                dao.insertSchedules(defaultSchedules())
            }
            if (dao.getAppRuleCount() == 0) {
                dao.insertAppRules(defaultAppRules())
            }
        }
    }

    suspend fun toggleSchedule(schedule: FocusScheduleEntity) {
        dao.updateSchedule(schedule.copy(isEnabled = !schedule.isEnabled))
    }

    suspend fun saveSchedule(
        id: Long = 0,
        label: String,
        hour24: Int,
        minute: Int,
        durationMinutes: Int,
        daysMask: String,
        isEnabled: Boolean = true,
    ) {
        val cleanLabel = label.trim().ifEmpty { "Focus Session" }
        val cleanDays = daysMask.ifBlank { "0,1,2,3,4" }
        dao.insertSchedule(
            FocusScheduleEntity(
                id = id,
                label = cleanLabel,
                hour24 = hour24.coerceIn(0, 23),
                minute = minute.coerceIn(0, 59),
                durationMinutes = durationMinutes.coerceIn(1, 1440),
                daysMask = cleanDays,
                isEnabled = isEnabled,
            )
        )
    }

    suspend fun deleteSchedule(id: Long) {
        dao.deleteScheduleById(id)
    }

    suspend fun toggleAppPermitted(rule: AllowedAppRuleEntity) {
        val nextPermitted = !rule.isPermitted
        val nextMode = if (nextPermitted && rule.permissionMode == "Blocked") {
            defaultModeForIconKey(rule.iconKey)
        } else if (!nextPermitted) {
            "Blocked"
        } else {
            rule.permissionMode
        }
        dao.updateAppRule(rule.copy(isPermitted = nextPermitted, permissionMode = nextMode))
    }

    suspend fun cycleAppPermissionMode(rule: AllowedAppRuleEntity) {
        val modes = listOf("Unrestricted", "Background play", "View only", "Starred contacts")
        val currentIdx = modes.indexOf(rule.permissionMode)
        val nextMode = modes[(currentIdx + 1) % modes.size]
        dao.updateAppRule(rule.copy(isPermitted = true, permissionMode = nextMode))
    }

    /**
     * Applies any due 24-hour loosening changes first, then evaluates whether the requested
     * change for [packageName] is tightening (applied immediately) or loosening (stored as a
     * pending change effective after 24 hours).
     */
    suspend fun requestAppRuleChange(
        packageName: String,
        proposedMode: AppRuleMode?,
        proposedLimitMinutes: Int?,
        effectiveNowMillis: Long,
    ): com.example.service.AppRuleChangeResolution {
        applyDuePendingAppRuleChanges(effectiveNowMillis)
        val existing = dao.getPackageRule(packageName)
        val resolution = com.example.service.AppRulePolicyEngine.resolveRuleChange(
            packageName = packageName,
            existing = existing,
            proposedMode = proposedMode,
            proposedLimitMinutes = proposedLimitMinutes,
            effectiveNowMillis = effectiveNowMillis,
        )
        when (resolution) {
            is com.example.service.AppRuleChangeResolution.ApplyImmediately -> {
                if (resolution.updatedRule == null) {
                    dao.deletePackageRule(packageName)
                } else {
                    dao.upsertPackageRule(resolution.updatedRule)
                }
                if (resolution.cancelPendingForPackage) {
                    dao.deletePendingAppRuleChange(packageName)
                }
            }
            is com.example.service.AppRuleChangeResolution.SchedulePendingLoosening -> {
                dao.upsertPendingAppRuleChange(resolution.pendingChange)
            }
        }
        return resolution
    }

    /** Canceling a pending loosening keeps the stricter current rule active immediately. */
    suspend fun cancelPendingAppRuleChange(packageName: String) {
        dao.deletePendingAppRuleChange(packageName)
    }

    /** Applies any pending loosening changes whose effective timestamp has elapsed. */
    suspend fun applyDuePendingAppRuleChanges(effectiveNowMillis: Long): Boolean {
        val pending = dao.getAllPendingAppRuleChangesOnce()
        if (pending.isEmpty()) return false
        val currentRules = dao.getAllPackageRulesOnce()
        val result = com.example.service.AppRulePolicyEngine.applyDuePendingChanges(
            currentRules = currentRules,
            pendingChanges = pending,
            effectiveNowMillis = effectiveNowMillis,
        )
        if (result.appliedChanges.isEmpty()) return false
        for (applied in result.appliedChanges) {
            if (applied.isRemoval || applied.targetMode == null) {
                dao.deletePackageRule(applied.packageName)
            } else {
                val limit = (applied.targetLimitMinutes ?: 30).coerceIn(
                    com.example.service.AppRulePolicyEngine.MIN_LIMIT_MINUTES,
                    com.example.service.AppRulePolicyEngine.MAX_LIMIT_MINUTES,
                )
                dao.upsertPackageRule(
                    AppRule(
                        packageName = applied.packageName,
                        mode = applied.targetMode,
                        limitMinutes = if (applied.targetMode == AppRuleMode.BLOCKED) 0 else limit,
                    ),
                )
            }
            dao.deletePendingAppRuleChange(applied.packageName)
        }
        return true
    }

    suspend fun setCustomDuration(minutes: Int) {
        prefsStore.setCustomDurationMinutes(minutes)
    }

    suspend fun setBlockNotifications(enabled: Boolean) {
        prefsStore.setBlockNotifications(enabled)
    }

    suspend fun setDimLockScreen(enabled: Boolean) {
        prefsStore.setDimLockScreen(enabled)
    }

    suspend fun setAutoStartSchedules(enabled: Boolean) {
        prefsStore.setAutoStartSchedules(enabled)
    }

    suspend fun setAntiBypassGuardEnabled(enabled: Boolean) {
        prefsStore.setAntiBypassGuardEnabled(enabled)
    }

    suspend fun startSession(
        title: String,
        durationMinutes: Int,
        untilLabel: String,
    ) {
        val totalSeconds = durationMinutes * 60
        prefsStore.setActiveSession(
            title = title,
            maxSeconds = totalSeconds,
            remainingSeconds = totalSeconds,
            untilLabel = untilLabel,
        )
    }

    suspend fun saveRemainingSeconds(remainingSeconds: Int) {
        prefsStore.setRemainingSeconds(remainingSeconds)
    }

    suspend fun saveFocusNotes(notes: String) {
        prefsStore.setFocusNotesText(notes)
    }

    suspend fun setPrayerFocusEnabled(enabled: Boolean) {
        prefsStore.setPrayerFocusEnabled(enabled)
    }

    suspend fun setPrayerLocation(
        locationName: String,
        latitude: Double,
        longitude: Double,
        suggestedMethod: PrayerCalcMethod? = null,
    ) {
        prefsStore.setPrayerLocation(
            locationName = locationName,
            latitude = latitude,
            longitude = longitude,
            suggestedMethod = suggestedMethod,
        )
    }

    suspend fun setPrayerCalcMethod(method: PrayerCalcMethod) {
        prefsStore.setPrayerCalcMethod(method)
    }

    suspend fun setPrayerAsrMadhab(madhab: PrayerAsrMadhab) {
        prefsStore.setPrayerAsrMadhab(madhab)
    }

    suspend fun setPrayerOffsetMinutes(offsetMinutes: Int) {
        prefsStore.setPrayerOffsetMinutes(offsetMinutes)
    }

    suspend fun setJumuahDurationMinutes(minutes: Int) {
        prefsStore.setJumuahDurationMinutes(minutes)
    }

    suspend fun setIndividualPrayerEnabled(prayer: PrayerName, enabled: Boolean) {
        prefsStore.setIndividualPrayerEnabled(prayer, enabled)
    }

    suspend fun setIndividualPrayerDuration(prayer: PrayerName, minutes: Int) {
        prefsStore.setIndividualPrayerDuration(prayer, minutes)
    }

    companion object {
        fun defaultSchedules(): List<FocusScheduleEntity> = listOf(
            FocusScheduleEntity(
                label = "Morning Deep Work",
                hour24 = 8,
                minute = 30,
                durationMinutes = 90,
                daysMask = "0,1,2,3,4",
                isEnabled = true,
            ),
            FocusScheduleEntity(
                label = "Afternoon Sprint",
                hour24 = 13,
                minute = 30,
                durationMinutes = 45,
                daysMask = "0,2,4",
                isEnabled = true,
            ),
            FocusScheduleEntity(
                label = "Evening Reading",
                hour24 = 19,
                minute = 0,
                durationMinutes = 30,
                daysMask = "0,1,2,3,4,5,6",
                isEnabled = false,
            ),
        )

        fun defaultAppRules(): List<AllowedAppRuleEntity> = listOf(
            AllowedAppRuleEntity(
                appName = "Notes",
                permissionMode = "Unrestricted",
                iconKey = "notes",
                isPermitted = true,
                isHighlighted = true,
                sortOrder = 0,
            ),
            AllowedAppRuleEntity(
                appName = "Ambient Audio",
                permissionMode = "Background play",
                iconKey = "audio",
                isPermitted = true,
                isHighlighted = false,
                sortOrder = 1,
            ),
            AllowedAppRuleEntity(
                appName = "Calendar",
                permissionMode = "View only",
                iconKey = "calendar",
                isPermitted = true,
                isHighlighted = false,
                sortOrder = 2,
            ),
            AllowedAppRuleEntity(
                appName = "Phone",
                permissionMode = "Starred contacts",
                iconKey = "phone",
                isPermitted = true,
                isHighlighted = false,
                sortOrder = 3,
            ),
            AllowedAppRuleEntity(
                appName = "Messages",
                permissionMode = "Blocked",
                iconKey = "messages",
                isPermitted = false,
                isHighlighted = false,
                sortOrder = 4,
            ),
            AllowedAppRuleEntity(
                appName = "Maps",
                permissionMode = "Blocked",
                iconKey = "maps",
                isPermitted = false,
                isHighlighted = false,
                sortOrder = 5,
            ),
            AllowedAppRuleEntity(
                appName = "Camera",
                permissionMode = "Blocked",
                iconKey = "camera",
                isPermitted = false,
                isHighlighted = false,
                sortOrder = 6,
            ),
        )

        private fun defaultModeForIconKey(iconKey: String): String = when (iconKey) {
            "notes" -> "Unrestricted"
            "audio" -> "Background play"
            "calendar" -> "View only"
            "phone" -> "Starred contacts"
            "messages" -> "Urgent contacts"
            "maps" -> "Navigation only"
            else -> "Unrestricted"
        }
    }
}
