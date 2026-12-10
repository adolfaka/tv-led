package io.tvled.engine

import io.tvled.data.Lamp
import io.tvled.data.Settings
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorMathTest {
    @Test fun primaries() {
        assertArrayEquals(floatArrayOf(0f, 1f, 1f), ColorMath.rgbToHsv(1f, 0f, 0f), 0.001f)
        assertArrayEquals(floatArrayOf(120f, 1f, 1f), ColorMath.rgbToHsv(0f, 1f, 0f), 0.001f)
        assertArrayEquals(floatArrayOf(240f, 1f, 0.5f), ColorMath.rgbToHsv(0f, 0f, 0.5f), 0.001f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), ColorMath.rgbToHsv(0f, 0f, 0f), 0.001f)
    }

    @Test fun hueWrapsAroundRed() {
        // 358° and 3° are both red: no command for that.
        assertFalse(ColorMath.differs(LightValue(358, 80, 50), LightValue(3, 80, 50)))
        assertTrue(ColorMath.differs(LightValue(350, 80, 50), LightValue(10, 80, 50)))
    }

    @Test fun hueOfAlmostWhiteDoesntMatter() {
        assertFalse(ColorMath.differs(LightValue(0, 5, 50), LightValue(180, 5, 50)))
    }

    @Test fun brightnessStepIsSeen() {
        // At about half brightness the step is an eighth: 50 → 56% is not worth a command, 50 → 58% is.
        assertFalse(ColorMath.differs(LightValue(10, 50, 50), LightValue(10, 50, 56)))
        assertTrue(ColorMath.differs(LightValue(10, 50, 50), LightValue(10, 50, 58)))
    }

    @Test fun aLightGetsItsShareOfTheBrightness() {
        val s = Settings(minBrightness = 10, maxBrightness = 80)
        val bright = ZoneColor(1f, 0.5f, 0f, 1f)
        assertEquals(80, ColorMath.toLight(bright, s, Lamp("a", "A")).brightness)
        assertEquals(40, ColorMath.toLight(bright, s, Lamp("a", "A", brightness = 50)).brightness)
        // Never off: the dimmest is still 1%.
        assertEquals(1, ColorMath.toLight(ZoneColor(1f, 0.5f, 0f, 0f), Settings(minBrightness = 1), Lamp("a", "A", brightness = 10)).brightness)
    }

    @Test fun aLightsWhiteBalanceAddsToTheCommonOne() {
        val white = ZoneColor(1f, 1f, 1f, 1f)
        val s = Settings(whiteBalance = 2)
        // Warmer: 2 + 1 is the same as 3 for all.
        assertEquals(ColorMath.toLight(white, Settings(whiteBalance = 3)), ColorMath.toLight(white, s, Lamp("a", "A", whiteBalance = 1)))
        // And -2 for this light undoes the common +2.
        assertEquals(ColorMath.toLight(white, Settings()), ColorMath.toLight(white, s, Lamp("a", "A", whiteBalance = -2)))
    }
}
