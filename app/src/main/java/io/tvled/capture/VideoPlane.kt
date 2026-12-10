package io.tvled.capture

/**
 * Whether video on screen goes to the chip's video plane in a way any capture would freeze, from
 * `dumpsys SurfaceFlinger` (read through the TV's debugging).
 *
 * On a Yandex TV (Amlogic) a player's `SurfaceView` that the decoder fills directly is shown on the video plane:
 * `uvm-dma` in the hardware composer's "Present layers". Capturing such a screen makes the GPU read the decoder's
 * buffer, and the video stops. A secure layer (DRM, Apple TV) is never read for an ordinary capture, so it doesn't
 * freeze, only comes out black ([State.SECURE]); an app that draws video itself (Soap4u, SmartTube with its Ambilight fix) has no `uvm-dma` at all.
 *
 * A player makes its video surface about 2.5 s before the first frame, and `uvm-dma` comes with that frame: too late
 * to stop the capture. So a new `SurfaceView` without a buffer ([State.PENDING]) already means "stop".
 */
object VideoPlane {
    enum class State(
        /** A capture now would freeze the video (or meet its first frame): it must be held. */
        val freezes: Boolean,
    ) {
        /** No video surface, or one the capture can read safely. */
        NONE(false),
        /** A video surface waits for its first frame: it may land on the video plane. */
        PENDING(true),
        /** Video on the video plane, not secure: a capture would freeze it. */
        OPEN(true),
        /**
         * Protected video (DRM, Apple TV) on the video plane: the capture doesn't freeze it, but gets only black.
         * Apple TV also plays such previews in its menus, so this alone isn't a pause: black frames with it are.
         */
        SECURE(false),
    }

    /**
     * The cheap list of layers first (about 40 ms on the TV); the full dump (about 150 ms) only when some layer is a
     * `SurfaceView`, and only the lines that matter: each layer's header, flags and buffer, and the plane's type.
     */
    const val QUERY = "dumpsys SurfaceFlinger --list | grep -q 'SurfaceView' && " +
        "dumpsys SurfaceFlinger | grep -E '^\\+ [A-Za-z]*Layer \\(|flags=0x|activeBuffer=|uvm-dma'"

    // + BufferQueueLayer (SurfaceView - com.vk.tv/com.vk.tv.presentation.base.TvMainActivity#0)
    private val header = Regex("""^\+ [A-Za-z]*Layer \((.*)\)\s*$""")
    private val flags = Regex("""\bflags=0x([0-9a-fA-F]+)""")
    // activeBuffer=[1920x1080:1920,Unknown 0x000011]; without a buffer: activeBuffer=[   0x   0:   0,Unknown/None]
    private val buffer = Regex("""activeBuffer=\[\s*(\d+)x""")

    /** `layer_state_t` flags. */
    private const val HIDDEN = 0x01
    private const val SECURE = 0x80

    private class Surface(var flags: Int = 0, var buffer: Boolean = false) {
        val secure get() = flags and SECURE != 0
        val hidden get() = flags and HIDDEN != 0
    }

    fun parse(dump: String): State {
        var uvm = false
        val surfaces = ArrayList<Surface>()
        var current: Surface? = null
        for (line in dump.lineSequence()) {
            val name = header.find(line)?.groupValues?.get(1)
            if (name != null) {
                // "Background for -SurfaceView - …" is the black under it, not a surface of its own.
                current = if (name.startsWith("SurfaceView")) Surface().also(surfaces::add) else null
                continue
            }
            if ("uvm-dma" in line) uvm = true
            val s = current ?: continue
            flags.find(line)?.let { s.flags = it.groupValues[1].toLong(16).toInt() }
            buffer.find(line)?.let { s.buffer = it.groupValues[1].toInt() > 0 }
        }
        val shown = surfaces.filter { !it.hidden }
        val secure = shown.any { it.secure && it.buffer }
        return when {
            // The plane is busy and no secure video could be on it: it's the open kind.
            uvm && !secure -> State.OPEN
            shown.any { !it.secure && !it.buffer } -> State.PENDING
            uvm -> State.SECURE
            else -> State.NONE
        }
    }
}
