package io.tvled.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** TV LED's own window over the screen: the capture sees it black, and that black must not count. */
class HiddenAreaTest {
    /** A red frame with a black corner at the top right, where the window is. */
    private fun frame(w: Int = 160, h: Int = 90): Frame {
        val data = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val i = (y * w + x) * 4
            val window = x >= w * 3 / 4 && y < h / 2
            data[i] = if (window) 0 else 200.toByte()
            data[i + 3] = 0xFF.toByte()
        }
        return Frame(w, h, w * 4, 4, data)
    }

    private val window = Area(0.75f, 0f, 1f, 0.5f)

    @Test
    fun theWindowDoesNotDarkenItsZone() {
        val f = frame()
        val all = Box(0, 0, f.width, f.height)
        val right = FrameAnalyzer.zoneBox(all, io.tvled.data.Zone.RIGHT)
        val with = FrameAnalyzer.sample(f, right)
        val without = FrameAnalyzer.sample(f, right, window.box(f.width, f.height))
        assertTrue(with.level < without.level)
        assertEquals(200 / 255f, without.level, 0.01f)
    }

    @Test
    fun theWindowOverBlackStillLeavesItEmpty() {
        // Protected video: all black, and the window (on a mirror that shows it) drawn over it.
        val w = 160
        val h = 90
        val data = ByteArray(w * h * 4)
        for (y in 0 until h / 2) for (x in w * 3 / 4 until w) data[(y * w + x) * 4 + 1] = 180.toByte()
        val f = Frame(w, h, w * 4, 4, data)
        assertTrue(!FrameAnalyzer.empty(f, anywhere = true))
        assertTrue(FrameAnalyzer.empty(f, anywhere = true, skip = window.box(w, h)))
    }

    @Test
    fun anAreaCoversItsPixels() = assertEquals(Box(120, 0, 160, 45), window.box(160, 90))
}
