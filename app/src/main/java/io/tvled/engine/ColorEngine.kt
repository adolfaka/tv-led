package io.tvled.engine

import io.tvled.data.Lamp
import io.tvled.data.Settings
import io.tvled.data.Zone
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** A downscaled screen frame in RGBA. */
class Frame(
    val width: Int,
    val height: Int,
    val rowStride: Int,
    val pixelStride: Int,
    val data: ByteArray,
)

/** A zone's color: r, g, b in 0..1 and the overall brightness [level] in 0..1. */
data class ZoneColor(val r: Float, val g: Float, val b: Float, val level: Float)

/** What goes to a light: hue, saturation (0..100) and brightness (1..100). */
data class LightValue(val h: Int, val s: Int, val brightness: Int)

data class Box(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
    val w get() = x1 - x0
    val h get() = y1 - y0

    /** Each edge within [px] of [o]'s. */
    fun near(o: Box, px: Int = 2) =
        abs(x0 - o.x0) <= px && abs(y0 - o.y0) <= px && abs(x1 - o.x1) <= px && abs(y1 - o.y1) <= px

    fun has(x: Int, y: Int) = x in x0 until x1 && y in y0 until y1
}

/** A part of the screen in fractions of its width and height (0..1), whatever the frame's size. */
data class Area(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun box(width: Int, height: Int) = Box(
        (left * width).toInt(), (top * height).toInt(),
        kotlin.math.ceil(right * width).toInt(), kotlin.math.ceil(bottom * height).toInt(),
    )
}

object FrameAnalyzer {
    /** The color for gray scenes with no color to take: warm white. */
    private val WARM = floatArrayOf(1f, 0.88f, 0.74f)
    private const val DARK = 22          // a channel below this counts as black
    private const val MIN_VALUE = 26     // pixels darker than this don't affect the color (noise)
    private const val MIN_SAT = 0.28f    // nor do paler ones

    /**
     * The frame without black bars at the top, bottom or sides (21:9 films, 4:3), or null when the whole screen is
     * dark and there's nothing to tell the bars by. Subtitles in a bar don't make it a picture: a row lit only in
     * its middle, black at both edges, is still a bar.
     */
    fun content(f: Frame): Box? {
        val margin = f.width * 15 / 100
        fun rowDark(y: Int): Boolean {
            var lit = 0
            var edge = 0
            for (x in 0 until f.width) if (maxChannel(f, x, y) > DARK) {
                lit++
                if (x < margin || x >= f.width - margin) edge++
            }
            return lit * 50 < f.width || (edge == 0 && lit * 100 < f.width * 40)
        }
        fun colDark(x: Int, y0: Int, y1: Int): Boolean {
            var lit = 0
            for (y in y0 until y1) if (maxChannel(f, x, y) > DARK) lit++
            return lit * 50 < (y1 - y0)
        }
        val limY = f.height * 3 / 10
        val limX = f.width * 3 / 10
        var top = 0
        while (top < limY && rowDark(top)) top++
        var bottom = f.height
        while (f.height - bottom < limY && bottom > top + 1 && rowDark(bottom - 1)) bottom--
        if (top >= limY && f.height - bottom >= limY) return null // the whole screen is dark
        var left = 0
        while (left < limX && colDark(left, top, bottom)) left++
        var right = f.width
        while (f.width - right < limX && right > left + 1 && colDark(right - 1, top, bottom)) right--
        return Box(left, top, right, bottom)
    }

    fun zoneBox(c: Box, zone: Zone): Box {
        val bw = max(1, c.w * 3 / 10)
        val bh = max(1, c.h * 3 / 10)
        return when (zone) {
            Zone.ALL -> c
            Zone.LEFT -> Box(c.x0, c.y0, c.x0 + bw, c.y1)
            Zone.RIGHT -> Box(c.x1 - bw, c.y0, c.x1, c.y1)
            Zone.TOP -> Box(c.x0, c.y0, c.x1, c.y0 + bh)
            Zone.BOTTOM -> Box(c.x0, c.y1 - bh, c.x1, c.y1)
        }
    }

