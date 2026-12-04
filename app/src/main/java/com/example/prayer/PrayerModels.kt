package com.example.prayer

import com.batoulapps.adhan.CalculationMethod
import com.batoulapps.adhan.Madhab

enum class PrayerName(
    val displayName: String,
    val shortName: String,
) {
    FAJR("Fajr", "Fajr"),
    DHUHR("Dhuhr", "Dhuhr"),
    ASR("Asr", "Asr"),
    MAGHRIB("Maghrib", "Maghrib"),
    ISHA("Isha", "Isha");

    companion object {
        fun fromNameOrNull(name: String?): PrayerName? =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }
}

enum class PrayerCalcMethod(
    val displayName: String,
    val shortLabel: String,
    val adhanMethod: CalculationMethod,
) {
    MWL("Muslim World League", "MWL", CalculationMethod.MUSLIM_WORLD_LEAGUE),
    ISNA("ISNA (North America)", "ISNA", CalculationMethod.NORTH_AMERICA),
    UMM_AL_QURA("Umm al-Qura (Makkah)", "Umm al-Qura", CalculationMethod.UMM_AL_QURA),
    KARACHI("University of Karachi", "Karachi", CalculationMethod.KARACHI),
    EGYPTIAN("Egyptian General Authority", "Egyptian", CalculationMethod.EGYPTIAN);

    companion object {
        fun fromNameOrDefault(name: String?): PrayerCalcMethod =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: MWL
    }
}

enum class PrayerAsrMadhab(
    val adhanMadhab: Madhab,
) {
    STANDARD(Madhab.SHAFI),
    HANAFI(Madhab.HANAFI);

    companion object {
        fun fromNameOrDefault(name: String?): PrayerAsrMadhab =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: STANDARD
    }
}

data class PrayerCity(
    val name: String,
    val country: String,
    val latitude: Double,
    val longitude: Double,
    val defaultMethod: PrayerCalcMethod,
) {
    val displayLabel: String
        get() = if (country.isBlank()) name else "$name, $country"
}

data class PrayerSettings(
    val enabled: Boolean = false,
    val locationName: String = "Makkah, Saudi Arabia",
    val latitude: Double = 21.4225,
    val longitude: Double = 39.8262,
    val calcMethod: PrayerCalcMethod = PrayerCalcMethod.UMM_AL_QURA,
    val asrMadhab: PrayerAsrMadhab = PrayerAsrMadhab.STANDARD,
    val offsetMinutes: Int = 0,
    val fajrEnabled: Boolean = true,
    val fajrDurationMinutes: Int = 15,
    val dhuhrEnabled: Boolean = true,
    val dhuhrDurationMinutes: Int = 15,
    val asrEnabled: Boolean = true,
    val asrDurationMinutes: Int = 15,
    val maghribEnabled: Boolean = true,
    val maghribDurationMinutes: Int = 15,
    val ishaEnabled: Boolean = true,
    val ishaDurationMinutes: Int = 15,
    val jumuahDurationMinutes: Int = 45,
) {
    fun isPrayerEnabled(prayer: PrayerName): Boolean = when (prayer) {
        PrayerName.FAJR -> fajrEnabled
        PrayerName.DHUHR -> dhuhrEnabled
        PrayerName.ASR -> asrEnabled
        PrayerName.MAGHRIB -> maghribEnabled
        PrayerName.ISHA -> ishaEnabled
    }

    fun baseDurationFor(prayer: PrayerName): Int = when (prayer) {
        PrayerName.FAJR -> fajrDurationMinutes
        PrayerName.DHUHR -> dhuhrDurationMinutes
        PrayerName.ASR -> asrDurationMinutes
        PrayerName.MAGHRIB -> maghribDurationMinutes
        PrayerName.ISHA -> ishaDurationMinutes
    }

    fun durationFor(prayer: PrayerName, isFriday: Boolean): Int {
        if (prayer == PrayerName.DHUHR && isFriday) {
            return jumuahDurationMinutes.coerceIn(1, 1440)
        }
        return baseDurationFor(prayer).coerceIn(1, 1440)
    }

    fun displayTitleFor(prayer: PrayerName, isFriday: Boolean): String =
        if (prayer == PrayerName.DHUHR && isFriday) "Jumu'ah" else prayer.displayName

    fun sessionTitleFor(prayer: PrayerName, isFriday: Boolean): String =
        if (prayer == PrayerName.DHUHR && isFriday) "Jumu'ah Prayer" else "${prayer.displayName} Prayer"

    val enabledCount: Int
        get() = PrayerName.entries.count { isPrayerEnabled(it) }
}

data class PrayerTimeSlot(
    val prayer: PrayerName,
    val displayTitle: String,
    val sessionTitle: String,
    val adhanTimeMillis: Long,
    val triggerTimeMillis: Long,
    val formattedAdhan12: String,
    val amPm: String,
    val durationMinutes: Int,
    val isEnabled: Boolean,
    val isNextUpcoming: Boolean,
    val isFridayJumuah: Boolean,
)

