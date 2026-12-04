package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.prayer.PrayerAsrMadhab
import com.example.prayer.PrayerCalcMethod
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.focusDataStore: DataStore<Preferences> by preferencesDataStore(name = "vesper_focus_prefs")

data class FocusPreferences(
    val customDurationMinutes: Int = 45,
    val blockNotifications: Boolean = true,
    val dimLockScreen: Boolean = true,
    val autoStartSchedules: Boolean = true,
    val antiBypassGuardEnabled: Boolean = true,
    val activeSessionTitle: String = "Deep Work",
    val activeSessionMaxSeconds: Int = 45 * 60,
    val activeSessionRemainingSeconds: Int = 23 * 60 + 40,
    val activeSessionUntilLabel: String = "Until 09:00 AM",
    val focusNotesText: String = "",
)

class FocusPreferencesStore(private val context: Context) {
    private object Keys {
        val CUSTOM_DURATION_MINUTES = intPreferencesKey("custom_duration_minutes")
        val BLOCK_NOTIFICATIONS = booleanPreferencesKey("block_notifications")
        val DIM_LOCK_SCREEN = booleanPreferencesKey("dim_lock_screen")
        val AUTO_START_SCHEDULES = booleanPreferencesKey("auto_start_schedules")
        val ANTI_BYPASS_GUARD_ENABLED = booleanPreferencesKey("anti_bypass_guard_enabled")
        val ACTIVE_SESSION_TITLE = stringPreferencesKey("active_session_title")
        val ACTIVE_SESSION_MAX_SECONDS = intPreferencesKey("active_session_max_seconds")
        val ACTIVE_SESSION_REMAINING_SECONDS = intPreferencesKey("active_session_remaining_seconds")
        val ACTIVE_SESSION_UNTIL_LABEL = stringPreferencesKey("active_session_until_label")
        val FOCUS_NOTES_TEXT = stringPreferencesKey("focus_notes_text")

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
    }

    val preferencesFlow: Flow<FocusPreferences> = context.focusDataStore.data.map { prefs ->
        FocusPreferences(
            customDurationMinutes = prefs[Keys.CUSTOM_DURATION_MINUTES] ?: 45,
            blockNotifications = prefs[Keys.BLOCK_NOTIFICATIONS] ?: true,
            dimLockScreen = prefs[Keys.DIM_LOCK_SCREEN] ?: true,
            autoStartSchedules = prefs[Keys.AUTO_START_SCHEDULES] ?: true,
            antiBypassGuardEnabled = prefs[Keys.ANTI_BYPASS_GUARD_ENABLED] ?: true,
            activeSessionTitle = prefs[Keys.ACTIVE_SESSION_TITLE] ?: "Deep Work",
            activeSessionMaxSeconds = prefs[Keys.ACTIVE_SESSION_MAX_SECONDS] ?: (45 * 60),
            activeSessionRemainingSeconds = prefs[Keys.ACTIVE_SESSION_REMAINING_SECONDS] ?: (23 * 60 + 40),
            activeSessionUntilLabel = prefs[Keys.ACTIVE_SESSION_UNTIL_LABEL] ?: "Until 09:00 AM",
            focusNotesText = prefs[Keys.FOCUS_NOTES_TEXT] ?: "",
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
            fajrDurationMinutes = (prefs[Keys.PRAYER_FAJR_DURATION] ?: 15).coerceIn(5, 90),
            dhuhrEnabled = prefs[Keys.PRAYER_DHUHR_ENABLED] ?: true,
            dhuhrDurationMinutes = (prefs[Keys.PRAYER_DHUHR_DURATION] ?: 15).coerceIn(5, 90),
            asrEnabled = prefs[Keys.PRAYER_ASR_ENABLED] ?: true,
            asrDurationMinutes = (prefs[Keys.PRAYER_ASR_DURATION] ?: 15).coerceIn(5, 90),
            maghribEnabled = prefs[Keys.PRAYER_MAGHRIB_ENABLED] ?: true,
            maghribDurationMinutes = (prefs[Keys.PRAYER_MAGHRIB_DURATION] ?: 15).coerceIn(5, 90),
            ishaEnabled = prefs[Keys.PRAYER_ISHA_ENABLED] ?: true,
            ishaDurationMinutes = (prefs[Keys.PRAYER_ISHA_DURATION] ?: 15).coerceIn(5, 90),
            jumuahDurationMinutes = (prefs[Keys.PRAYER_JUMUAH_DURATION] ?: 45).coerceIn(10, 120),
        )
    }

    suspend fun setCustomDurationMinutes(minutes: Int) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.CUSTOM_DURATION_MINUTES] = minutes.coerceIn(5, 120)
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

    suspend fun setAntiBypassGuardEnabled(enabled: Boolean) {
        context.focusDataStore.edit { prefs ->
            prefs[Keys.ANTI_BYPASS_GUARD_ENABLED] = enabled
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
            prefs[Keys.PRAYER_JUMUAH_DURATION] = minutes.coerceIn(10, 120)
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
            prefs[key] = minutes.coerceIn(5, 90)
        }
    }
}
