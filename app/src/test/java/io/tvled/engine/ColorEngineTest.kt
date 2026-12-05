package io.tvled.engine

import io.tvled.data.Settings
import io.tvled.data.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorEngineTest {
    private fun frame(w: Int, h: Int, px: (Int, Int) -> Int): Frame {
        val data = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val c = px(x, y)
            val i = (y * w + x) * 4
            data[i] = (c shr 16).toByte(); data[i + 1] = (c shr 8).toByte(); data[i + 2] = c.toByte(); data[i + 3] = -1
        }
        return Frame(w, h, w * 4, 4, data)
    }

    @Test fun vividPixelsWinOverGray() {
        // 80% gray, 20% saturated blue: the color must go blue.
        val f = frame(100, 50) { x, _ -> if (x < 20) 0x1030E0 else 0x808080 }
        val c = FrameAnalyzer.sample(f, Box(0, 0, 100, 50))
        val light = ColorMath.toLight(c, Settings())
        assertTrue("hue ${light.h}", light.h in 220..240)
        assertTrue("sat ${light.s}", light.s > 70)
    }

    @Test fun darkColoredSceneKeepsItsHue() {
        // A night scene: a dark blue sky (about 25% bright) used to turn into warm white.
        val f = frame(100, 50) { _, y -> if (y < 30) 0x0A1A44 else 0x101010 }
        val light = ColorMath.toLight(FrameAnalyzer.sample(f, Box(0, 0, 100, 50)), Settings())
        assertTrue("hue ${light.h}", light.h in 215..235)
        assertTrue("sat ${light.s}", light.s > 60)
    }

    @Test fun softModeLiftsDarkScenes() {
        val dark = ZoneColor(0f, 0f, 1f, 0.1f)
        val dim = ColorMath.toLight(dark, Settings(darkMode = io.tvled.data.DarkMode.DIM)).brightness
        val soft = ColorMath.toLight(dark, Settings(darkMode = io.tvled.data.DarkMode.SOFT)).brightness
        assertTrue("dim=$dim soft=$soft", soft > dim + 8)
    }

    @Test fun staticPictureIsNotDark() {
        // A still picture: one frame came and then none: that is not darkness.
        val e = ColorEngine()
        e.onFrame(frame(160, 90) { _, _ -> 0x6080C0 }, 0.3f, now = 1_000)
        assertEquals(0L, e.darkFor(60_000))
        assertEquals(0L, e.emptyFor(60_000))
    }

    @Test fun darkSceneIsNotProtectedVideo() {
        val e = ColorEngine()
        e.onFrame(frame(160, 90) { x, _ -> if (x % 7 == 0) 0x0A0A0C else 0x030303 }, 0.3f, now = 1_000)
        assertTrue(e.darkFor(9_000) >= 8_000)
        assertEquals(0L, e.emptyFor(9_000))
        e.onFrame(frame(160, 90) { _, _ -> 0 }, 0.3f, now = 10_000)
        assertEquals(5_000L, e.emptyFor(15_000))
    }

    @Test fun flatDarkFrameIsProtectedVideo() {
        // SmartTube's video on a Yandex TV: an even (6, 6, 6); the mirror may give 7 or 8.
        for (tone in listOf(0x000000, 0x060606, 0x080808, 0x070807)) {
            val e = ColorEngine()
            e.onFrame(frame(160, 90) { _, _ -> tone }, 0.3f, now = 1_000)
            assertEquals("tone ${Integer.toHexString(tone)}", 9_000L, e.emptyFor(10_000))
        }
    }

    @Test fun darkFrameWithAFewLitPixelsIsNotEmpty() {
        // A player's thin progress bar over the black video: there is something on screen.
        val e = ColorEngine()
        e.onFrame(frame(160, 90) { _, y -> if (y == 80) 0x303030 else 0x060606 }, 0.3f, now = 1_000)
        assertEquals(0L, e.emptyFor(10_000))
    }

    @Test fun grayFrameGivesWarmWhite() {
        val f = frame(40, 20) { _, _ -> 0x707070 }
        val light = ColorMath.toLight(FrameAnalyzer.sample(f, Box(0, 0, 40, 20)), Settings())
        assertTrue(light.h in 20..45)
        assertTrue(light.s in 10..40)
    }

    @Test fun letterboxIsCut() {
        val f = frame(160, 90) { _, y -> if (y < 12 || y >= 78) 0x000000 else 0xC04020 }
        val box = FrameAnalyzer.content(f)
        assertEquals(12, box.y0)
        assertEquals(78, box.y1)
        assertEquals(0, box.x0)
    }

    @Test fun zonesSeeTheirEdge() {
        val f = frame(160, 90) { x, _ -> if (x < 48) 0xE02020 else if (x >= 112) 0x20E020 else 0x404040 }
        val content = FrameAnalyzer.content(f)
        val left = ColorMath.toLight(FrameAnalyzer.sample(f, FrameAnalyzer.zoneBox(content, Zone.LEFT)), Settings())
        val right = ColorMath.toLight(FrameAnalyzer.sample(f, FrameAnalyzer.zoneBox(content, Zone.RIGHT)), Settings())
        assertTrue("left ${left.h}", left.h < 10 || left.h > 350)
        assertTrue("right ${right.h}", right.h in 110..130)
    }

    @Test fun brightnessFollowsRange() {
        val s = Settings(minBrightness = 10, maxBrightness = 60)
        assertEquals(10, ColorMath.toLight(ZoneColor(1f, 0f, 0f, 0f), s).brightness)
        assertEquals(60, ColorMath.toLight(ZoneColor(1f, 0f, 0f, 1f), s).brightness)
    }

    @Test fun smallChangesAreIgnored() {
        assertFalse(ColorMath.differs(LightValue(10, 50, 40), LightValue(14, 53, 42)))
        assertTrue(ColorMath.differs(LightValue(10, 50, 40), LightValue(40, 50, 40)))
        assertFalse(ColorMath.differs(LightValue(10, 5, 40), LightValue(200, 6, 40))) // the hue of white doesn't matter
        assertFalse(ColorMath.differs(LightValue(358, 50, 40), LightValue(2, 50, 40))) // across 0°
    }
}
