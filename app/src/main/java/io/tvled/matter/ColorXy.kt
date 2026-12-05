package io.tvled.matter

import kotlin.math.pow
import kotlin.math.roundToInt

/** CIE 1931 xy for lights that take no hue and saturation (Color Control without the HS feature). */
internal object ColorXy {
    /** [hue] 0–360 and [saturation] 0–100 at full brightness → Matter's x and y (0–65279, as 1/65536). */
    fun fromHs(hue: Int, saturation: Int): Pair<Int, Int> {
        val s = saturation.coerceIn(0, 100) / 100f
        val h = hue.mod(360) / 60f
        val c = s
        val x = c * (1 - kotlin.math.abs(h % 2 - 1))
        val m = 1 - c
        val (r1, g1, b1) = when (h.toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = linear(r1 + m); val g = linear(g1 + m); val b = linear(b1 + m)
        val bigX = 0.4124f * r + 0.3576f * g + 0.1805f * b
        val bigY = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val bigZ = 0.0193f * r + 0.1192f * g + 0.9505f * b
        val sum = bigX + bigY + bigZ
        if (sum <= 0f) return WHITE
        return (bigX / sum * 65536).roundToInt().coerceIn(0, 65279) to (bigY / sum * 65536).roundToInt().coerceIn(0, 65279)
    }

    private fun linear(v: Float) = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)

    /** D65 white. */
    private val WHITE = 20544 to 21561
}
