package io.tvled.capture

import android.annotation.SuppressLint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import io.tvled.engine.Frame
import java.io.Closeable

/**
 * Mirrors the screen into a small virtual display (160×90) and hands out at most [maxFps] frames a second.
 * The GPU does the scaling, so the CPU only sees about 14 thousand pixels a frame.
 */
class ScreenCapture(
    projection: MediaProjection,
    private val maxFps: Int = 12,
    private val onFrame: (Frame) -> Unit,
) : Closeable {
    private val thread = HandlerThread("ScreenCapture").apply { start() }
    private val handler = Handler(thread.looper)
    @SuppressLint("WrongConstant")
    private val reader = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 2)
    private val display: VirtualDisplay
    private var buffer = ByteArray(0)
    private var lastAt = 0L

    init {
        reader.setOnImageAvailableListener({ r ->
            val image = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                val now = SystemClock.elapsedRealtime()
                if (now - lastAt < 1000L / maxFps) return@setOnImageAvailableListener
                lastAt = now
                val plane = image.planes[0]
                val buf = plane.buffer
                buf.rewind()
                if (buffer.size != buf.remaining()) buffer = ByteArray(buf.remaining())
                buf.get(buffer)
                onFrame(Frame(image.width, image.height, plane.rowStride, plane.pixelStride, buffer))
            } finally {
                image.close()
            }
        }, handler)
        display = projection.createVirtualDisplay(
            "tv-led", WIDTH, HEIGHT, 160,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, handler,
        )
    }

    override fun close() {
        display.release()
        handler.post {
            reader.close()
            thread.quitSafely()
        }
    }

    private companion object {
        const val WIDTH = 160
        const val HEIGHT = 90
    }
}
