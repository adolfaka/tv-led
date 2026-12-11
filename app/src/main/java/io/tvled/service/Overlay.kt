package io.tvled.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.text.TextPaint
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import io.tvled.data.Zone
import io.tvled.engine.Area

/**
 * A small window in a corner over every app, while the backlight runs and *Window over the screen* is on: the
 * picture TV LED captures now, with its zones, and what the backlight does. It takes no keys (the remote stays with
 * the app under it) and is secure, so the capture sees it black; the colors leave its place out ([area]).
 * Main thread only.
 */
internal class Overlay(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private var view: SightView? = null

    /** Where it is on screen, in fractions of the screen; null while it's not shown. */
    @Volatile var area: Area? = null
        private set

    val shown get() = view != null

    fun show() {
        if (view != null) return
        val v = SightView(context)
        val density = context.resources.displayMetrics.density
        val w = (WIDTH_DP * density).toInt()
        val h = v.heightFor(w)
        val margin = (MARGIN_DP * density).toInt()
        val lp = WindowManager.LayoutParams(
            w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = margin
            y = margin
            title = "TV LED"
        }
        runCatching { wm.addView(v, lp) }.onFailure {
            Log.w(TAG, "can't show the window: $it")
            return
        }
        view = v
        val (sw, sh) = screenSize()
        // A little more than the window itself: the mirror's scaling smears its edges.
        val slack = (SLACK_DP * density)
        area = Area(
            ((sw - margin - w - slack) / sw).coerceIn(0f, 1f), ((margin - slack) / sh).coerceIn(0f, 1f),
            ((sw - margin + slack) / sw).coerceIn(0f, 1f), ((margin + h + slack) / sh).coerceIn(0f, 1f),
        )
    }

    fun hide() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null
        area = null
    }

    fun update(shot: Sight.Shot?, zones: List<Zone>, title: String, good: Boolean, line: String, dim: Boolean) {
        val v = view ?: return
        v.picture(shot, zones)
        v.self = area
        v.title = title
        v.good = good
        v.line = line
        v.dim = dim
        v.invalidate()
    }

    private fun screenSize(): Pair<Float, Float> {
        val d = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        d.getRealMetrics(m)
        return maxOf(m.widthPixels, m.heightPixels).toFloat() to minOf(m.widthPixels, m.heightPixels).toFloat()
    }

    private companion object {
        const val TAG = "Overlay"
        const val WIDTH_DP = 260
        const val MARGIN_DP = 24
        const val SLACK_DP = 4f
    }
}

/** Each zone's outline in the window's picture. */
internal fun zoneArgb(z: Zone): Int = when (z) {
    Zone.ALL -> 0xFFECEEF3.toInt()
    Zone.LEFT -> 0xFF7DD3FC.toInt()
    Zone.RIGHT -> 0xFFFBBF24.toInt()
    Zone.TOP -> 0xFFC4B5FD.toInt()
    Zone.BOTTOM -> 0xFF4CD68A.toInt()
}

private class SightView(context: Context) : View(context) {
    private var shot: Sight.Shot? = null
    /** The zones' outlines in the picture's pixels, with their colors. */
    private var outlines: List<Pair<Int, io.tvled.engine.Box>> = emptyList()
    private var zones: List<Zone> = emptyList()

    /**
     * Where this window is on screen. The capture sees it black (it's secure, or the picture would hold itself
     * over and over), so that place in the picture is drawn as the window, not as a black hole.
     */
    var self: Area? = null
    var title = ""
    var good = false
    var line = ""
    var dim = false

    private val d = resources.displayMetrics.density
    private val pad = 10 * d
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE60B0C10.toInt() }
    private val black = Paint().apply { color = 0xFF050608.toInt() }
    private val own = Paint().apply { color = 0xFF1B1E26.toInt() }
    private val ownEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1 * d
        color = 0x66FFFFFF
    }
    private val shade = Paint().apply { color = 0x99000000.toInt() }
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * d
    }
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * d
        color = 0xAAFFFFFF.toInt()
        pathEffect = DashPathEffect(floatArrayOf(6 * d, 4 * d), 0f)
    }
    private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14 * d }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12 * d
        color = 0xFF9AA0AD.toInt()
    }
    private var bitmap: Bitmap? = null
    private val pic = RectF()
    private val box = RectF()

    /** A new picture: its bitmap is made here, not while drawing. */
    fun picture(s: Sight.Shot?, zones: List<Zone>) {
        if (s === shot && zones == this.zones) return
        if (s !== shot) bitmap = s?.let { Bitmap.createBitmap(it.pixels, it.width, it.height, Bitmap.Config.ARGB_8888) }
        shot = s
        this.zones = zones
        outlines = if (s == null) emptyList() else {
            val c = s.content ?: io.tvled.engine.Box(0, 0, s.width, s.height)
            zones.filter { it != Zone.ALL }.map { zoneArgb(it) to io.tvled.engine.FrameAnalyzer.zoneBox(c, it) }
        }
    }

    fun heightFor(width: Int): Int = (2 * pad + (width - 2 * pad) * 9 / 16 + 8 * d + 20 * d + 17 * d).toInt()

    override fun onDraw(canvas: Canvas) {
        val corner = 12 * d
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), corner, corner, bg)
        val pw = width - 2 * pad
        pic.set(pad, pad, pad + pw, pad + pw * 9 / 16)
        canvas.drawRect(pic, black)
        val s = shot
        val b = bitmap
        if (s != null && b != null) {
            canvas.drawBitmap(b, null, pic, picture)
            val sx = pic.width() / s.width
            val sy = pic.height() / s.height
            val c = s.content
            fun rect(x0: Int, y0: Int, x1: Int, y1: Int): RectF =
                box.apply { set(pic.left + x0 * sx, pic.top + y0 * sy, pic.left + x1 * sx, pic.top + y1 * sy) }
            if (c != null) canvas.drawRect(rect(c.x0, c.y0, c.x1, c.y1), dashed)
            for ((color, zb) in outlines) {
                edge.color = color
                canvas.drawRect(rect(zb.x0, zb.y0, zb.x1, zb.y1), edge)
            }
        }
        self?.let { a ->
            box.set(
                pic.left + a.left * pic.width(), pic.top + a.top * pic.height(),
                pic.left + a.right * pic.width(), pic.top + a.bottom * pic.height(),
            )
            canvas.drawRect(box, own)
            canvas.drawRect(box, ownEdge)
        }
        if (dim) canvas.drawRect(pic, shade)
        big.color = if (good) 0xFF4CD68A.toInt() else 0xFF7DD3FC.toInt()
        val x = pad
        var y = pic.bottom + 8 * d + 14 * d
        canvas.drawText(TextUtils.ellipsize(title, big, pw, TextUtils.TruncateAt.END).toString(), x, y, big)
        y += 17 * d
        canvas.drawText(TextUtils.ellipsize(line, small, pw, TextUtils.TruncateAt.END).toString(), x, y, small)
    }
}
