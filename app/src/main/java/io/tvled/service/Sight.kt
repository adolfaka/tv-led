package io.tvled.service

import io.tvled.engine.Box
import io.tvled.engine.Frame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What TV LED sees, for the window over the screen ([Overlay]): the capture's last picture, its pace and how fast
 * the lights answer. In memory only, dropped on stop: nothing leaves the TV.
 */
object Sight {
    /** A small copy of a captured frame, at most [SHOT_WIDTH] wide, with the part the colors come from. */
    class Shot(val width: Int, val height: Int, val pixels: IntArray, val content: Box?)

    data class State(
        /** The capture is held: the screen has video it would freeze, an HDMI input, or an app with a scene. */
        val held: Boolean = false,
        val fps: Int = 0,
        /** When the last frame came (elapsed realtime; 0: none yet). Frames come only when the picture changes. */
        val frameAt: Long = 0L,
        /** How long the last colors took to reach the lights on Matter and through Yandex. */
        val matterMs: Int? = null,
        val cloudMs: Int? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Whether TV LED's own activity is on screen: the window over the screen isn't needed there. */
    @Volatile var isOpen = false

    @Volatile private var shot: Shot? = null
    private var shotAt = 0L
    private var counted = 0
    private var countFrom = 0L
    private var lastFrame = 0L

    fun started() {
        stopped()
        shotAt = 0L
        counted = 0
        countFrom = 0L
        lastFrame = 0L
    }

    /** The capture is gone: the backlight stopped. Its picture goes too. */
    fun stopped() {
        shot = null
        _state.value = State()
    }

    /** The last picture. */
    fun latest(): Shot? = shot

    /** On the capture's thread, for every frame: counts it, and keeps a small copy twice a second. */
    fun onFrame(f: Frame, content: Box?, now: Long) {
        // After a gap (a still picture, a pause) the count starts again: frames come only when the picture changes.
        if (countFrom == 0L || now - lastFrame > 1_000) {
            countFrom = now
            counted = 0
        }
        lastFrame = now
        counted++
        if (now - countFrom >= 1_000) {
            val fps = (counted * 1_000 / (now - countFrom)).toInt()
            counted = 0
            countFrom = now
            _state.update { it.copy(fps = fps, frameAt = now) }
        } else if (_state.value.frameAt == 0L || now - _state.value.frameAt > 1_000) {
            _state.update { it.copy(frameAt = now) }
        }
        if (now - shotAt < SHOT_EVERY_MS) return
        shotAt = now
        val step = maxOf(1, (f.width + SHOT_WIDTH - 1) / SHOT_WIDTH)
        val w = f.width / step
        val h = f.height / step
        val px = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * step * f.rowStride
            for (x in 0 until w) {
                val i = row + x * step * f.pixelStride
                val r = f.data[i].toInt() and 0xFF
                val g = f.data[i + 1].toInt() and 0xFF
                val b = f.data[i + 2].toInt() and 0xFF
                px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        shot = Shot(w, h, px, content?.let { Box(it.x0 / step, it.y0 / step, it.x1 / step, it.y1 / step) })
    }

    fun held(on: Boolean) = _state.update { it.copy(held = on) }

    fun sent(matterMs: Int?, cloudMs: Int?) = _state.update {
        it.copy(matterMs = matterMs ?: it.matterMs, cloudMs = cloudMs ?: it.cloudMs)
    }

    private const val SHOT_WIDTH = 160
    private const val SHOT_EVERY_MS = 500L
}