    /**
     * A zone's color. Each pixel weighs s²·v (saturation squared times value): gray and white
     * areas barely count, while dark but colored ones (a night-blue sky) keep their color.
     * Brightness is taken over all pixels.
     */
    fun sample(f: Frame, box: Box, skip: Box? = null): ZoneColor {
        var rs = 0.0
        var gs = 0.0
        var bs = 0.0
        var ws = 0.0
        var lv = 0L
        var n = 0
        for (y in box.y0 until box.y1) {
            var i = y * f.rowStride + box.x0 * f.pixelStride
            for (x in box.x0 until box.x1) {
                if (skip != null && skip.has(x, y)) {
                    i += f.pixelStride
                    continue
                }
                val r = f.data[i].toInt() and 0xFF
                val g = f.data[i + 1].toInt() and 0xFF
                val b = f.data[i + 2].toInt() and 0xFF
                val mx = max(r, max(g, b))
                val c = mx - min(r, min(g, b))
                lv += mx
                n++
                if (mx > MIN_VALUE && c > mx * MIN_SAT) {
                    val w = c.toDouble() * c / mx
                    rs += r * w; gs += g * w; bs += b * w; ws += w
                }
                i += f.pixelStride
            }
        }
        if (n == 0) return ZoneColor(WARM[0], WARM[1], WARM[2], 0f)
        val level = lv.toFloat() / n / 255f
        // Almost no colored pixels: a gray scene, so shine warm white.
        if (ws < n * 255.0 * 0.006) return ZoneColor(WARM[0], WARM[1], WARM[2], level)
        return ZoneColor((rs / ws / 255).toFloat(), (gs / ws / 255).toFloat(), (bs / ws / 255).toFloat(), level)
    }

    /**
     * Whether the frame is empty: one flat dark tone, no detail at all, except maybe a little text. That's how video
     * protected from capture looks: a Yandex TV gives an even (6, 6, 6) for SmartTube's video, and the mirror may
     * round it a little higher. Players draw subtitles in a layer of their own, over the protected video, and that
     * layer is captured (Apple TV): a few marks off the sides, on the flat tone, still count as empty. A dark film
     * scene always has noise or detail reaching the edges, and a player's bar spans the screen, so neither is empty.
     * With [anywhere] the marks may also touch the sides: for when protected video is known to be on screen, and all
     * that shows is the player's own buttons over it (Apple TV's trailers put one in a corner).
     */
    fun empty(f: Frame, anywhere: Boolean = false, skip: Box? = null): Boolean {
        var lo = 255
        for (y in 0 until f.height) for (x in 0 until f.width) {
            if (skip == null || !skip.has(x, y)) lo = min(lo, maxChannel(f, x, y))
        }
        if (lo > EMPTY_MAX) return false
        val side = f.width * EMPTY_SIDE_PCT / 100
        val most = f.width * f.height * EMPTY_TEXT_PCT / 100
        var marks = 0
        for (y in 0 until f.height) for (x in 0 until f.width) {
            if (skip != null && skip.has(x, y) || maxChannel(f, x, y) <= lo + EMPTY_SPREAD) continue
            if (!anywhere && (x < side || x >= f.width - side) || ++marks > most) return false
        }
        return true
    }

    private const val EMPTY_MAX = 16     // the flat tone is no brighter than this
    private const val EMPTY_SPREAD = 2   // and every pixel of it within this of the darkest
    private const val EMPTY_TEXT_PCT = 6 // what stands out of it (subtitles) covers at most this much of the frame
    private const val EMPTY_SIDE_PCT = 8 // and stays off this much of each side

    private fun maxChannel(f: Frame, x: Int, y: Int): Int {
        val i = y * f.rowStride + x * f.pixelStride
        return max(f.data[i].toInt() and 0xFF, max(f.data[i + 1].toInt() and 0xFF, f.data[i + 2].toInt() and 0xFF))
    }
}

/**
 * Holds the crop steady: a new one is taken only after [STABLE] frames in a row agree on it, so a dark scene, a
 * flash or a menu over the film doesn't make it jump. A dark screen keeps the crop it had.
 */
internal class Crop {
    private var box: Box? = null
    private var next: Box? = null
    private var seen = 0

    fun update(found: Box?, full: Box): Box {
        val cur = box
        when {
            found == null -> {}
            cur == null -> box = found
            found.near(cur) -> seen = 0
            next?.let { found.near(it) } == true -> if (++seen >= STABLE) {
                box = found
                next = null
                seen = 0
            }
            else -> {
                next = found
                seen = 1
            }
        }
        return box ?: full
    }

