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
    val customAllowedApps: Flow<List<CustomAllowedAppEntity>> = dao.getAllCustomAllowedApps()
    val packageRules: Flow<List<AppRule>> = dao.getAllPackageRules()
    val blockedDomains: Flow<List<BlockedDomainEntity>> = dao.getAllBlockedDomains()
    val preferences: Flow<FocusPreferences> = prefsStore.preferencesFlow
    val timeLockState: Flow<com.example.service.TimeLockState> = prefsStore.timeLockFlow
    val manualWindow: Flow<com.example.service.PersistedManualWindow> = prefsStore.manualWindowFlow
    val prayerSettings: Flow<PrayerSettings> = prefsStore.prayerSettingsFlow

    suspend fun saveTimeLockState(state: com.example.service.TimeLockState) {
        prefsStore.saveTimeLockState(state)
    }

    suspend fun saveManualWindow(window: com.example.service.PersistedManualWindow) {
        prefsStore.saveManualWindow(window)
    }

    suspend fun ensurePinnedTimeZoneId(): String = prefsStore.ensurePinnedTimeZoneId()

    suspend fun ensureSeeded() {
        seedMutex.withLock {
            if (dao.getScheduleCount() == 0) {
                dao.insertSchedules(defaultSchedules())
            }
        }
    }

    suspend fun toggleSchedule(
        schedule: FocusScheduleEntity,
        nextOneTimeStartMillis: Long = schedule.oneTimeStartMillis,
    ) {
        dao.updateSchedule(
            schedule.copy(
                isEnabled = !schedule.isEnabled,
                oneTimeStartMillis = nextOneTimeStartMillis,
            ),
        )
    }

    suspend fun disableSchedule(schedule: FocusScheduleEntity) {
        if (!schedule.isEnabled) return
        dao.updateSchedule(schedule.copy(isEnabled = false))
    }

    suspend fun saveSchedule(
        id: Long = 0,
        label: String,
        hour24: Int,
        minute: Int,
        durationMinutes: Int,
        daysMask: String,
        isEnabled: Boolean = true,
        oneTimeStartMillis: Long = 0L,
    ) {
        val cleanLabel = label.trim().ifEmpty { "Focus Session" }
        val cleanDays = daysMask
            .split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 0..6 }
            .distinct()
            .sorted()
            .joinToString(",")
        dao.insertSchedule(
            FocusScheduleEntity(
                id = id,
                label = cleanLabel,
                hour24 = hour24.coerceIn(0, 23),
                minute = minute.coerceIn(0, 59),
                durationMinutes = durationMinutes.coerceIn(1, 1440),
                daysMask = cleanDays,
                isEnabled = isEnabled,
                oneTimeStartMillis = if (cleanDays.isEmpty()) oneTimeStartMillis else 0L,
            ),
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
        val nextMode = com.example.service.TimeLockEngine.nextAppPermissionMode(rule.permissionMode)
        dao.updateAppRule(rule.copy(isPermitted = true, permissionMode = nextMode))
    }

    suspend fun addCustomAllowedApp(
        packageName: String,
        appName: String,
        addedAtMillis: Long,
    ) {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isBlank()) return
        val cleanName = appName.trim().ifBlank { cleanPkg }
        dao.upsertCustomAllowedApp(
            CustomAllowedAppEntity(
                packageName = cleanPkg,
                appName = cleanName,
                addedAtMillis = addedAtMillis,
            ),
        )
    }

    suspend fun removeCustomAllowedApp(packageName: String) {
        dao.deleteCustomAllowedApp(packageName)
    }

    /**
     * Persists a per-app rule change immediately (callers enforce Time Lock before loosening).
     */
    suspend fun applyAppRuleChange(
        packageName: String,
        proposedMode: AppRuleMode?,
        proposedLimitMinutes: Int?,
        blockWebsite: Boolean = true,
    ) {
        val normalized = com.example.service.AppRulePolicyEngine.normalizeRule(
            packageName = packageName,
            mode = proposedMode,
            limitMinutes = proposedLimitMinutes,
            blockWebsite = blockWebsite,
        )
        if (normalized == null) {
            dao.deletePackageRule(packageName)
        } else {
            dao.upsertPackageRule(normalized)
        }
    }

    suspend fun getPackageRule(packageName: String): AppRule? = dao.getPackageRule(packageName)

    suspend fun addBlockedDomain(domain: String) {
        val normalized = com.example.service.WebGuardEngine.normalizeDomainInput(domain) ?: return
        dao.upsertBlockedDomain(BlockedDomainEntity(domain = normalized))
    }

    suspend fun removeBlockedDomain(domain: String) {
        val normalized = com.example.service.WebGuardEngine.normalizeDomainInput(domain) ?: domain.trim().lowercase()
        dao.deleteBlockedDomain(normalized)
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

    suspend fun setAppBlockingEnabled(enabled: Boolean) {
        prefsStore.setAppBlockingEnabled(enabled)
    }

    suspend fun setBlockInstalledWebApps(enabled: Boolean) {
        prefsStore.setBlockInstalledWebApps(enabled)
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
