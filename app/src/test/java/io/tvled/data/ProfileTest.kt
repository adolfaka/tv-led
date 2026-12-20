package io.tvled.data

import io.tvled.service.SleepTimer
import org.junit.Assert.*
import org.junit.Test

class ProfileTest {
    @Test fun restoresManualValuesAcrossPresets() {
        val original = Settings(minBrightness = 40, maxBrightness = 70, saturation = 120,
            nightMax = 15, whiteBalance = 2, softenFlashes = true)
        val night = original.selectProfile(Profile.CINEMA).selectProfile(Profile.NIGHT)
        assertEquals(20, night.maxBrightness)
        assertEquals(15, night.forHour(1).maxBrightness)
        assertEquals(original, night.selectProfile(Profile.CUSTOM))
    }

    @Test fun timerDimsOnlyAtTheEndAndCanBeCancelled() {
        SleepTimer.clear()
        try {
            SleepTimer.step(1, 1000)
            val timer = requireNotNull(SleepTimer.active.value)
            assertEquals(900000L, timer.remaining(1000))
            val s = Settings(minBrightness = 10, maxBrightness = 80)
            assertEquals(s, timer.fade(s, timer.deadline - 30000))
            assertEquals(s.copy(minBrightness = 5, maxBrightness = 40), timer.fade(s, timer.deadline - 15000))
            assertEquals(0L, timer.remaining(timer.deadline + 1))
            SleepTimer.step(-1, 2000)
            assertNull(SleepTimer.active.value)
        } finally {
            SleepTimer.clear()
        }
    }
}
