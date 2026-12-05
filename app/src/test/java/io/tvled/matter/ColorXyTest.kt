package io.tvled.matter

import org.junit.Assert.assertEquals
import org.junit.Test

class ColorXyTest {
    private fun assertXy(x: Double, y: Double, got: Pair<Int, Int>) {
        assertEquals(x, got.first / 65536.0, 0.002)
        assertEquals(y, got.second / 65536.0, 0.002)
    }

    // sRGB primaries and white point.
    @Test fun red() = assertXy(0.64, 0.33, ColorXy.fromHs(0, 100))
    @Test fun green() = assertXy(0.30, 0.60, ColorXy.fromHs(120, 100))
    @Test fun blue() = assertXy(0.15, 0.06, ColorXy.fromHs(240, 100))
    @Test fun noSaturationIsWhite() = assertXy(0.3127, 0.3290, ColorXy.fromHs(200, 0))
    @Test fun hueWrapsAround() = assertEquals(ColorXy.fromHs(30, 70), ColorXy.fromHs(390, 70))
}
