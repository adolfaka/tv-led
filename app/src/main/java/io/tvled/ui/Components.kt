@file:OptIn(ExperimentalTvMaterial3Api::class)

package io.tvled.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.BiasAlignment
import io.tvled.engine.Box as SampleBox
import io.tvled.engine.FrameAnalyzer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.tvled.data.Zone
import io.tvled.engine.LightValue

private val rowShape @Composable get() = ListItemDefaults.shape(RoundedCornerShape(14.dp))

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, note: String? = null) {
    Row(modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = Muted)
        // A note beside it, quieter: whom the section is for.
        if (note != null) Text(
            "  ·  $note", style = MaterialTheme.typography.labelMedium, color = Muted.copy(alpha = Muted.alpha * 0.6f),
        )
    }
}

/** A row that opens the rows under it (OK): its [value] sums them up. */
@Composable
fun ExpandRow(
    title: String,
    value: String,
    hint: String?,
    open: Boolean,
    leading: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        selected = false,
        onClick = onClick,
        shape = rowShape,
        modifier = modifier,
        headlineContent = { Text(title) },
        leadingContent = { Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { leading() } },
        supportingContent = hint?.let { { Text(it, color = rowDetailColor()) } },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(value, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(end = 4.dp))
                Icon(
                    if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null,
                    Modifier.size(22.dp), tint = LocalContentColor.current.copy(alpha = 0.5f),
                )
            }
        },
    )
}

/** TV list items switch to dark content on a light background when focused. */
@Composable
internal fun rowDetailColor(preferred: Color = Color.Unspecified): Color {
    val ink = LocalContentColor.current
    return if (ink.luminance() < 0.35f) ink.copy(alpha = 0.88f)
    else preferred.takeOrElse(ink.copy(alpha = 0.8f))
}

/** A row that opens a screen on OK. */
@Composable
fun NavRow(
    title: String,
    value: String,
    leading: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    valueColor: Color = Color.Unspecified,
) {
    ListItem(
        selected = false,
        onClick = onClick,
        shape = rowShape,
        modifier = modifier,
        headlineContent = { Text(title) },
        supportingContent = { Text(value, color = rowDetailColor(valueColor)) },
        leadingContent = { Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { leading() } },
        trailingContent = {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, Modifier.size(24.dp))
        },
    )
}

/** A value row: ◀ ▶ on the remote change the value, OK goes to the next one. */
@Suppress("ModifierParameter") // hint is passed positionally everywhere, so it stays before modifier
@Composable
fun ValueRow(
    title: String,
    value: String,
    hint: String? = null,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    canDown: Boolean = true,
    canUp: Boolean = true,
    onStep: (Int) -> Unit,
) {
    ListItem(
        selected = false,
        onClick = { onStep(if (canUp || !canDown) +1 else -1) },
        shape = rowShape,
        modifier = modifier.stepKeys(onStep),
        headlineContent = { Text(title) },
        leadingContent = leading?.let { { Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { it() } } },
        supportingContent = hint?.let { { Text(it, color = rowDetailColor()) } },
        trailingContent = { Stepper(value, canDown, canUp) },
    )
}

/** A switch row. */
@Composable
fun ToggleRow(
    title: String,
    checked: Boolean,
    hint: String? = null,
    leading: (@Composable () -> Unit)? = null,
    onToggle: (Boolean) -> Unit,
) {
    ListItem(
        selected = false,
        onClick = { onToggle(!checked) },
        shape = rowShape,
        headlineContent = { Text(title) },
        leadingContent = leading?.let { { Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { it() } } },
        supportingContent = hint?.let { { Text(it, color = rowDetailColor()) } },
        trailingContent = { Pill(checked) },
    )
}

/**
 * ◀ value ▶. An arrow that leads nowhere (the end of a range) fades. The value takes at most a third of the row or
 * so, and wraps rather than squeeze the setting's name.
 */
@Composable
fun Stepper(value: String, canDown: Boolean = true, canUp: Boolean = true) {
    val c = LocalContentColor.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, Modifier.size(22.dp), tint = c.copy(alpha = if (canDown) 0.5f else 0.12f))
        Text(
            value,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.End,
            maxLines = 2,
            modifier = Modifier.padding(horizontal = 4.dp).widthIn(max = 180.dp),
        )
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = c.copy(alpha = if (canUp) 0.5f else 0.12f))
    }
}

