package com.example.prayer

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import com.batoulapps.adhan.Coordinates
import com.batoulapps.adhan.PrayerTimes
import com.batoulapps.adhan.data.DateComponents
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Offline Islamic prayer time engine backed by Batoul Apps' Adhan library.
 */
object AdhanPrayerCalculator {

    fun computePrayerTimesForCalendar(
        calendar: Calendar,
        settings: PrayerSettings,
    ): PrayerTimes {
        val coordinates = Coordinates(settings.latitude, settings.longitude)
        val dateComponents = DateComponents(
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH) + 1,
            calendar.get(Calendar.DAY_OF_MONTH),
        )
        val params = settings.calcMethod.adhanMethod.parameters.apply {
            madhab = settings.asrMadhab.adhanMadhab
        }
        return PrayerTimes(coordinates, dateComponents, params)
    }

    fun adhanMillisFor(prayerTimes: PrayerTimes, prayer: PrayerName): Long {
        val date: Date = when (prayer) {
            PrayerName.FAJR -> prayerTimes.fajr
            PrayerName.DHUHR -> prayerTimes.dhuhr
            PrayerName.ASR -> prayerTimes.asr
            PrayerName.MAGHRIB -> prayerTimes.maghrib
            PrayerName.ISHA -> prayerTimes.isha
        }
        return date.time
    }

    fun computeTodaySlots(
        settings: PrayerSettings,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): List<PrayerTimeSlot> {
        val todayCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
        }
        val isFriday = todayCal.get(Calendar.DAY_OF_WEEK) == Calendar.FRIDAY
        val prayerTimes = computePrayerTimesForCalendar(todayCal, settings)

        val timeFmt = SimpleDateFormat("hh:mm", Locale.US).apply { this.timeZone = timeZone }
        val amPmFmt = SimpleDateFormat("a", Locale.US).apply { this.timeZone = timeZone }
        val offsetMillis = settings.offsetMinutes.coerceIn(-15, 15) * 60_000L

        val rawSlots = PrayerName.entries.map { prayer ->
            val adhanMillis = adhanMillisFor(prayerTimes, prayer)
            val triggerMillis = adhanMillis + offsetMillis
            val adhanDate = Date(adhanMillis)
            PrayerTimeSlot(
                prayer = prayer,
                displayTitle = settings.displayTitleFor(prayer, isFriday),
                sessionTitle = settings.sessionTitleFor(prayer, isFriday),
                adhanTimeMillis = adhanMillis,
                triggerTimeMillis = triggerMillis,
                formattedAdhan12 = timeFmt.format(adhanDate),
                amPm = amPmFmt.format(adhanDate).uppercase(Locale.US),
                durationMinutes = settings.durationFor(prayer, isFriday),
                isEnabled = settings.isPrayerEnabled(prayer),
                isNextUpcoming = false,
                isFridayJumuah = prayer == PrayerName.DHUHR && isFriday,
            )
        }

        val nextUpcomingPrayer = rawSlots
            .firstOrNull { it.isEnabled && it.triggerTimeMillis > nowMillis }
            ?.prayer
            ?: rawSlots.firstOrNull { it.isEnabled }?.prayer

        return rawSlots.map { slot ->
            slot.copy(isNextUpcoming = slot.prayer == nextUpcomingPrayer)
        }
    }

    /**
     * Computes the next strict-future epoch millisecond trigger for [prayer], checking today
     * first and advancing to tomorrow if today's trigger window has already passed.
     */
    fun computeNextTriggerMillis(
        prayer: PrayerName,
        settings: PrayerSettings,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Long {
        val offsetMillis = settings.offsetMinutes.coerceIn(-15, 15) * 60_000L
        val baseCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
        }

        for (dayOffset in 0..2) {
            val probeCal = (baseCal.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, dayOffset)
            }
            val prayerTimes = computePrayerTimesForCalendar(probeCal, settings)
            val triggerMillis = adhanMillisFor(prayerTimes, prayer) + offsetMillis
            if (triggerMillis > nowMillis + 1_000L) {
                return triggerMillis
            }
        }

        // Fallback: 24 hours from now if clock anomalies occur
        return nowMillis + 24 * 60 * 60 * 1000L
    }

    /**
     * Resolves an approximate user location using coarse location permission on demand.
     * Never requests fine or background location. Returns null if permission is not granted
     * or no cached location provider has a fix.
     */
    @SuppressLint("MissingPermission")
    fun resolveCoarseLocation(context: Context): PrayerCity? {
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasCoarse) return null

        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return null

        val providers = listOf(
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
            LocationManager.GPS_PROVIDER,
        )

        var bestLocation: Location? = null
        for (provider in providers) {
            val loc = runCatching { locationManager.getLastKnownLocation(provider) }.getOrNull()
            if (loc != null && (bestLocation == null || loc.time > bestLocation.time)) {
                bestLocation = loc
            }
        }

        val resolved = bestLocation ?: return null
        val lat = resolved.latitude
        val lon = resolved.longitude

        val geocodedLabel = resolveCityLabel(context, lat, lon)
        val nearestCity = findNearestCuratedCity(lat, lon)
        val suggestedMethod = nearestCity?.defaultMethod ?: suggestMethodForCoordinates(lat, lon)

        val finalName = geocodedLabel?.first
            ?: nearestCity?.name
            ?: String.format(Locale.US, "%.2f°, %.2f°", lat, lon)
        val finalCountry = geocodedLabel?.second ?: nearestCity?.country.orEmpty()

        return PrayerCity(
            name = finalName,
            country = finalCountry,
            latitude = lat,
            longitude = lon,
            defaultMethod = suggestedMethod,
        )
    }

    @Suppress("DEPRECATION")
    private fun resolveCityLabel(context: Context, lat: Double, lon: Double): Pair<String, String>? {
        if (!Geocoder.isPresent()) return null
        return runCatching {
            val geocoder = Geocoder(context, Locale.getDefault())
            val addresses = geocoder.getFromLocation(lat, lon, 1)
            val address = addresses?.firstOrNull() ?: return null
            val city = address.locality ?: address.subAdminArea ?: address.adminArea
            val country = address.countryName ?: ""
            if (!city.isNullOrBlank()) city to country else null
        }.getOrNull()
    }

    private fun findNearestCuratedCity(lat: Double, lon: Double): PrayerCity? {
        val nearest = CuratedPrayerCities.minByOrNull { city ->
            val dLat = city.latitude - lat
            val dLon = city.longitude - lon
            dLat * dLat + dLon * dLon
        } ?: return null
        val withinApprox120Km = abs(nearest.latitude - lat) < 1.1 && abs(nearest.longitude - lon) < 1.1
        return if (withinApprox120Km) nearest else null
    }

    private fun suggestMethodForCoordinates(lat: Double, lon: Double): PrayerCalcMethod = when {
        lon in -170.0..-50.0 && lat >= 15.0 -> PrayerCalcMethod.ISNA
        lat in 12.0..32.0 && lon in 34.0..60.0 -> PrayerCalcMethod.UMM_AL_QURA
        lat in 6.0..38.0 && lon in 60.0..95.0 -> PrayerCalcMethod.KARACHI
        lat in -35.0..37.0 && lon in -18.0..35.0 -> PrayerCalcMethod.EGYPTIAN
        else -> PrayerCalcMethod.MWL
    }
}
