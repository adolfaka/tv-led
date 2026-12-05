package io.tvled.grabber

import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.ImageReader
import android.os.IBinder
import android.os.SystemClock
import android.view.Surface
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException

/**
 * A separate process the app starts through the TV's debugging:
 *   CLASSPATH=<apk> app_process / io.tvled.grabber.Grabber <w> <h> <fps> <srcW> <srcH>
 *
 * It runs with shell rights: mirrors the screen into a small surface (as scrcpy does)
 * and writes RGBA frames to stdout: [MAGIC][w][h][w*h*4 bytes]. When stdout closes, it exits.
 *
 * Needed where the system has no MediaProjection consent dialog (Yandex TVs).
 */
object Grabber {
    const val MAGIC = 0x414D4231 // "AMB1"

    @JvmStatic
    fun main(args: Array<String>) {
        val w = args.getOrNull(0)?.toIntOrNull() ?: 160
        val h = args.getOrNull(1)?.toIntOrNull() ?: 90
        val fps = (args.getOrNull(2)?.toIntOrNull() ?: 12).coerceIn(1, 30)
        val srcW = args.getOrNull(3)?.toIntOrNull() ?: 1920
        val srcH = args.getOrNull(4)?.toIntOrNull() ?: 1080

        val out = DataOutputStream(BufferedOutputStream(FileOutputStream(FileDescriptor.out), 1 shl 16))
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        val display = Mirror.create(reader.surface, srcW, srcH, w, h)
        val frame = ByteArray(w * h * 4)
        val period = 1000L / fps
        try {
            while (true) {
                val started = SystemClock.uptimeMillis()
                val image = reader.acquireLatestImage()
                if (image != null) {
                    try {
                        val plane = image.planes[0]
                        val buf = plane.buffer
                        val rowBytes = w * 4
                        for (y in 0 until h) {
                            buf.position(y * plane.rowStride)
                            buf.get(frame, y * rowBytes, rowBytes)
                        }
                    } finally {
                        image.close()
                    }
                    out.writeInt(MAGIC)
                    out.writeInt(w)
                    out.writeInt(h)
                    out.write(frame)
                    out.flush()
                }
                val left = period - (SystemClock.uptimeMillis() - started)
                if (left > 0) Thread.sleep(left)
            }
        } catch (e: IOException) {
            // the app closed the stream: a normal exit
        } finally {
            Mirror.destroy(display)
            reader.close()
        }
        System.exit(0)
    }
}

/** SurfaceControl's hidden API through reflection (the same trick scrcpy uses). */
private object Mirror {
    private val sc = Class.forName("android.view.SurfaceControl")

    fun create(surface: Surface, srcW: Int, srcH: Int, w: Int, h: Int): IBinder {
        val token = sc.getMethod("createDisplay", String::class.java, Boolean::class.javaPrimitiveType)
            .invoke(null, "tv-led", false) as IBinder
        sc.getMethod("openTransaction").invoke(null)
        try {
            sc.getMethod("setDisplaySurface", IBinder::class.java, Surface::class.java)
                .invoke(null, token, surface)
            sc.getMethod(
                "setDisplayProjection", IBinder::class.java, Int::class.javaPrimitiveType,
                Rect::class.java, Rect::class.java,
            ).invoke(null, token, 0, Rect(0, 0, srcW, srcH), Rect(0, 0, w, h))
            sc.getMethod("setDisplayLayerStack", IBinder::class.java, Int::class.javaPrimitiveType)
                .invoke(null, token, 0)
        } finally {
            sc.getMethod("closeTransaction").invoke(null)
        }
        return token
    }

    fun destroy(token: IBinder) {
        runCatching { sc.getMethod("destroyDisplay", IBinder::class.java).invoke(null, token) }
    }
}