@Composable
fun Pill(on: Boolean) {
    val track by animateColorAsState(if (on) Violet else Color(0x33FFFFFF), label = "pill")
    Box(
        Modifier.size(width = 46.dp, height = 26.dp).clip(CircleShape).background(track).padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(20.dp).clip(CircleShape).background(Color.White))
    }
}

@Composable
fun Dot(color: Color, size: Int = 14) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(color).border(1.dp, Color(0x33FFFFFF), CircleShape))
}

@Composable
fun IconBadge(icon: ImageVector) {
    Icon(icon, contentDescription = null, Modifier.size(24.dp))
}

fun Modifier.stepKeys(onStep: (Int) -> Unit) = onPreviewKeyEvent { e ->
    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    when (e.key) {
        Key.DirectionLeft -> { onStep(-1); true }
        Key.DirectionRight -> { onStep(+1); true }
        else -> false
    }
}

private fun Color.takeOrElse(other: Color) = if (this == Color.Unspecified) other else this

/** Steps through a list of values without wrapping around. */
fun stepIn(options: List<Int>, current: Int, dir: Int): Int {
    val i = options.indexOf(current)
    if (i >= 0) return options[(i + dir).coerceIn(0, options.lastIndex)]
    return if (dir > 0) options.firstOrNull { it > current } ?: options.last()
    else options.lastOrNull { it < current } ?: options.first()
}

/**
 * The live preview: a "TV" with a glow around it in the zones' colors.
 */
@Composable
fun AmbientPreview(
    zones: Map<Zone, LightValue>, active: Boolean, modifier: Modifier = Modifier,
    used: Set<Zone> = Zone.entries.toSet(), highlighted: Zone? = null,
) {
    val idle = Color(0x223A4256)
    fun target(z: Zone): Color {
        if (highlighted != null) return if (z == highlighted) Accent else Color.Transparent
        if (!active) return idle
        val source = when {
            z in used -> z
            Zone.ALL in used -> Zone.ALL
            else -> return Color.Transparent
        }
        return zones[source]?.toColor() ?: idle
    }
    val anim = tween<Color>(700)
    val all by animateColorAsState(target(Zone.ALL), anim, label = "all")
    val left by animateColorAsState(target(Zone.LEFT), anim, label = "left")
    val right by animateColorAsState(target(Zone.RIGHT), anim, label = "right")
    val top by animateColorAsState(target(Zone.TOP), anim, label = "top")
    val bottom by animateColorAsState(target(Zone.BOTTOM), anim, label = "bottom")
    // While the app is open, the backlight captures the app itself. So that the preview and the
    // lights both glow, the little screen plays a slow color scene, and that's what gets captured.
    val t by rememberInfiniteTransition(label = "scene").animateFloat(
        0f, 1f, infiniteRepeatable(tween(40_000, easing = LinearEasing)), label = "t",
    )

    val insetX = 0.105f
    val insetY = 0.145f
    Box(modifier.aspectRatio(16f / 10f)) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val sx = w * insetX
            val sy = h * insetY
            val r = w * 0.36f
            glow(all, Offset(w / 2, h / 2), w * 0.55f, 0.55f)
            glow(left, Offset(sx, h / 2), r, 1f)
            glow(right, Offset(w - sx, h / 2), r, 1f)
            glow(top, Offset(w / 2, sy), r * 0.8f, 0.8f)
            glow(bottom, Offset(w / 2, h - sy), r * 0.8f, 0.8f)
            val corner = CornerRadius(12.dp.toPx())
            val screenSize = Size(w - 2 * sx, h - 2 * sy)
            drawRoundRect(Color(0xFF050608), Offset(sx, sy), screenSize, corner)
            if (active) {
                val screen = Path().apply { addRoundRect(RoundRect(sx, sy, w - sx, h - sy, corner)) }
                clipPath(screen) { scene(t, Offset(sx, sy), screenSize) }
            } else {
                drawRoundRect(
                    Brush.verticalGradient(listOf(all.copy(alpha = all.alpha * 0.22f), Color.Transparent), sy, h - sy),
                    Offset(sx, sy), screenSize, corner,
                )
            }
            if (highlighted != null) {
                // Use the same crop as the actual sampler, including the size of edge strips.
                val bounds = SampleBox(0, 0, screenSize.width.toInt(), screenSize.height.toInt())
                val area = FrameAnalyzer.zoneBox(bounds, highlighted)
                val origin = Offset(sx + area.x0, sy + area.y0)
                val extent = Size(area.w.toFloat(), area.h.toFloat())
                drawRoundRect(Color.Black.copy(alpha = 0.62f), Offset(sx, sy), screenSize, corner)
                drawRoundRect(Accent.copy(alpha = 0.32f), origin, extent, corner)
                drawRoundRect(Accent, origin, extent, corner, style = Stroke(2.dp.toPx()))
            }
            drawRoundRect(Color(0x1FFFFFFF), Offset(sx, sy), screenSize, corner, style = Stroke(1.5.dp.toPx()))
            // the stand
            drawRoundRect(Color(0x33FFFFFF), Offset(w / 2 - w * 0.06f, h - sy + 8.dp.toPx()), Size(w * 0.12f, 3.dp.toPx()), CornerRadius(2.dp.toPx()))
        }
        // A shared zone has one marker even when several lights use it.
        val markers = if (highlighted != null) setOf(highlighted) else used
        for (zone in markers) {
            val area = FrameAnalyzer.zoneBox(SampleBox(0, 0, 100, 100), zone)
            val x = (area.x0 + area.x1 - 100) / 100f * (1 - 2 * insetX)
            val y = (area.y0 + area.y1 - 100) / 100f * (1 - 2 * insetY)
            val tint = when {
                highlighted != null -> Accent
                active -> zones[zone]?.toColor()?.copy(alpha = 1f) ?: Fg
                else -> Muted
            }
            Box(
                Modifier.align(BiasAlignment(x, y)).size(26.dp)
                    .background(Bg.copy(alpha = 0.9f), CircleShape).border(1.dp, tint, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Glyphs.Bulb, stringResource(zone.title), Modifier.size(16.dp), tint = tint) }
        }
    }
}

