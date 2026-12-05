package io.tvled.engine

import org.junit.Assert.assertArrayEquals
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
}
