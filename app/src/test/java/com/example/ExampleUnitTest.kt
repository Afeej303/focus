package com.example

import com.example.data.FocusScheduleEntity
import com.example.prayer.AdhanPrayerCalculator
import com.example.prayer.PrayerAsrMadhab
import com.example.prayer.PrayerCalcMethod
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import com.example.service.FocusScheduleScheduler
import com.example.ui.state.ActiveTimerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ExampleUnitTest {

    @Test
    fun scheduleScheduler_computesFutureTriggerTime() {
        val now = 1_700_000_000_000L
        val schedule = FocusScheduleEntity(
            id = 1L,
            label = "Morning Deep Work",
            hour24 = 8,
            minute = 30,
            durationMinutes = 90,
            daysMask = "0,1,2,3,4,5,6",
            isEnabled = true,
        )
        val next = FocusScheduleScheduler.computeNextTriggerMillis(schedule, nowMillis = now)
        assertNotNull(next)
        assertTrue(next!! > now)
    }

    @Test
    fun activeTimerState_formatsTimeAndProgressAccurately() {
        val timer = ActiveTimerState(
            sessionTitle = "Deep Work",
            remainingSeconds = 23 * 60 + 40,
            maxSeconds = 45 * 60,
            isActive = true,
        )
        assertEquals("23:40", timer.formattedTime)
        assertEquals((23 * 60 + 40).toFloat() / (45 * 60).toFloat(), timer.progressFraction, 0.001f)
    }

    @Test
    fun adhanCalculator_ordersFiveDailyPrayersChronologically() {
        val tz = TimeZone.getTimeZone("Asia/Riyadh")
        val cal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.MARCH, 15, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val settings = PrayerSettings(
            enabled = true,
            locationName = "Makkah, Saudi Arabia",
            latitude = 21.4225,
            longitude = 39.8262,
            calcMethod = PrayerCalcMethod.UMM_AL_QURA,
            asrMadhab = PrayerAsrMadhab.STANDARD,
        )

        val slots = AdhanPrayerCalculator.computeTodaySlots(settings, cal.timeInMillis, tz)
        assertEquals(5, slots.size)
        for (i in 0 until slots.lastIndex) {
            assertTrue(
                "Expected ${slots[i].prayer} before ${slots[i + 1].prayer}",
                slots[i].adhanTimeMillis < slots[i + 1].adhanTimeMillis,
            )
        }
    }

    @Test
    fun adhanCalculator_hanafiAsrIsLaterThanStandardShafiAsr() {
        val tz = TimeZone.getTimeZone("America/New_York")
        val cal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JUNE, 21, 9, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val base = PrayerSettings(
            enabled = true,
            locationName = "New York, USA",
            latitude = 40.7128,
            longitude = -74.0060,
            calcMethod = PrayerCalcMethod.ISNA,
        )

        val standardSlots = AdhanPrayerCalculator.computeTodaySlots(
            base.copy(asrMadhab = PrayerAsrMadhab.STANDARD),
            cal.timeInMillis,
            tz,
        )
        val hanafiSlots = AdhanPrayerCalculator.computeTodaySlots(
            base.copy(asrMadhab = PrayerAsrMadhab.HANAFI),
            cal.timeInMillis,
            tz,
        )

        val standardAsr = standardSlots.first { it.prayer == PrayerName.ASR }.adhanTimeMillis
        val hanafiAsr = hanafiSlots.first { it.prayer == PrayerName.ASR }.adhanTimeMillis
        assertTrue("Expected Hanafi Asr ($hanafiAsr) > Standard Asr ($standardAsr)", hanafiAsr > standardAsr)
    }

    @Test
    fun adhanCalculator_appliesOffsetAndFridayJumuahDuration() {
        val tz = TimeZone.getTimeZone("Asia/Karachi")
        // 2026-06-19 is a Friday
        val fridayCal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JUNE, 19, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals(Calendar.FRIDAY, fridayCal.get(Calendar.DAY_OF_WEEK))

        val settings = PrayerSettings(
            enabled = true,
            locationName = "Karachi, Pakistan",
            latitude = 24.8607,
            longitude = 67.0011,
            calcMethod = PrayerCalcMethod.KARACHI,
            offsetMinutes = -10,
            dhuhrDurationMinutes = 15,
            jumuahDurationMinutes = 50,
        )

        val slots = AdhanPrayerCalculator.computeTodaySlots(settings, fridayCal.timeInMillis, tz)
        val dhuhr = slots.first { it.prayer == PrayerName.DHUHR }
        assertTrue(dhuhr.isFridayJumuah)
        assertEquals("Jumu'ah", dhuhr.displayTitle)
        assertEquals("Jumu'ah Prayer", dhuhr.sessionTitle)
        assertEquals(50, dhuhr.durationMinutes)
        assertEquals(dhuhr.adhanTimeMillis - 10 * 60_000L, dhuhr.triggerTimeMillis)
    }

    @Test
    fun adhanCalculator_nextTriggerMillisIsAlwaysStrictlyInFuture() {
        val tz = TimeZone.getTimeZone("UTC")
        val lateNight = Calendar.getInstance(tz).apply {
            set(2026, Calendar.APRIL, 10, 23, 55, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val settings = PrayerSettings(
            enabled = true,
            locationName = "London, UK",
            latitude = 51.5072,
            longitude = -0.1276,
            calcMethod = PrayerCalcMethod.MWL,
        )

        PrayerName.entries.forEach { prayer ->
            val next = AdhanPrayerCalculator.computeNextTriggerMillis(prayer, settings, lateNight, tz)
            assertTrue("Expected $prayer trigger ($next) > now ($lateNight)", next > lateNight)
        }
    }
}
