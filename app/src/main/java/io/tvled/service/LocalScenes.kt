package io.tvled.service

import io.tvled.data.PauseScene

/** What a light shows for a moment of a scene: a color, or a white of some temperature; [brightness] in %. */
internal sealed interface Look {
    val brightness: Int

    data class Color(val hue: Int, val saturation: Int, override val brightness: Int) : Look
    data class White(val kelvin: Int, override val brightness: Int) : Look
}

/**
 * A scene TV LED plays on a Matter light itself, without the cloud: [looks] in a loop, each held [stepMs] and
 * faded into over the same time. [flicker] (in % of brightness) makes each step a little brighter or dimmer, as
 * a flame. A scene of one look without flicker is set once.
 */
internal data class LocalScene(val looks: List<Look>, val stepMs: Long, val flicker: Int = 0) {
    val still: Boolean get() = looks.size == 1 && flicker == 0

    /** The look of step [n]. Flicker comes from [n] alone, so a scene plays the same every time. */
    fun at(n: Long): Look {
        val look = looks[(n % looks.size).toInt()]
        if (flicker == 0) return look
        val shift = ((n * 7919 + 13) % (2 * flicker + 1)).toInt() - flicker
        val b = (look.brightness + shift).coerceIn(1, 100)
        return when (look) {
            is Look.Color -> look.copy(brightness = b)
            is Look.White -> look.copy(brightness = b)
        }
    }
}

/**
 * TV LED's own scenes for lights on Matter, one for each [PauseScene]. They're TV LED's, made for a light of one
 * color (a strip on Matter takes one color at a time): not copies of the effects the Yandex strip plays.
 */
internal object LocalScenes {
    private fun c(hue: Int, saturation: Int, brightness: Int) = Look.Color(hue, saturation, brightness)

    fun of(p: PauseScene): LocalScene? = when (p) {
        PauseScene.AS_STOP -> null
        PauseScene.WHITE -> LocalScene(listOf(Look.White(p.whiteK ?: 4000, 100)), 1_000)
        // Deep blues and violets, slowly.
        PauseScene.GAMING -> LocalScene(listOf(c(265, 100, 80), c(230, 100, 75), c(195, 100, 75), c(290, 100, 80)), 3_000)
        // A dim warm glow.
        PauseScene.NIGHT -> LocalScene(listOf(c(25, 90, 6)), 1_000)
        // Warm, a little unsteady.
        PauseScene.CANDLE -> LocalScene(listOf(c(30, 95, 45), c(26, 95, 40)), 350, flicker = 12)
        // Pinks and reds, breathing.
        PauseScene.ROMANCE -> LocalScene(listOf(c(340, 80, 45), c(355, 85, 32), c(325, 70, 40)), 4_000)
        // Bright neutral white.
        PauseScene.READING -> LocalScene(listOf(Look.White(4500, 100)), 1_000)
        // Quick jumps around the color wheel.
        PauseScene.PARTY -> LocalScene((0 until 360 step 60).map { c(it, 100, 100) }, 900)
        // Greens, teals and a violet, drifting.
        PauseScene.NORTHERN -> LocalScene(
            listOf(c(150, 90, 60), c(170, 85, 55), c(200, 80, 50), c(270, 70, 45), c(185, 85, 55)), 3_500,
        )
        // Soft pastels.
        PauseScene.FAIRY -> LocalScene(listOf(c(300, 45, 55), c(200, 40, 55), c(50, 40, 60), c(260, 40, 50)), 3_000)
        // Magenta, gold and turquoise.
        PauseScene.MIRACLE -> LocalScene(listOf(c(290, 90, 60), c(45, 85, 70), c(190, 80, 60)), 2_500)
        // Red, green and gold in turn.
        PauseScene.CHRISTMAS -> LocalScene(listOf(c(0, 100, 70), c(120, 100, 60), c(40, 90, 75)), 1_800)
        // The whole rainbow, step by step.
        PauseScene.SNAKE -> LocalScene((0 until 360 step 30).map { c(it, 100, 80) }, 700)
    }
}
