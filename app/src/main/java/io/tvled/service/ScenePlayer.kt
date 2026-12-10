package io.tvled.service

import io.tvled.data.Lamp
import io.tvled.data.MatterLight
import io.tvled.data.PauseScene
import io.tvled.matter.MatterApi
import io.tvled.yandex.LampCommand
import io.tvled.yandex.YandexApi
import io.tvled.yandex.YandexIot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A pause scene on the lights: who plays it how, for the backlight's pauses and for a try from the settings. */
internal object ScenePlayer {
    /** A still local scene (Night, White…) is set again this often, in case a light missed it. */
    private const val STILL_AGAIN_MS = 20_000L

    /**
     * The Matter lights that play TV LED's own [own] scene, the commands for Yandex's scenes ([cloud]), and the lights
     * that can't play it ([rest]: only in the cloud, without that scene): they do what *On stop* says.
     */
    class Plan(val own: List<MatterLight>, val cloud: List<LampCommand>, val rest: List<Lamp>)

    /**
     * Who plays [pause]: a light set to TV LED's scenes (and one on Matter alone) plays them over Matter; a white is
     * set over Matter wherever it can be; without Yandex ([withCloud] false) every Matter light plays TV LED's. Yandex
     * refuses a scene a light hasn't got ([scenes]: each light's, as Yandex lists them), and with it the whole
     * request: such a light on Matter plays TV LED's own scene, one only in the cloud does what *On stop* says.
     */
    fun plan(pause: PauseScene, lamps: List<Lamp>, withCloud: Boolean, scenes: Map<String, List<String>>): Plan {
        val white = pause.whiteK
        val lacks = { l: Lamp -> white == null && scenes[l.id]?.contains(pause.scene) == false }
        val (own, cloud) = lamps.partition { it.viaMatter && (it.ownScenes || white != null || !withCloud || lacks(it)) }
        val commands = if (!withCloud) emptyList() else cloud.filter { it.inYandex && !lacks(it) }.map {
            if (white != null) LampCommand(it.id, on = true, temperatureK = white, brightness = 100)
            else LampCommand(it.id, on = true, scene = pause.scene)
        }
        val rest = if (!withCloud) emptyList() else cloud.filter { it.inYandex && lacks(it) }
        return Plan(own.mapNotNull { it.matter }, commands, rest)
    }

    /**
     * Sends Yandex's scenes, within 6 s: null when that ran out. One light that refuses must not keep the scene from
     * the others: then each goes alone.
     */
    suspend fun sendCloud(client: YandexApi, commands: List<LampCommand>): Result<Unit>? = withTimeoutOrNull(6_000) {
        runCatching { withContext(Dispatchers.IO) { client.send(commands) } }.recoverCatching { e ->
            if (e !is YandexIot.HttpError || e.unauthorized || commands.size == 1) throw e
            val alone = commands.map { c -> runCatching { withContext(Dispatchers.IO) { client.send(listOf(c)) } } }
            if (alone.all { it.isFailure }) throw e
        }
    }

    /**
     * Plays [scene] on [lights] until cancelled, no brighter than [cap] says (in %), each at its [share] of that
     * ([Lamp.brightness]).
     */
    suspend fun play(link: MatterApi, scene: LocalScene, lights: List<MatterLight>, share: (MatterLight) -> Int, cap: () -> Int) {
        var n = 0L
        while (true) {
            val look = scene.at(n++)
            val top = minOf(look.brightness, cap())
            val t = if (scene.still) 1_000 else scene.stepMs.toInt()
            coroutineScope {
                lights.map { l ->
                    async {
                        val b = (top * share(l) / 100).coerceAtLeast(1)
                        runCatching {
                            when (look) {
                                is Look.Color -> link.set(l, true, look.hue, look.saturation, b, t)
                                is Look.White -> link.white(l, look.kelvin, b, t)
                            }
                        }
                    }
                }.awaitAll()
            }
            delay(if (scene.still) STILL_AGAIN_MS else scene.stepMs)
        }
    }
}
