package io.tvled.service

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.tvled.data.Lamp
import io.tvled.matter.MatterLink
import io.tvled.yandex.LampCommand
import io.tvled.yandex.YandexIot
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Sends the lights their commands: colors and "off" over Matter to the lights linked to it, everything else
 * (scenes, white temperatures, lights without Matter) through Yandex. A light Matter fails for gets that command
 * through Yandex and stays on Yandex for [DOWN_MS].
 */
internal class LightSender(private val context: Context, private val lamps: () -> List<Lamp>) {
    private val downUntil = ConcurrentHashMap<String, Long>()

    /** Throws what [YandexIot.send] throws, for the commands that went through Yandex. */
    suspend fun send(client: YandexIot, commands: List<LampCommand>, transitionMs: Int) {
        val byId = lamps().associateBy { it.id }
        val now = SystemClock.elapsedRealtime()
        val local = commands.filter { c ->
            goesOverMatter(c, byId[c.id]) && (downUntil[c.id] ?: 0L) <= now
        }
        val link = if (local.isEmpty()) null else withContext(Dispatchers.IO) { MatterLink.get(context) }
        val failed = if (link == null) local else coroutineScope {
            local.map { c ->
                async {
                    val light = byId.getValue(c.id).matter!!
                    runCatching {
                        link.set(light, c.on, c.hsv?.h ?: 0, c.hsv?.s ?: 0, c.brightness ?: 100, transitionMs)
                    }.onFailure {
                        Log.w(TAG, "matter ${light.node.toString(16)}: ${it.message}; through Yandex for ${DOWN_MS / 1000} s")
                    }.exceptionOrNull()?.let { c }
                }
            }.awaitAll().filterNotNull()
        }
        failed.forEach { downUntil[it.id] = now + DOWN_MS }
        val cloud = commands.filter { it !in local } + failed
        if (cloud.isNotEmpty()) withContext(Dispatchers.IO) { client.send(cloud) }
    }

    private companion object {
        const val TAG = "LightSender"
        const val DOWN_MS = 30_000L
    }
}

/** Matter takes a color (or "off") for a light linked to it; scenes and white temperatures stay with Yandex. */
internal fun goesOverMatter(c: LampCommand, lamp: Lamp?): Boolean =
    lamp?.matter != null && c.scene == null && c.temperatureK == null && (c.hsv != null || !c.on)
