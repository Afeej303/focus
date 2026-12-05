package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.prayer.PrayerAsrMadhab
import com.example.prayer.PrayerCalcMethod
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import com.example.service.FocusWindowEngine
import com.example.service.PersistedManualWindow
import com.example.service.SettingsProtection
import com.example.service.TimeLockEngine
import com.example.service.TimeLockMode
import com.example.service.TimeLockState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.TimeZone

private val Context.focusDataStore: DataStore<Preferences> by preferencesDataStore(name = "vesper_focus_prefs")

data class FocusPreferences(
    val customDurationMinutes: Int = 45,
    val blockNotifications: Boolean = true,
    val dimLockScreen: Boolean = true,
    val autoStartSchedules: Boolean = true,
    val appBlockingEnabled: Boolean = true,
    val blockInstalledWebApps: Boolean = true,
    val pinnedTimeZoneId: String = "",
    val activeSessionTitle: String = "Deep Work",
    val activeSessionMaxSeconds: Int = 45 * 60,
    val activeSessionRemainingSeconds: Int = 45 * 60,
    val activeSessionUntilLabel: String = "",
    val focusNotesText: String = "",
)

class FocusPreferencesStore(private val context: Context) {
    private object Keys {
        val CUSTOM_DURATION_MINUTES = intPreferencesKey("custom_duration_minutes")
        val BLOCK_NOTIFICATIONS = booleanPreferencesKey("block_notifications")
        val DIM_LOCK_SCREEN = booleanPreferencesKey("dim_lock_screen")
        val AUTO_START_SCHEDULES = booleanPreferencesKey("auto_start_schedules")
        val APP_BLOCKING_ENABLED = booleanPreferencesKey("app_blocking_enabled")
        val BLOCK_INSTALLED_WEB_APPS = booleanPreferencesKey("block_installed_web_apps")
        val PINNED_TIMEZONE_ID = stringPreferencesKey("pinned_timezone_id")
        val ACTIVE_SESSION_TITLE = stringPreferencesKey("active_session_title")
        val ACTIVE_SESSION_MAX_SECONDS = intPreferencesKey("active_session_max_seconds")
        val ACTIVE_SESSION_REMAINING_SECONDS = intPreferencesKey("active_session_remaining_seconds")
        val ACTIVE_SESSION_UNTIL_LABEL = stringPreferencesKey("active_session_until_label")
        val FOCUS_NOTES_TEXT = stringPreferencesKey("focus_notes_text")

        // Persisted stateless focus window & always-on monotonic clock-tamper anchor
        val MANUAL_WINDOW_TITLE = stringPreferencesKey("manual_window_title")
        val MANUAL_WINDOW_START_MILLIS = longPreferencesKey("manual_window_start_millis")
        val MANUAL_WINDOW_END_MILLIS = longPreferencesKey("manual_window_end_millis")
        val CLOCK_ANCHOR_WALL_MILLIS = longPreferencesKey("clock_anchor_wall_millis")
        val CLOCK_ANCHOR_ELAPSED_MILLIS = longPreferencesKey("clock_anchor_elapsed_millis")
        val CLOCK_ANCHOR_BOOT_COUNT = intPreferencesKey("clock_anchor_boot_count")
        val DISMISSED_UNTIL_MILLIS = longPreferencesKey("dismissed_until_millis")

        // Islamic Prayer Focus settings
        val PRAYER_ENABLED = booleanPreferencesKey("prayer_focus_enabled")
        val PRAYER_LOCATION_NAME = stringPreferencesKey("prayer_location_name")
        val PRAYER_LATITUDE = doublePreferencesKey("prayer_latitude")
        val PRAYER_LONGITUDE = doublePreferencesKey("prayer_longitude")
        val PRAYER_CALC_METHOD = stringPreferencesKey("prayer_calc_method")
        val PRAYER_ASR_MADHAB = stringPreferencesKey("prayer_asr_madhab")
        val PRAYER_OFFSET_MINUTES = intPreferencesKey("prayer_offset_minutes")
        val PRAYER_FAJR_ENABLED = booleanPreferencesKey("prayer_fajr_enabled")
        val PRAYER_FAJR_DURATION = intPreferencesKey("prayer_fajr_duration")
        val PRAYER_DHUHR_ENABLED = booleanPreferencesKey("prayer_dhuhr_enabled")
        val PRAYER_DHUHR_DURATION = intPreferencesKey("prayer_dhuhr_duration")
        val PRAYER_ASR_ENABLED = booleanPreferencesKey("prayer_asr_enabled")
        val PRAYER_ASR_DURATION = intPreferencesKey("prayer_asr_duration")
        val PRAYER_MAGHRIB_ENABLED = booleanPreferencesKey("prayer_maghrib_enabled")
        val PRAYER_MAGHRIB_DURATION = intPreferencesKey("prayer_maghrib_duration")
        val PRAYER_ISHA_ENABLED = booleanPreferencesKey("prayer_isha_enabled")
        val PRAYER_ISHA_DURATION = intPreferencesKey("prayer_isha_duration")
        val PRAYER_JUMUAH_DURATION = intPreferencesKey("prayer_jumuah_duration")

