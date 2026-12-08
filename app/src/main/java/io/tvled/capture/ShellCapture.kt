package io.tvled.capture

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import dadb.AdbKeyPair
import dadb.AdbStream
import dadb.Dadb
import io.tvled.engine.Frame
import io.tvled.grabber.Grabber
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/**
 * Capture through the TV's own debugging: connects to adbd at 127.0.0.1:5555 with the app's own key
 * and runs [Grabber] from this APK with shell rights.
 *
 * On the first connection the TV asks "Allow USB debugging?"; the key is remembered after that.
 */
class ShellCapture(
    context: Context,
    private val onFrame: (Frame) -> Unit,
    held: Boolean = false,
    private val onEvent: (Event) -> Unit,
) : Closeable {

    enum class Event { CONNECTING, STREAMING, FAILED }

    private val apk = context.applicationInfo.sourceDir
    private val keyDir = File(context.filesDir, "adb").apply { mkdirs() }
    private val size = displaySize(context)
    @Volatile private var closed = false
    @Volatile private var dadb: Dadb? = null
    @Volatile private var stream: AdbStream? = null
    @Volatile var lastError: String? = null
        private set
    @Volatile private var held = held
    private val wake = Object()

    private val worker = thread(isDaemon = true, name = "ShellCapture") { run() }

    private fun run() {
        var attempt = 0
        while (!closed) {
            try {
                val d = dadb ?: connect()
                // Clean up copies left over from a previous run, or the one just held.
                runCatching { stream?.close() }
                stream = null
                runCatching { d.shell("pkill -f ${Grabber::class.java.name}") }
                if (held) {
                    waitWhileHeld()
                    continue
                }
                val cmd = "CLASSPATH=$apk app_process / ${Grabber::class.java.name} " +
                    "$W $H $FPS ${size.first} ${size.second}"
                val s = d.open("exec:$cmd")
                stream = s
                val src = s.source
                var buf = ByteArray(W * H * 4)
                var announced = false
                while (!closed && !held) {
                    if (src.readInt() != Grabber.MAGIC) throw IOException("frame stream corrupted")
                    val w = src.readInt()
                    val h = src.readInt()
                    if (w <= 0 || h <= 0 || w * h > 4096 * 4096) throw IOException("bad frame size")
                    if (buf.size != w * h * 4) buf = ByteArray(w * h * 4)
                    src.readFully(buf)
                    if (!announced) { onEvent(Event.STREAMING); announced = true; attempt = 0 }
                    onFrame(Frame(w, h, w * 4, 4, buf))
                }
            } catch (e: Exception) {
                if (closed) break
                // Held: the stream was closed on purpose, the connection stays.
                if (held) continue
                lastError = e.message ?: e.javaClass.simpleName
                Log.w(TAG, "capture: $lastError", e)
                onEvent(Event.FAILED)
                cleanup()
                attempt++
                Thread.sleep((1_000L shl attempt.coerceAtMost(4)).coerceAtMost(15_000))
            }
        }
        cleanup()
    }

    private fun connect(): Dadb {
        onEvent(Event.CONNECTING)
        return Dadb.create(HOST, PORT, keys(), CONNECT_TIMEOUT_MS, 0).also { dadb = it }
    }

    /**
     * Holds the capture (true) or lets it go on. While held no grabber runs and the screen isn't touched: on a Yandex
     * TV any capture of the screen freezes video that the chip's decoder draws on its own (VK Video, SmartTube), so
     * a pause that needs no picture (the TV asleep, an app with a scene) holds it. The connection stays for [query].
     */
    fun hold(on: Boolean) {
        if (held == on) return
        held = on
        if (on) runCatching { stream?.close() }
        synchronized(wake) { wake.notifyAll() }
    }

    private fun waitWhileHeld() = synchronized(wake) {
        while (held && !closed) wake.wait()
    }

    private fun keys(): AdbKeyPair {
        val priv = File(keyDir, "adbkey")
        val pub = File(keyDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) AdbKeyPair.generate(priv, pub)
        return AdbKeyPair.read(priv, pub)
    }

    /** Runs a shell command on the TV over the same debugging connection; null when not connected. */
    fun query(command: String): String? =
        runCatching { dadb?.shell(command)?.output }.getOrNull()

    private fun cleanup() {
        runCatching { stream?.close() }
        stream = null
        runCatching { dadb?.close() }
        dadb = null
    }

    override fun close() {
        closed = true
        cleanup()
        synchronized(wake) { wake.notifyAll() }
    }

    companion object {
        private const val TAG = "ShellCapture"
        private const val HOST = "127.0.0.1"
        private const val PORT = 5555
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val W = 160
        private const val H = 90
        private const val FPS = 12

        private fun displaySize(context: Context): Pair<Int, Int> {
            val d = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            d.getRealMetrics(m)
            return maxOf(m.widthPixels, m.heightPixels) to minOf(m.widthPixels, m.heightPixels)
        }
    }
}
