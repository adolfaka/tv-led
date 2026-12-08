package io.tvled.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import io.tvled.data.PauseScene
import io.tvled.engine.LightValue
import io.tvled.service.LocalScenes
import io.tvled.service.Look
import kotlin.math.ln
import kotlin.math.pow
import kotlinx.coroutines.delay

/*
 * The small pictures at the start of the settings' rows: a light's glow, the brightness range, a fade, a motion,
 * or a symbol.
 */

/** A light at [value], as a small glow; null: the light is off (a bare ring). */
@Composable
fun Swatch(value: LightValue?) {
    val color by animateColorAsState(value?.let(::lit) ?: Color.Transparent, tween(500), label = "swatch")
    Glow(color, off = value == null)
}

/**
 * A small light: a core in a thin ring of the row's text color, with a soft halo as bright as [color] is. [off]:
 * the ring alone, a little plainer.
 */
@Composable
fun Glow(color: Color, off: Boolean = false) {
    val ring = LocalContentColor.current.copy(alpha = if (off) 0.5f else 0.16f)
    Canvas(Modifier.size(20.dp)) {
        val r = size.minDimension / 2
        val core = r * 0.4f
        if (!off && color.alpha > 0f) {
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = color.alpha * 0.45f), Color.Transparent), center, r), r)
        }
        drawCircle(Bg, core)
        drawCircle(color, core)
        drawCircle(ring, core, style = Stroke(1.dp.toPx()))
    }
}

/** A bulb's warm white at [level] (0..1): a lamp's light, for brightness. */
fun bulb(level: Float): Color = Color(1f, 0.79f, 0.55f, alpha = 0.22f + 0.78f * level.coerceIn(0f, 1f))

/** The brightness range, [min] to [max] %: a short track lit warm from one to the other. */
@Composable
fun RangeBar(min: Int, max: Int) {
    val track = LocalContentColor.current.copy(alpha = 0.16f)
    val lo by animateColorAsState(bulb(min / 100f), tween(400), label = "lo")
    val hi by animateColorAsState(bulb(max / 100f), tween(400), label = "hi")
    Canvas(Modifier.size(width = 24.dp, height = 20.dp)) {
        val h = 4.dp.toPx()
        val top = size.height / 2 - h / 2
        val corner = CornerRadius(h / 2)
        drawRoundRect(track, Offset(0f, top), Size(size.width, h), corner)
        val x0 = (size.width * min / 100f).coerceAtMost(size.width - h)
        val x1 = (size.width * max / 100f).coerceAtLeast(x0 + h)
        drawRoundRect(Bg, Offset(x0, top), Size(x1 - x0, h), corner)
        drawRoundRect(Brush.horizontalGradient(listOf(lo, hi), x0, x1), Offset(x0, top), Size(x1 - x0, h), corner)
    }
}

/** A light going from [bright] to [dark] and back, slowly: what dark scenes do to it. null [dark]: it goes off. */
@Composable
fun FadeSwatch(bright: LightValue?, dark: LightValue?) {
    val t = rememberInfiniteTransition(label = "fade")
    val f by t.animateFloat(
        0f, 1f, infiniteRepeatable(tween(1600, delayMillis = 500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "f",
    )
    val from = bright?.let(::lit) ?: Color.Transparent
    val to = dark?.let(::lit) ?: Color.Transparent
    Glow(lerp(from, to, f))
}

/**
 * A light moving to and fro along a short track, as fast as the lights follow: [moveMs] to get there, then a
 * pause. Snappy for fast, a slow glide for smooth.
 */
@Composable
fun MotionSwatch(moveMs: Int) {
    val track = LocalContentColor.current.copy(alpha = 0.16f)
    val t = rememberInfiniteTransition(label = "motion")
    val x by t.animateFloat(
        0f, 1f, infiniteRepeatable(tween(moveMs, delayMillis = 700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "x",
    )
    val dot = bulb(1f)
    Canvas(Modifier.size(width = 24.dp, height = 20.dp)) {
        val y = size.height / 2
        val r = 3.5.dp.toPx()
        drawLine(track, Offset(r, y), Offset(size.width - r, y), 1.5.dp.toPx())
        val c = Offset(r + (size.width - 2 * r) * x, y)
        drawCircle(Brush.radialGradient(listOf(dot.copy(alpha = 0.4f), Color.Transparent), c, r * 2.4f), r * 2.4f, c)
        drawCircle(dot, r, c)
    }
}

/** A scene playing, as TV LED plays it on a Matter light; "off" and "as on stop" show [none] instead. */
@Composable
fun SceneSwatch(scene: PauseScene?, none: @Composable () -> Unit) {
    val local = scene?.let { LocalScenes.of(it) } ?: return none()
    var n by remember(scene) { mutableIntStateOf(0) }
    LaunchedEffect(scene) {
        if (local.still) return@LaunchedEffect
        while (true) {
            // Fast scenes (a candle's flicker) are shown slower: a row isn't the place for a flicker.
            delay(maxOf(local.stepMs, 700L))
            n++
        }
    }
    val color by animateColorAsState(
        lookColor(local.at(n.toLong())), tween(if (local.still) 300 else maxOf(local.stepMs, 700L).toInt()),
        label = "scene",
    )
    Glow(color)
}

/**
 * A symbol in a row's picture place, in the row's text color ([dim]: fainter, for a setting that's off) or in
 * [tint].
 */
@Composable
fun Glyph(icon: ImageVector, tint: Color = Color.Unspecified, dim: Boolean = false) {
    val c = if (tint.isSpecified) tint else LocalContentColor.current.copy(alpha = if (dim) 0.5f else 0.85f)
    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, Modifier.size(20.dp), tint = c)
    }
}

/** A light's color as it looks lit: never so faint it can't be told apart. */
private fun lit(v: LightValue): Color = v.toColor().let { it.copy(alpha = it.alpha.coerceAtLeast(0.3f)) }

private fun lookColor(look: Look): Color = when (look) {
    is Look.Color -> lit(LightValue(look.hue, look.saturation, look.brightness))
    is Look.White -> kelvin(look.kelvin).copy(alpha = 0.35f + 0.65f * look.brightness / 100f)
}

/** The color of a white of [k] kelvin, roughly (Tanner Helland's fit). */
internal fun kelvin(k: Int): Color {
    val t = k / 100.0
    val r = if (t <= 66) 255.0 else 329.7 * (t - 60).pow(-0.1332)
    val g = if (t <= 66) 99.47 * ln(t) - 161.12 else 288.12 * (t - 60).pow(-0.0755)
    val b = when {
        t >= 66 -> 255.0
        t <= 19 -> 0.0
        else -> 138.52 * ln(t - 10) - 305.04
    }
    fun ch(v: Double) = v.coerceIn(0.0, 255.0).toFloat() / 255f
    return Color(ch(r), ch(g), ch(b))
}