val CuratedPrayerCities: List<PrayerCity> = listOf(
    PrayerCity("Makkah", "Saudi Arabia", 21.4225, 39.8262, PrayerCalcMethod.UMM_AL_QURA),
    PrayerCity("Madinah", "Saudi Arabia", 24.4672, 39.6112, PrayerCalcMethod.UMM_AL_QURA),
    PrayerCity("Riyadh", "Saudi Arabia", 24.7136, 46.6753, PrayerCalcMethod.UMM_AL_QURA),
    PrayerCity("Jeddah", "Saudi Arabia", 21.4858, 39.1925, PrayerCalcMethod.UMM_AL_QURA),
    PrayerCity("Dubai", "UAE", 25.2048, 55.2708, PrayerCalcMethod.UMM_AL_QURA),
    PrayerCity("Doha", "Qatar", 25.2854, 51.5310, PrayerCalcMethod.UMM_AL_QURA),
    PrayerCity("Kuwait City", "Kuwait", 29.3759, 47.9774, PrayerCalcMethod.UMM_AL_QURA),
    PrayerCity("Muscat", "Oman", 23.5880, 58.3829, PrayerCalcMethod.UMM_AL_QURA),
    PrayerCity("Amman", "Jordan", 31.9454, 35.9284, PrayerCalcMethod.MWL),
    PrayerCity("Cairo", "Egypt", 30.0444, 31.2357, PrayerCalcMethod.EGYPTIAN),
    PrayerCity("Istanbul", "Turkey", 41.0082, 28.9784, PrayerCalcMethod.MWL),
    PrayerCity("London", "UK", 51.5072, -0.1276, PrayerCalcMethod.MWL),
    PrayerCity("Birmingham", "UK", 52.4862, -1.8904, PrayerCalcMethod.MWL),
    PrayerCity("Paris", "France", 48.8566, 2.3522, PrayerCalcMethod.MWL),
    PrayerCity("Berlin", "Germany", 52.5200, 13.4050, PrayerCalcMethod.MWL),
    PrayerCity("Amsterdam", "Netherlands", 52.3676, 4.9041, PrayerCalcMethod.MWL),
    PrayerCity("New York", "USA", 40.7128, -74.0060, PrayerCalcMethod.ISNA),
    PrayerCity("Chicago", "USA", 41.8781, -87.6298, PrayerCalcMethod.ISNA),
    PrayerCity("Houston", "USA", 29.7604, -95.3698, PrayerCalcMethod.ISNA),
    PrayerCity("Los Angeles", "USA", 34.0522, -118.2437, PrayerCalcMethod.ISNA),
    PrayerCity("San Francisco", "USA", 37.7749, -122.4194, PrayerCalcMethod.ISNA),
    PrayerCity("Toronto", "Canada", 43.6532, -79.3832, PrayerCalcMethod.ISNA),
    PrayerCity("Karachi", "Pakistan", 24.8607, 67.0011, PrayerCalcMethod.KARACHI),
    PrayerCity("Lahore", "Pakistan", 31.5204, 74.3587, PrayerCalcMethod.KARACHI),
    PrayerCity("Islamabad", "Pakistan", 33.6844, 73.0479, PrayerCalcMethod.KARACHI),
    PrayerCity("Delhi", "India", 28.6139, 77.2090, PrayerCalcMethod.KARACHI),
    PrayerCity("Mumbai", "India", 19.0760, 72.8777, PrayerCalcMethod.KARACHI),
    PrayerCity("Hyderabad", "India", 17.3850, 78.4867, PrayerCalcMethod.KARACHI),
    PrayerCity("Dhaka", "Bangladesh", 23.8103, 90.4125, PrayerCalcMethod.KARACHI),
    PrayerCity("Jakarta", "Indonesia", -6.2088, 106.8456, PrayerCalcMethod.MWL),
    PrayerCity("Kuala Lumpur", "Malaysia", 3.1390, 101.6869, PrayerCalcMethod.MWL),
    PrayerCity("Singapore", "Singapore", 1.3521, 103.8198, PrayerCalcMethod.MWL),
    PrayerCity("Sydney", "Australia", -33.8688, 151.2093, PrayerCalcMethod.MWL),
    PrayerCity("Melbourne", "Australia", -37.8136, 144.9631, PrayerCalcMethod.MWL),
    PrayerCity("Casablanca", "Morocco", 33.5731, -7.5898, PrayerCalcMethod.EGYPTIAN),
    PrayerCity("Lagos", "Nigeria", 6.5244, 3.3792, PrayerCalcMethod.EGYPTIAN),
    PrayerCity("Johannesburg", "South Africa", -26.2041, 28.0473, PrayerCalcMethod.MWL),
    PrayerCity("Tokyo", "Japan", 35.6762, 139.6503, PrayerCalcMethod.MWL),
)