/** A slowly shifting picture for the preview's screen: t in 0..1 is a full turn of hues. */
private fun DrawScope.scene(t: Float, origin: Offset, size: Size) {
    val hue = t * 360f
    fun c(shift: Float, s: Float, v: Float) = Color.hsv((hue + shift) % 360f, s, v)
    drawRect(
        Brush.linearGradient(listOf(c(0f, 0.85f, 0.95f), c(140f, 0.85f, 0.9f)), origin, origin + Offset(size.width, size.height)),
        origin, size,
    )
    val turn = 2f * PI.toFloat() * t
    val blob = origin + Offset(
        size.width * (0.5f + 0.32f * sin(turn * 3)),
        size.height * (0.45f + 0.25f * cos(turn * 2)),
    )
    val r = size.height * 0.75f
    drawCircle(Brush.radialGradient(listOf(c(250f, 0.8f, 0.95f), Color.Transparent), blob, r), r, blob)
    drawRect(
        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)), origin.y + size.height * 0.4f, origin.y + size.height),
        origin, size,
    )
}

private fun DrawScope.glow(color: Color, center: Offset, radius: Float, strength: Float) {
    drawCircle(
        Brush.radialGradient(
            listOf(color.copy(alpha = color.alpha * 0.9f * strength), color.copy(alpha = color.alpha * 0.25f * strength), Color.Transparent),
            center, radius,
        ),
        radius, center,
    )
}

/** A QR code drawn as squares (no bitmap). */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) {
        QRCodeWriter().encode(
            text, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
        )
    }
    Canvas(modifier.aspectRatio(1f)) {
        val cell = size.width / matrix.width
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

@Composable
fun Gap(dp: Int) = Spacer(Modifier.size(dp.dp))

@Composable
fun HGap(dp: Int) = Spacer(Modifier.width(dp.dp))

val RowGap = Arrangement.spacedBy(4.dp)