    private companion object {
        const val STABLE = 12 // about a second at the grabber's 12 frames a second
    }
}

object ColorMath {
    /**
     * RGB gains for the white balance [step]: [Settings.whiteBalance] plus a light's own, -6..6. Warmer takes away
     * blue (and a little green), cooler takes away red. Colors get it too, so a strip that shows white bluish is
     * fixed in all.
     */
    fun whiteGains(step: Int): FloatArray {
        val k = step.coerceIn(-6, 6)
        return when {
            k > 0 -> floatArrayOf(1f, 1f - 0.04f * k, 1f - 0.10f * k)
            k < 0 -> floatArrayOf(1f + 0.09f * k, 1f + 0.045f * k, 1f)
            else -> floatArrayOf(1f, 1f, 1f)
        }
    }

    /**
     * The light for [c] with [s]; for [lamp], with its own share of the brightness and its white balance step added
     * to the common one.
     */
    fun toLight(c: ZoneColor, s: Settings, lamp: Lamp? = null): LightValue {
        val g = whiteGains(s.whiteBalance + (lamp?.whiteBalance ?: 0))
        val hsv = rgbToHsv(c.r * g[0], c.g * g[1], c.b * g[2])
        val sat = (hsv[1] * s.saturation / 100f).coerceIn(0f, 1f)
        val range = s.maxBrightness - s.minBrightness
        val share = (lamp?.brightness ?: 100) / 100f
        val bright = (s.minBrightness + range * c.level.coerceIn(0f, 1f).pow(s.darkMode.gamma)) * share
        return LightValue(
            h = hsv[0].roundToInt().mod(360),
            s = (sat * 100).roundToInt(),
            brightness = bright.roundToInt().coerceIn(1, 100),
        )
    }

    /**
     * Whether the color changed enough to be seen, and so to be worth a request to the cloud. The steps follow the
     * eye: a hue matters less in a pale color, and a brightness step is relative (5 → 7% is plain to see, 90 → 97%
     * isn't).
     */
    fun differs(a: LightValue, b: LightValue): Boolean {
        val dh = abs(a.h - b.h).let { min(it, 360 - it) }
        val sat = max(a.s, b.s)
        val hueStep = when {
            sat <= 12 -> 360 // white: its hue doesn't matter
            sat < 40 -> 14
            else -> 7
        }
        val brightStep = max(2, max(a.brightness, b.brightness) / 8)
        return dh > hueStep || abs(a.s - b.s) > 7 || abs(a.brightness - b.brightness) > brightStep
    }

    /** h in degrees, s and v in 0..1. */
    fun rgbToHsv(r: Float, g: Float, b: Float): FloatArray {
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val d = mx - mn
        val h = when {
            d == 0f -> 0f
            mx == r -> 60f * (((g - b) / d).mod(6f))
            mx == g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        return floatArrayOf(h, if (mx == 0f) 0f else d / mx, mx)
    }
}

/**
 * Takes frames and smooths the color of each zone. Thread-safe.
 *
 * New frames only come when the picture changes, so "dark" and "empty" are judged by the
 * content of the last frame, not by the time since the last frame. For the same reason the smoothing goes by time,
 * not by frames: each zone's color moves toward the last frame's with the time constant `smoothMs`, between frames
 * too, so a picture that stops changing is still reached in full.
 */
class ColorEngine {
    private val lock = Any()
    private val crop = Crop()
    private val target = HashMap<Zone, ZoneColor>()
    private val state = HashMap<Zone, ZoneColor>()
    private var movedAt = 0L
    @Volatile private var darkSince = 0L
    @Volatile private var emptySince = 0L
    @Volatile var frames = 0L
        private set

    /** How many ms the picture has been dark (0: it's bright). */
    fun darkFor(now: Long) = darkSince.let { if (it == 0L) 0L else now - it }

    /**
     * How many ms the frames have been fully black: the sign of video protected from capture. With [anywhere], a
     * few marks may touch the sides too (see [FrameAnalyzer.empty]).
     */
    fun emptyFor(now: Long, anywhere: Boolean = false) =
        (if (anywhere) bareSince else emptySince).let { if (it == 0L) 0L else now - it }
    @Volatile private var bareSince = 0L

