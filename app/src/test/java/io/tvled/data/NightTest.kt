package io.tvled.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NightTest {
    private val s = Settings(minBrightness = 5, maxBrightness = 100, nightMax = 30, nightFrom = 23, nightTo = 7)

    @Test fun wrapsPastMidnight() {
        assertTrue(s.isNight(23))
        assertTrue(s.isNight(0))
        assertTrue(s.isNight(6))
        assertFalse(s.isNight(7))
        assertFalse(s.isNight(22))
    }

    @Test fun sameDayRange() {
        val day = s.copy(nightFrom = 1, nightTo = 5)
        assertTrue(day.isNight(1))
        assertFalse(day.isNight(5))
        assertFalse(day.isNight(23))
    }

    @Test fun capsBrightnessAtNight() {
        val night = s.forHour(1)
        assertEquals(30, night.maxBrightness)
        assertEquals(5, night.minBrightness)
        assertEquals(100, s.forHour(12).maxBrightness)
    }

    @Test fun offDoesNothing() = assertEquals(s.copy(nightMax = null), s.copy(nightMax = null).forHour(1))
}
