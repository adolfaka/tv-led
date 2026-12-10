package io.tvled.videolab

import android.app.Activity
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Plays a clip, looped and without sound, in one way of [Mode] and writes once a second what it saw to `lab.log`
 * in its files on shared storage (TV LED's own TV keeps apps out of logcat). Started by tools/videolab.py:
 *
 *     am start -S -n io.tvled.videolab/.LabActivity --es mode texture --es clip 1080p.mp4
 *
 * The clip comes from the same folder (`/sdcard/Android/data/io.tvled.videolab/files`).
 */
class LabActivity : Activity() {
    private enum class Mode {
        /** The decoder straight into a SurfaceView: the chip's video plane, as VK Video does. */
        SURFACE,
        /** Into a TextureView: drawn by the app's own window, as SmartTube with its Ambilight fix. */
        TEXTURE,
        /** A TextureView, and the app reads a small copy of each second's frame itself. */
        READBACK,
        /** A SurfaceView marked secure, as players of DRM video do. */
        SECURE,
    }

    private lateinit var mode: Mode
    private lateinit var clip: File
    private lateinit var log: File
    private var texture: TextureView? = null
    private var player: Player? = null
    private val main = Handler(Looper.getMainLooper())
    private val rendered = AtomicInteger()
    private val updated = AtomicInteger()
    private val started = SystemClock.elapsedRealtime()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = Mode.valueOf((intent.getStringExtra("mode") ?: "surface").uppercase())
        val dir = getExternalFilesDir(null) ?: filesDir
        clip = File(dir, intent.getStringExtra("clip") ?: "1080p.mp4")
        log = File(dir, "lab.log").apply { writeText("mode=${mode.name.lowercase()} clip=${clip.name}\n") }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(view())
        main.postDelayed(::tick, 1_000)
    }

    private fun view(): View = when (mode) {
        Mode.SURFACE, Mode.SECURE -> SurfaceView(this).apply {
            if (mode == Mode.SECURE) setSecure(true)
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) = play(holder.surface)
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                override fun surfaceDestroyed(holder: SurfaceHolder) = stop()
            })
        }
        Mode.TEXTURE, Mode.READBACK -> TextureView(this).also { texture = it }.apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) = play(Surface(st))
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    stop()
                    return true
                }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                    updated.incrementAndGet()
                }
            }
        }
    }

    private fun play(surface: Surface) {
        stop()
        player = Player(clip, surface, main) { rendered.incrementAndGet() }.also { it.start() }
    }

    private fun stop() {
        player?.finish()
        player = null
    }

    /**
     * One line a second: `t` (ms since start), frames the decoder rendered and frames the TextureView got in that
     * second, and with [Mode.READBACK] how long a 160×90 copy took and its mean brightness (0–255).
     */
    private fun tick() {
        val line = StringBuilder("t=${SystemClock.elapsedRealtime() - started}")
        line.append(" rendered=${rendered.getAndSet(0)}")
        if (texture != null) line.append(" updated=${updated.getAndSet(0)}")
        if (mode == Mode.READBACK) texture?.let { view ->
            val t0 = System.nanoTime()
            val bitmap = view.getBitmap(160, 90)
            val ms = (System.nanoTime() - t0) / 1_000_000.0
            if (bitmap != null) {
                val px = IntArray(160 * 90)
                bitmap.getPixels(px, 0, 160, 0, 0, 160, 90)
                bitmap.recycle()
                val mean = px.sumOf { maxOf(it shr 16 and 0xFF, it shr 8 and 0xFF, it and 0xFF) } / px.size
                line.append(" readback_ms=${"%.1f".format(Locale.ROOT, ms)} mean=$mean")
            }
        }
        player?.error?.let { line.append(" error=$it") }
        log.appendText(line.append('\n').toString())
        main.postDelayed(::tick, 1_000)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        stop()
        super.onDestroy()
    }
}

/** Decodes [clip] into [surface] at its own pace, over and over, until [finish]. */
private class Player(
    private val clip: File,
    private val surface: Surface,
    private val main: Handler,
    private val onRendered: () -> Unit,
) : Thread("lab-player") {
    @Volatile private var running = true
    @Volatile var error: String? = null
        private set

    fun finish() {
        running = false
        join(2_000)
    }

    override fun run() {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(clip.path)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
            }
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.setOnFrameRenderedListener({ _, _, _ -> onRendered() }, main)
            decoder.configure(format, surface, null, 0)
            decoder.start()
            loop(extractor, decoder)
        } catch (e: Exception) {
            error = e.javaClass.simpleName + ": " + e.message?.replace(' ', '_')
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }

    private fun loop(extractor: MediaExtractor, codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        val start = System.nanoTime()
        var base = 0L // µs of the clip played in earlier rounds
        var last = 0L
        var inputDone = false
        while (running) {
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o < 0) continue
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                codec.releaseOutputBuffer(o, false)
                codec.flush()
                extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                base += last + FRAME_US
                inputDone = false
                continue
            }
            last = info.presentationTimeUs
            val wait = (start + (base + last) * 1_000 - System.nanoTime()) / 1_000_000
            if (wait > 0) sleep(wait)
            codec.releaseOutputBuffer(o, true)
        }
    }

    private companion object {
        const val FRAME_US = 33_333L
    }
}
