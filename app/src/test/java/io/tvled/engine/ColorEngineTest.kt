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

    @Test fun flashHoldEndsEvenWithoutAnotherFrame() {
        val e = ColorEngine()
        val dark = frame(80, 40) { _, _ -> 0 }
        val bright = frame(80, 40) { _, _ -> 0xffffff }
        fun send(f: Frame, at: Long) = e.onFrame(f, 450, at, adaptive = true, softenFlashes = true)
        fun level(at: Long) = e.snapshot(at, 450).getValue(Zone.ALL).level
        send(dark, 1000)
        send(bright, 1200)
        assertEquals(0f, level(1350), 0.001f)
        send(dark, 1370)
        assertEquals(0f, level(1600), 0.001f)
        send(bright, 1800)
        send(bright, 1950)
        assertTrue(level(2200) > 0.8f)
        assertTrue(level(5000) > 0.99f)
    }

    @Test fun adaptiveSpeedsUpCutsButNotSmallChanges() {
        fun response(color: Int, adaptive: Boolean): Float {
            val e = ColorEngine()
            e.onFrame(frame(80, 40) { _, _ -> 0 }, 450, 1000, adaptive)
            e.onFrame(frame(80, 40) { _, _ -> color }, 450, 1100, adaptive)
            return e.snapshot(1200, 450).getValue(Zone.ALL).level
        }
        assertTrue(response(0xffffff, true) > response(0xffffff, false) * 2)
        assertEquals(response(0x333333, false), response(0x333333, true), 0.001f)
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
        e.onFrame(frame(160, 90) { _, _ -> 0x6080C0 }, 300, now = 1_000)
        assertEquals(0L, e.darkFor(60_000))
        assertEquals(0L, e.emptyFor(60_000))
    }

    @Test fun darkSceneIsNotProtectedVideo() {
        val e = ColorEngine()
        e.onFrame(frame(160, 90) { x, _ -> if (x % 7 == 0) 0x0A0A0C else 0x030303 }, 300, now = 1_000)
        assertTrue(e.darkFor(9_000) >= 8_000)
        assertEquals(0L, e.emptyFor(9_000))
        e.onFrame(frame(160, 90) { _, _ -> 0 }, 300, now = 10_000)
        assertEquals(5_000L, e.emptyFor(15_000))
    }

    @Test fun flatDarkFrameIsProtectedVideo() {
        // SmartTube's video on a Yandex TV: an even (6, 6, 6); the mirror may give 7 or 8.
        for (tone in listOf(0x000000, 0x060606, 0x080808, 0x070807)) {
            val e = ColorEngine()
            e.onFrame(frame(160, 90) { _, _ -> tone }, 300, now = 1_000)
            assertEquals("tone ${Integer.toHexString(tone)}", 9_000L, e.emptyFor(10_000))
        }
    }

    @Test fun subtitlesOverProtectedVideoStillCountAsEmpty() {
        // Apple TV: the film itself is black in the capture, its subtitles (a layer of their own) are not.
        for (bg in listOf(0x000000, 0x060606)) {
            val e = ColorEngine()
            e.onFrame(frame(160, 90) { x, y ->
                when {
                    y in 76..78 && x in 40..120 && x % 3 != 0 -> 0xF0F0F0 // the letters
                    y in 75..79 && x in 39..121 -> 0x404040                // their soft edge after downscaling
                    else -> bg
                }
            }, 300, now = 1_000)
            assertEquals("bg ${Integer.toHexString(bg)}", 9_000L, e.emptyFor(10_000))
        }
    }

    @Test fun aBigBrightAreaOnBlackIsNotEmpty() {
        // Big titles or a lit window in a dark scene: more than subtitles cover.
        val e = ColorEngine()
        e.onFrame(frame(160, 90) { x, y -> if (x in 40..120 && y in 30..60) 0xE0E0E0 else 0x000000 }, 300, now = 1_000)
        assertEquals(0L, e.emptyFor(10_000))
    }

    @Test fun darkFrameWithAFewLitPixelsIsNotEmpty() {
        // A player's thin progress bar over the black video: there is something on screen.
        val e = ColorEngine()
        e.onFrame(frame(160, 90) { _, y -> if (y == 80) 0x303030 else 0x060606 }, 300, now = 1_000)
        assertEquals(0L, e.emptyFor(10_000))
    }

    @Test fun buttonInACornerOfProtectedVideo() {
        // An Apple TV trailer as the capture sees it: black, one button at the bottom right, close to the side.
        val e = ColorEngine()
        e.onFrame(frame(160, 90) { x, y -> if (x in 115..153 && y in 75..84) 0xE0E0E0 else 0x000000 }, 300, now = 1_000)
        assertEquals(0L, e.emptyFor(10_000))
        assertEquals(9_000L, e.emptyFor(10_000, anywhere = true))
    }

    @Test fun menuOverProtectedVideoIsAPicture() {
        // Apple TV's menu over a preview: a row of posters along the bottom, about 13% of the frame.
        val e = ColorEngine()
        e.onFrame(frame(160, 90) { x, y -> if (y in 72..83 && x in 4..155) 0xB04030 else 0x000000 }, 300, now = 1_000)
        assertEquals(0L, e.emptyFor(10_000, anywhere = true))
    }

    @Test fun grayFrameGivesWarmWhite() {
        val f = frame(40, 20) { _, _ -> 0x707070 }
        val light = ColorMath.toLight(FrameAnalyzer.sample(f, Box(0, 0, 40, 20)), Settings())
        assertTrue(light.h in 20..45)
        assertTrue(light.s in 10..40)
    }

    @Test fun letterboxIsCut() {
        val f = frame(160, 90) { _, y -> if (y < 12 || y >= 78) 0x000000 else 0xC04020 }
        val box = FrameAnalyzer.content(f)!!
        assertEquals(12, box.y0)
        assertEquals(78, box.y1)
        assertEquals(0, box.x0)
    }

    @Test fun zonesSeeTheirEdge() {
        val f = frame(160, 90) { x, _ -> if (x < 48) 0xE02020 else if (x >= 112) 0x20E020 else 0x404040 }
        val content = FrameAnalyzer.content(f)!!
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

    @Test fun subtitlesInTheBarDontUndoTheCut() {
        // A 21:9 film with white subtitles in the bottom bar: the bar is still a bar.
        val f = frame(160, 90) { x, y ->
            when {
                y < 12 -> 0x000000
                y >= 78 -> if (y in 82..84 && x in 50..110) 0xF0F0F0 else 0x000000
                else -> 0xC04020
            }
        }
        val box = FrameAnalyzer.content(f)!!
        assertEquals(12, box.y0)
        assertEquals(78, box.y1)
    }

    @Test fun aDarkScreenHasNoCrop() {
        assertEquals(null, FrameAnalyzer.content(frame(160, 90) { _, _ -> 0x050505 }))
    }

    @Test fun theCropHoldsThroughADarkScene() {
        val full = Box(0, 0, 160, 90)
        val film = Box(0, 12, 160, 78)
        val crop = Crop()
        assertEquals(film, crop.update(film, full))
        // A few frames of a dark scene whose top looks like a bar: the crop doesn't move.
        repeat(5) { assertEquals(film, crop.update(Box(0, 25, 160, 78), full)) }
        // A dark screen keeps it too.
        assertEquals(film, crop.update(null, full))
        // A new crop held for about a second (the film ended, a full-screen menu): taken.
        var now = film
        repeat(12) { now = crop.update(full, full) }
        assertEquals(full, now)
    }

    @Test fun aStillPictureIsReachedInFull() {
        // A cut to a new picture, then the picture stays: no more frames come, the color must still get there.
        val e = ColorEngine()
        e.onFrame(frame(160, 90) { _, _ -> 0xE02020 }, 300, now = 1_000)
        e.onFrame(frame(160, 90) { _, _ -> 0x2020E0 }, 300, now = 2_000)
        val soon = e.snapshot(2_100, 300).getValue(Zone.ALL)
        assertTrue("moving, not there yet: $soon", soon.r > 0.3f && soon.b < 0.8f)
        val later = e.snapshot(4_000, 300).getValue(Zone.ALL)
        assertTrue("reached: $later", later.b > 0.85f && later.r < 0.15f)
    }

    @Test fun smoothingGoesByTimeNotByFrames() {
        // The same 300 ms after a change, with 2 frames or with 10: about the same color.
        fun after(frames: Int): Float {
            val e = ColorEngine()
            e.onFrame(frame(40, 20) { _, _ -> 0xE02020 }, 300, now = 1_000)
            for (i in 0 until frames) e.onFrame(frame(40, 20) { _, _ -> 0x2020E0 }, 300, now = 1_000L + i * 300 / frames)
            return e.snapshot(1_300, 300).getValue(Zone.ALL).b
        }
        assertEquals(after(2), after(10), 0.01f)
    }

    @Test fun warmerWhiteIsWarmerAndCoolerIsCooler() {
        val gray = ZoneColor(1f, 0.88f, 0.74f, 0.5f) // the warm white of gray scenes
        val asIs = ColorMath.toLight(gray, Settings())
        val warmer = ColorMath.toLight(gray, Settings(whiteBalance = 3))
        val cooler = ColorMath.toLight(gray, Settings(whiteBalance = -3))
        assertTrue("warmer ${warmer.s} > ${asIs.s}", warmer.s > asIs.s + 10)
        assertTrue("cooler ${cooler.s} < ${asIs.s}", cooler.s < asIs.s - 10)
        // A pure color keeps its hue.
        val red = ColorMath.toLight(ZoneColor(1f, 0f, 0f, 1f), Settings(whiteBalance = 3))
        assertEquals(0, red.h)
    }

    @Test fun stepsFollowTheEye() {
        assertTrue(ColorMath.differs(LightValue(10, 80, 6), LightValue(10, 80, 9)))     // dim: 6 → 9% is plain to see
        assertFalse(ColorMath.differs(LightValue(10, 80, 90), LightValue(10, 80, 98)))  // bright: 90 → 98% isn't
        assertTrue(ColorMath.differs(LightValue(10, 80, 50), LightValue(20, 80, 50)))   // a vivid hue moves
        assertFalse(ColorMath.differs(LightValue(10, 25, 50), LightValue(20, 25, 50)))  // a pale one hardly
    }

    @Test fun smallChangesAreIgnored() {
        assertFalse(ColorMath.differs(LightValue(10, 50, 40), LightValue(14, 53, 42)))
        assertTrue(ColorMath.differs(LightValue(10, 50, 40), LightValue(40, 50, 40)))
        assertFalse(ColorMath.differs(LightValue(10, 5, 40), LightValue(200, 6, 40))) // the hue of white doesn't matter
        assertFalse(ColorMath.differs(LightValue(358, 50, 40), LightValue(2, 50, 40))) // across 0°
    }
}