        // Opt-in Time Lock (1–90 days)
        val TIME_LOCK_MODE = stringPreferencesKey("time_lock_mode")
        val TIME_LOCK_UNTIL_MILLIS = longPreferencesKey("time_lock_until_millis")
        val TIME_LOCK_HASH_HEX = stringPreferencesKey("time_lock_hash_hex")
        val TIME_LOCK_SALT_HEX = stringPreferencesKey("time_lock_salt_hex")
        val TIME_LOCK_ITERATIONS = intPreferencesKey("time_lock_iterations")
        val TIME_LOCK_FAILED_ATTEMPTS = intPreferencesKey("time_lock_failed_attempts")
        val TIME_LOCK_LOCKOUT_UNTIL_MILLIS = longPreferencesKey("time_lock_lockout_until_millis")
        val TIME_LOCK_SETTINGS_PROTECTION = stringPreferencesKey("time_lock_settings_protection")
    }

    companion object {
        internal fun readTimeLockState(prefs: Preferences): TimeLockState = TimeLockState(
            mode = TimeLockMode.fromNameOrDefault(prefs[Keys.TIME_LOCK_MODE]),
            lockedUntilMillis = prefs[Keys.TIME_LOCK_UNTIL_MILLIS] ?: 0L,
            passwordHashHex = prefs[Keys.TIME_LOCK_HASH_HEX].orEmpty(),
            passwordSaltHex = prefs[Keys.TIME_LOCK_SALT_HEX].orEmpty(),
            passwordIterations = prefs[Keys.TIME_LOCK_ITERATIONS] ?: TimeLockEngine.DEFAULT_PBKDF2_ITERATIONS,
            failedAttempts = prefs[Keys.TIME_LOCK_FAILED_ATTEMPTS] ?: 0,
            lockoutUntilMillis = prefs[Keys.TIME_LOCK_LOCKOUT_UNTIL_MILLIS] ?: 0L,
            settingsProtection = SettingsProtection.fromNameOrDefault(prefs[Keys.TIME_LOCK_SETTINGS_PROTECTION]),
        )

        internal fun writeTimeLockState(prefs: MutablePreferences, state: TimeLockState) {
            prefs[Keys.TIME_LOCK_MODE] = state.mode.name
            prefs[Keys.TIME_LOCK_UNTIL_MILLIS] = state.lockedUntilMillis
            prefs[Keys.TIME_LOCK_HASH_HEX] = state.passwordHashHex
            prefs[Keys.TIME_LOCK_SALT_HEX] = state.passwordSaltHex
            prefs[Keys.TIME_LOCK_ITERATIONS] = state.passwordIterations
            prefs[Keys.TIME_LOCK_FAILED_ATTEMPTS] = state.failedAttempts
            prefs[Keys.TIME_LOCK_LOCKOUT_UNTIL_MILLIS] = state.lockoutUntilMillis
            prefs[Keys.TIME_LOCK_SETTINGS_PROTECTION] = state.settingsProtection.name
        }
    }

