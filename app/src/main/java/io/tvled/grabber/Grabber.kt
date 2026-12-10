package io.tvled.grabber

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.view.Surface
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer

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
        if (args.getOrNull(5) == "shot") return shots(out, w, h, fps, srcW, srcH)
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        // The system draws the mirror at the screen's pace (each video frame), whatever we read: every image is
        // taken and given back at once, or the queue fills up and the system waits for it, and video stutters.
        val thread = HandlerThread("mirror").apply { start() }
        val lock = Object()
        val frame = ByteArray(w * h * 4)
        val sending = ByteArray(w * h * 4)
        val period = 1000L / fps
        var fresh = false
        // Frames are taken on a schedule (each period after the last deadline, not after the last copy): images come
        // at the screen's pace, so "a period since the last copy" would slip to the next image after it each time.
        var next = 0L
        reader.setOnImageAvailableListener({ r ->
            val image = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                val now = SystemClock.uptimeMillis()
                if (now >= next) synchronized(lock) {
                    val plane = image.planes[0]
                    val buf = plane.buffer
                    val rowBytes = w * 4
                    for (y in 0 until h) {
                        buf.position(y * plane.rowStride)
                        buf.get(frame, y * rowBytes, rowBytes)
                    }
                    // After a still picture (no images for a while) the schedule starts again from now.
                    next = if (now - next > period) now + period else next + period
                    fresh = true
                    lock.notify()
                }
            } finally {
                image.close()
            }
        }, Handler(thread.looper))
        val display = Mirror.create(reader.surface, srcW, srcH, w, h)
        try {
            while (true) {
                // Each taken frame goes out at once. Copied out first: a slow reader of our output must not hold up
                // the mirror's images.
                synchronized(lock) {
                    while (!fresh) lock.wait()
                    frame.copyInto(sending)
                    fresh = false
                }
                out.writeInt(MAGIC)
                out.writeInt(w)
                out.writeInt(h)
                out.write(sending)
                out.flush()
            }
        } catch (e: IOException) {
            // the app closed the stream: a normal exit
        } finally {
            Mirror.destroy(display)
            reader.close()
            thread.quitSafely()
        }
        System.exit(0)
    }
}

/**
 * A small screenshot every frame period instead of a mirror: the system draws the screen for us only when we ask,
 * and keeps no second display (which, on a Yandex TV, holds up video).
 */
private fun shots(out: DataOutputStream, w: Int, h: Int, fps: Int, srcW: Int, srcH: Int) {
    val sc = Class.forName("android.view.SurfaceControl")
    val shot = sc.getMethod(
        "screenshot", Rect::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
    )
    val frame = ByteBuffer.allocate(w * h * 4)
    val period = 1000L / fps
    try {
        while (true) {
            val started = SystemClock.uptimeMillis()
            val bmp = shot.invoke(null, Rect(0, 0, srcW, srcH), w, h, 0) as Bitmap?
            if (bmp != null) {
                val soft = if (bmp.config == Bitmap.Config.ARGB_8888) bmp else bmp.copy(Bitmap.Config.ARGB_8888, false)
                frame.clear()
                soft.copyPixelsToBuffer(frame)
                if (soft !== bmp) soft.recycle()
                bmp.recycle()
                out.writeInt(Grabber.MAGIC)
                out.writeInt(w)
                out.writeInt(h)
                out.write(frame.array())
                out.flush()
            }
            val left = period - (SystemClock.uptimeMillis() - started)
            if (left > 0) Thread.sleep(left)
        }
    } catch (e: IOException) {
        // the app closed the stream: a normal exit
    }
    System.exit(0)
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
