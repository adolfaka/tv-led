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

    /**
     * A white of [kelvin] (1700–25000) → Matter's x and y: on the black-body curve (Kim et al.'s fit), which every
     * color light can show, with or without a color temperature of its own.
     */
    fun fromKelvin(kelvin: Int): Pair<Int, Int> {
        val t = kelvin.coerceIn(1700, 25000).toDouble()
        val x = if (t <= 4000) -0.2661239e9 / (t * t * t) - 0.2343589e6 / (t * t) + 0.8776956e3 / t + 0.179910
        else -3.0258469e9 / (t * t * t) + 2.1070379e6 / (t * t) + 0.2226347e3 / t + 0.240390
        val y = when {
            t <= 2222 -> -1.1063814 * x * x * x - 1.34811020 * x * x + 2.18555832 * x - 0.20219683
            t <= 4000 -> -0.9549476 * x * x * x - 1.37418593 * x * x + 2.09137015 * x - 0.16748867
            else -> 3.0817580 * x * x * x - 5.87338670 * x * x + 3.75112997 * x - 0.37001483
        }
        return (x * 65536).roundToInt().coerceIn(0, 65279) to (y * 65536).roundToInt().coerceIn(0, 65279)
    }

    private fun linear(v: Float) = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)

    /** D65 white. */
    private val WHITE = 20544 to 21561
}