    val preferencesFlow: Flow<FocusPreferences> = context.focusDataStore.data.map { prefs ->
        FocusPreferences(
            customDurationMinutes = (prefs[Keys.CUSTOM_DURATION_MINUTES] ?: 45)
                .coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES),
            blockNotifications = prefs[Keys.BLOCK_NOTIFICATIONS] ?: true,
            dimLockScreen = prefs[Keys.DIM_LOCK_SCREEN] ?: true,
            autoStartSchedules = prefs[Keys.AUTO_START_SCHEDULES] ?: true,
            appBlockingEnabled = prefs[Keys.APP_BLOCKING_ENABLED] ?: true,
            blockInstalledWebApps = prefs[Keys.BLOCK_INSTALLED_WEB_APPS] ?: true,
            pinnedTimeZoneId = prefs[Keys.PINNED_TIMEZONE_ID].orEmpty(),
            activeSessionTitle = prefs[Keys.ACTIVE_SESSION_TITLE] ?: "Deep Work",
            activeSessionMaxSeconds = prefs[Keys.ACTIVE_SESSION_MAX_SECONDS] ?: (45 * 60),
            activeSessionRemainingSeconds = prefs[Keys.ACTIVE_SESSION_REMAINING_SECONDS] ?: (45 * 60),
            activeSessionUntilLabel = prefs[Keys.ACTIVE_SESSION_UNTIL_LABEL] ?: "",
            focusNotesText = prefs[Keys.FOCUS_NOTES_TEXT] ?: "",
        )
    }

    val timeLockFlow: Flow<TimeLockState> = context.focusDataStore.data.map { prefs ->
        readTimeLockState(prefs)
    }

    val manualWindowFlow: Flow<PersistedManualWindow> = context.focusDataStore.data.map { prefs ->
        PersistedManualWindow(
            title = prefs[Keys.MANUAL_WINDOW_TITLE] ?: "Deep Work",
            startTimeMillis = prefs[Keys.MANUAL_WINDOW_START_MILLIS] ?: 0L,
            endTimeMillis = prefs[Keys.MANUAL_WINDOW_END_MILLIS] ?: 0L,
            clockAnchorWallMillis = prefs[Keys.CLOCK_ANCHOR_WALL_MILLIS] ?: 0L,
            clockAnchorElapsedMillis = prefs[Keys.CLOCK_ANCHOR_ELAPSED_MILLIS] ?: -1L,
            clockAnchorBootCount = prefs[Keys.CLOCK_ANCHOR_BOOT_COUNT] ?: -1,
            dismissedUntilMillis = prefs[Keys.DISMISSED_UNTIL_MILLIS] ?: 0L,
        )
    }

    val prayerSettingsFlow: Flow<PrayerSettings> = context.focusDataStore.data.map { prefs ->
        PrayerSettings(
            enabled = prefs[Keys.PRAYER_ENABLED] ?: false,
            locationName = prefs[Keys.PRAYER_LOCATION_NAME] ?: "Makkah, Saudi Arabia",
            latitude = prefs[Keys.PRAYER_LATITUDE] ?: 21.4225,
            longitude = prefs[Keys.PRAYER_LONGITUDE] ?: 39.8262,
            calcMethod = PrayerCalcMethod.fromNameOrDefault(prefs[Keys.PRAYER_CALC_METHOD] ?: PrayerCalcMethod.UMM_AL_QURA.name),
            asrMadhab = PrayerAsrMadhab.fromNameOrDefault(prefs[Keys.PRAYER_ASR_MADHAB]),
            offsetMinutes = (prefs[Keys.PRAYER_OFFSET_MINUTES] ?: 0).coerceIn(-15, 15),
            fajrEnabled = prefs[Keys.PRAYER_FAJR_ENABLED] ?: true,
            fajrDurationMinutes = (prefs[Keys.PRAYER_FAJR_DURATION] ?: 15).coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES),
            dhuhrEnabled = prefs[Keys.PRAYER_DHUHR_ENABLED] ?: true,
            dhuhrDurationMinutes = (prefs[Keys.PRAYER_DHUHR_DURATION] ?: 15).coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES),
            asrEnabled = prefs[Keys.PRAYER_ASR_ENABLED] ?: true,
            asrDurationMinutes = (prefs[Keys.PRAYER_ASR_DURATION] ?: 15).coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES),
            maghribEnabled = prefs[Keys.PRAYER_MAGHRIB_ENABLED] ?: true,
            maghribDurationMinutes = (prefs[Keys.PRAYER_MAGHRIB_DURATION] ?: 15).coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES),
            ishaEnabled = prefs[Keys.PRAYER_ISHA_ENABLED] ?: true,
            ishaDurationMinutes = (prefs[Keys.PRAYER_ISHA_DURATION] ?: 15).coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES),
            jumuahDurationMinutes = (prefs[Keys.PRAYER_JUMUAH_DURATION] ?: 45).coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES),
        )
    }

    /**
     * Ensures a pinned timezone ID is persisted on first run so subsequent device timezone
     * changes never shift scheduled or prayer windows. Returns the pinned timezone ID.
     */
    suspend fun ensurePinnedTimeZoneId(defaultZoneId: String = TimeZone.getDefault().id): String {
        var resolved = defaultZoneId
        context.focusDataStore.edit { prefs ->
            val existing = prefs[Keys.PINNED_TIMEZONE_ID]
            if (existing.isNullOrBlank()) {
                prefs[Keys.PINNED_TIMEZONE_ID] = defaultZoneId
                resolved = defaultZoneId
            } else {
                resolved = existing
            }
        }
        return resolved
    }

    suspend fun saveManualWindow(window: PersistedManualWindow) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.MANUAL_WINDOW_TITLE] = window.title
            prefs[Keys.MANUAL_WINDOW_START_MILLIS] = window.startTimeMillis
            prefs[Keys.MANUAL_WINDOW_END_MILLIS] = window.endTimeMillis
            prefs[Keys.CLOCK_ANCHOR_WALL_MILLIS] = window.clockAnchorWallMillis
            prefs[Keys.CLOCK_ANCHOR_ELAPSED_MILLIS] = window.clockAnchorElapsedMillis
            prefs[Keys.CLOCK_ANCHOR_BOOT_COUNT] = window.clockAnchorBootCount
            prefs[Keys.DISMISSED_UNTIL_MILLIS] = window.dismissedUntilMillis
        }
    }

    suspend fun setCustomDurationMinutes(minutes: Int) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.CUSTOM_DURATION_MINUTES] = minutes.coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES)
        }
    }

    suspend fun setBlockNotifications(enabled: Boolean) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.BLOCK_NOTIFICATIONS] = enabled
        }
    }

    suspend fun setDimLockScreen(enabled: Boolean) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.DIM_LOCK_SCREEN] = enabled
        }
    }

    suspend fun setAutoStartSchedules(enabled: Boolean) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.AUTO_START_SCHEDULES] = enabled
        }
    }

    suspend fun setAppBlockingEnabled(enabled: Boolean) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.APP_BLOCKING_ENABLED] = enabled
        }
    }

    suspend fun setBlockInstalledWebApps(enabled: Boolean) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.BLOCK_INSTALLED_WEB_APPS] = enabled
        }
    }

    suspend fun saveTimeLockState(state: TimeLockState) {
        context.focusDataStore.edit { prefs ->
            writeTimeLockState(prefs, state)
        }
    }

    suspend fun setActiveSession(
        title: String,
        maxSeconds: Int,
        remainingSeconds: Int,
        untilLabel: String,
    ) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_SESSION_TITLE] = title
            prefs[Keys.ACTIVE_SESSION_MAX_SECONDS] = maxSeconds
            prefs[Keys.ACTIVE_SESSION_REMAINING_SECONDS] = remainingSeconds
            prefs[Keys.ACTIVE_SESSION_UNTIL_LABEL] = untilLabel
        }
    }

    suspend fun setRemainingSeconds(remainingSeconds: Int) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_SESSION_REMAINING_SECONDS] = remainingSeconds
        }
    }

    suspend fun setFocusNotesText(notes: String) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.FOCUS_NOTES_TEXT] = notes
        }
    }

    suspend fun setPrayerFocusEnabled(enabled: Boolean) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.PRAYER_ENABLED] = enabled
        }
    }

    suspend fun setPrayerLocation(
        locationName: String,
        latitude: Double,
        longitude: Double,
        suggestedMethod: PrayerCalcMethod? = null,
    ) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.PRAYER_LOCATION_NAME] = locationName
            prefs[Keys.PRAYER_LATITUDE] = latitude
            prefs[Keys.PRAYER_LONGITUDE] = longitude
            if (suggestedMethod != null) {
                prefs[Keys.PRAYER_CALC_METHOD] = suggestedMethod.name
            }
        }
    }

    suspend fun setPrayerCalcMethod(method: PrayerCalcMethod) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.PRAYER_CALC_METHOD] = method.name
        }
    }

    suspend fun setPrayerAsrMadhab(madhab: PrayerAsrMadhab) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.PRAYER_ASR_MADHAB] = madhab.name
        }
    }

    suspend fun setPrayerOffsetMinutes(offsetMinutes: Int) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.PRAYER_OFFSET_MINUTES] = offsetMinutes.coerceIn(-15, 15)
        }
    }

    suspend fun setJumuahDurationMinutes(minutes: Int) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.PRAYER_JUMUAH_DURATION] = minutes.coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES)
        }
    }

    suspend fun setIndividualPrayerEnabled(prayer: PrayerName, enabled: Boolean) {
        context.focusDataStore.edit { prefs ->
            val key = when (prayer) {
                PrayerName.FAJR -> Keys.PRAYER_FAJR_ENABLED
                PrayerName.DHUHR -> Keys.PRAYER_DHUHR_ENABLED
                PrayerName.ASR -> Keys.PRAYER_ASR_ENABLED
                PrayerName.MAGHRIB -> Keys.PRAYER_MAGHRIB_ENABLED
                PrayerName.ISHA -> Keys.PRAYER_ISHA_ENABLED
            }
            prefs[key] = enabled
        }
    }

    suspend fun setIndividualPrayerDuration(prayer: PrayerName, minutes: Int) {
        context.focusDataStore.edit { prefs ->
            val key = when (prayer) {
                PrayerName.FAJR -> Keys.PRAYER_FAJR_DURATION
                PrayerName.DHUHR -> Keys.PRAYER_DHUHR_DURATION
                PrayerName.ASR -> Keys.PRAYER_ASR_DURATION
                PrayerName.MAGHRIB -> Keys.PRAYER_MAGHRIB_DURATION
                PrayerName.ISHA -> Keys.PRAYER_ISHA_DURATION
            }
            prefs[key] = minutes.coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES)
        }
    }
}
