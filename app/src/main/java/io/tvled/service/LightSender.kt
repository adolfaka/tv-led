package io.tvled.service

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.tvled.data.Lamp
import io.tvled.data.MatterLight
import io.tvled.matter.Matter
import io.tvled.matter.MatterApi
import io.tvled.yandex.LampCommand
import io.tvled.yandex.YandexApi
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Sends the lights their commands: over the LAN to the lights whose colors go over Matter ([io.tvled.data.Lamp.viaMatter]),
 * through Yandex to the others. A Matter light that doesn't answer misses the command; the next one tries again.
 */
internal class LightSender(private val context: Context, private val lamps: () -> List<Lamp>) {
    /** When each Matter light last failed, to log a failure once a while rather than at every command. */
    private val failedAt = ConcurrentHashMap<Long, Long>()

    /** Throws what [YandexApi.send] throws, for the commands that went through Yandex ([client] null: none go). */
    suspend fun send(client: YandexApi?, commands: List<LampCommand>, transitionMs: Int) {
        val byId = lamps().associateBy { it.id }
        val (local, cloud) = commands.partition { byId[it.id]?.viaMatter == true }
        // How long each way took, for the "What TV LED sees" screen.
        var matterMs: Int? = null
        if (local.isNotEmpty()) {
            val link = withContext(Dispatchers.IO) { Matter.get(context) }
            if (link != null) coroutineScope {
                val from = SystemClock.elapsedRealtime()
                val ok = local.map { c -> async { setLocal(link, byId.getValue(c.id).matter!!, c, transitionMs) } }.awaitAll()
                if (ok.any { it }) matterMs = (SystemClock.elapsedRealtime() - from).toInt()
            }
        }
        var cloudMs: Int? = null
        if (cloud.isNotEmpty() && client != null) {
            val from = SystemClock.elapsedRealtime()
            try {
                withContext(Dispatchers.IO) { client.send(cloud) }
                cloudMs = (SystemClock.elapsedRealtime() - from).toInt()
            } finally {
                Sight.sent(matterMs, cloudMs)
            }
        } else Sight.sent(matterMs, null)
    }

    /** Whether the light took it. */
    private suspend fun setLocal(link: MatterApi, light: MatterLight, c: LampCommand, transitionMs: Int): Boolean =
        runCatching {
            val k = c.temperatureK
            when {
                !c.on -> link.set(light, false, 0, 0, 0, transitionMs)
                c.hsv != null -> link.set(light, true, c.hsv.h, c.hsv.s, c.brightness ?: 100, transitionMs)
                k != null -> link.white(light, k, c.brightness ?: 100, transitionMs)
                else -> Unit // a Yandex scene: AmbientService sends those to Yandex itself
            }
        }.onFailure {
            val now = SystemClock.elapsedRealtime()
            if (now - (failedAt[light.node] ?: 0L) > LOG_EVERY_MS) {
                failedAt[light.node] = now
                Log.w(TAG, "matter ${light.node.toString(16)}: ${it.message}")
            }
        }.isSuccess

    private companion object {
        const val TAG = "LightSender"
        const val LOG_EVERY_MS = 30_000L
    }
}
