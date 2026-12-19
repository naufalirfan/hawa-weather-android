package com.naufal.hawaweather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherTest {
    @Test
    fun clearSkyIsSun() = assertEquals("☀️", Weather.icon(0))

    @Test
    fun thunderIsStorm() = assertEquals("⛈️", Weather.icon(95))

    @Test
    fun unknownCodeFallsBack() = assertEquals("🌡️", Weather.icon(1234))

    @Test
    fun rainCodeDetectionWorks() {
        assertTrue(Weather.isRainCode(61))
        assertTrue(Weather.isRainCode(95))
        assertFalse(Weather.isRainCode(0))
    }

    @Test
    fun rainAlertTriggeredWhenHighProbabilityAndCooldownElapsed() {
        val summary = ForecastSummary(
            current = Current(temp = 27.4, code = 2, feels = 30.0),
            maxRainProbNext3h = 75,
            hasRainCodeNext3h = true,
        )
        val alert = WeatherAlertLogic.decideAlert(
            summary = summary,
            cityLabel = "Jakarta",
            nowMs = 10_000_000_000L,
            hourOfDay = 14,
            dayOfYear = 100,
            lastRainAlertMs = 0L,
            lastMorningDay = 100,
        )
        assertNotNull(alert)
        assertTrue(alert!!.isRainAlert)
        assertTrue(alert.title.contains("Jakarta"))
    }

    @Test
    fun morningSummaryTriggeredOncePerDay() {
        val summary = ForecastSummary(
            current = Current(temp = 28.0, code = 1, feels = 31.0),
            maxRainProbNext3h = 10,
            hasRainCodeNext3h = false,
        )
        val first = WeatherAlertLogic.decideAlert(
            summary = summary,
            cityLabel = "Bandung",
            nowMs = 10_000_000_000L,
            hourOfDay = 7,
            dayOfYear = 100,
            lastRainAlertMs = 0L,
            lastMorningDay = 99,
        )
        assertNotNull(first)
        assertFalse(first!!.isRainAlert)

        val second = WeatherAlertLogic.decideAlert(
            summary = summary,
            cityLabel = "Bandung",
            nowMs = 10_000_000_000L,
            hourOfDay = 8,
            dayOfYear = 100,
            lastRainAlertMs = 0L,
            lastMorningDay = 100,
        )
        assertNull(second)
    }
}