    /** How many ms in a row a real picture has been on screen (0: empty now, or no frames yet). */
    fun filledFor(now: Long) = filledSince.let { if (it == 0L) 0L else now - it }
    @Volatile private var filledSince = 0L

    /**
     * Forgets how long the picture has been dark, empty or filled: after a break in the capture the last frame
     * before it says nothing about the screen now.
     */
    fun forgetTimes() {
        darkSince = 0L
        emptySince = 0L
        bareSince = 0L
        filledSince = 0L
    }

    /** The part of the last frame the colors come from (black bars cut off). */
    @Volatile var content: Box? = null
        private set

    /**
     * A part of the screen to leave out: TV LED's own window over the screen. It's secure, so the capture sees it
     * black, and neither that black nor (on a mirror that shows it) its picture may count.
     */
    @Volatile var hidden: Area? = null

    /** [hidden] in the last frame's pixels. */
    @Volatile var skip: Box? = null
        private set

    private val fastUntil = mutableMapOf<Zone, Long>()
    private val holdUntil = mutableMapOf<Zone, Long>()

    fun onFrame(f: Frame, smoothMs: Long, now: Long, adaptive: Boolean = false, softenFlashes: Boolean = false) {
        val content = crop.update(FrameAnalyzer.content(f), Box(0, 0, f.width, f.height))
        this.content = content
        val skip = hidden?.box(f.width, f.height)
        this.skip = skip
        val samples = Zone.entries.associateWith { FrameAnalyzer.sample(f, FrameAnalyzer.zoneBox(content, it), skip) }
        val dark = (samples[Zone.ALL]?.level ?: 0f) <= 0.02f
        darkSince = if (!dark) 0L else if (darkSince == 0L) now else darkSince
        val empty = FrameAnalyzer.empty(f, skip = skip) // flat on its own: an even (6, 6, 6) is just above "dark"
        emptySince = if (!empty) 0L else if (emptySince == 0L) now else emptySince
        val bare = empty || FrameAnalyzer.empty(f, anywhere = true, skip = skip)
        bareSince = if (!bare) 0L else if (bareSince == 0L) now else bareSince
        filledSince = if (empty) 0L else if (filledSince == 0L) now else filledSince
        synchronized(lock) {
            move(now, smoothMs)
            for ((zone, sample) in samples) {
                val previous = target[zone] ?: sample
                val current = state[zone] ?: sample
                // Hold a sudden bright target briefly. Never extend the hold on repeated frames.
                if (!softenFlashes || sample.level - current.level < 0.35f) {
                    holdUntil.remove(zone)
                } else if (sample.level - previous.level >= 0.35f && zone !in holdUntil) {
                    holdUntil[zone] = now + 200
                }
                val jump = maxOf(abs(sample.r - previous.r), abs(sample.g - previous.g),
                    abs(sample.b - previous.b), abs(sample.level - previous.level))
                if (!adaptive) fastUntil.remove(zone)
                else if (jump >= 0.45f) fastUntil[zone] = maxOf(now, holdUntil[zone] ?: now) + 300
            }
            target.putAll(samples)
            for ((zone, s) in samples) state.getOrPut(zone) { s }
        }
        frames++
    }

    /** Each zone's smoothed color at [now]. */
    fun snapshot(now: Long, smoothMs: Long): Map<Zone, ZoneColor> = synchronized(lock) {
        move(now, smoothMs)
        HashMap(state)
    }

    /** Moves the colors toward the last frame's for the time since the last move. Under [lock]. */
    private fun move(now: Long, smoothMs: Long) {
        val start = movedAt
        if (now <= start) return
        movedAt = now
        for ((zone, t) in target) {
            // Integrate across both deadlines even if a still picture produces no more frames.
            val from = maxOf(start, holdUntil[zone] ?: start)
            if (now <= from) continue
            val fast = (fastUntil[zone] ?: from).coerceIn(from, now) - from
            val normal = now - from - fast
            val k = if (smoothMs <= 0) 1f else (1 - exp(-fast / 100.0 - normal.toDouble() / smoothMs)).toFloat()
            val p = state[zone] ?: t
            state[zone] = ZoneColor(
                p.r + (t.r - p.r) * k,
                p.g + (t.g - p.g) * k,
                p.b + (t.b - p.b) * k,
                p.level + (t.level - p.level) * k,
            )
        }
    }
}
