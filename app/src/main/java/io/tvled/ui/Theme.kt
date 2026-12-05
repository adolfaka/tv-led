package io.tvled.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import io.tvled.engine.LightValue

val Bg = Color(0xFF0B0C10)
val Panel = Color(0xFF15171E)
val Line = Color(0xFF262A34)
val Fg = Color(0xFFECEEF3)
val Muted = Color(0xFF9AA0AD)
val Accent = Color(0xFFFF9B42)
val Good = Color(0xFF4CD68A)
val Bad = Color(0xFFFF6B6B)

private val colors = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF1A1006),
    primaryContainer = Color(0xFF3A2614),
    onPrimaryContainer = Accent,
    secondary = Color(0xFF8E9BFF),
    secondaryContainer = Color(0xFF2A2F3B),
    onSecondaryContainer = Fg,
    background = Bg,
    onBackground = Fg,
    surface = Panel,
    onSurface = Fg,
    surfaceVariant = Color(0xFF1E2129),
    onSurfaceVariant = Muted,
    inverseSurface = Fg,
    inverseOnSurface = Bg,
    border = Line,
    error = Bad,
)

private val base = Typography()
private val type = base.copy(
    displaySmall = base.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Medium),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
)

val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 15.sp)

@Composable
fun TvLedTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = type) {
        CompositionLocalProvider(LocalContentColor provides Fg, content = content)
    }
}

/** A light's color for the screen: hue and saturation as they are, brightness as transparency. */
fun LightValue.toColor(): Color {
    val c = android.graphics.Color.HSVToColor(floatArrayOf(h.toFloat(), s / 100f, 1f))
    return Color(c).copy(alpha = 0.35f + 0.65f * brightness / 100f)
}
