package net.hanggok.dgbus.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import net.hanggok.dgbus.design.DgbusTokens
import net.hanggok.dgbus.store.ThemePref

private val LocalIsDarkTheme = staticCompositionLocalOf<Boolean?> { null }

private fun scaleStyle(size: Int, weight: Int, tracking: Double, lineHeightRatio: Float) = TextStyle(
    fontFamily = FontFamily.Default,
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = (size * lineHeightRatio).sp,
    letterSpacing = tracking.em,
)

private val TitleStyle = DgbusTokens.Typography.Scale.Title.let { scaleStyle(it.size, it.weight, it.tracking, 1.27f) }
private val HeadlineStyle = DgbusTokens.Typography.Scale.Headline.let { scaleStyle(it.size, it.weight, it.tracking, 1.41f) }
private val BodyStyle = DgbusTokens.Typography.Scale.Body.let {
    scaleStyle(it.size, it.weight, it.tracking, DgbusTokens.Typography.Body.lineHeight.toFloat())
}
private val SubheadStyle = DgbusTokens.Typography.Scale.Subhead.let { scaleStyle(it.size, it.weight, it.tracking, 1.36f) }
private val FootnoteStyle = DgbusTokens.Typography.Scale.Footnote.let { scaleStyle(it.size, it.weight, it.tracking, 1.38f) }
private val CaptionStyle = DgbusTokens.Typography.Scale.Caption.let { scaleStyle(it.size, it.weight, it.tracking, 1.33f) }

/** Material slots filled from the token type scale (title, headline, body, subhead, footnote, caption). */
private val DgTypography = Typography(
    titleLarge = TitleStyle,
    titleMedium = HeadlineStyle,
    titleSmall = SubheadStyle,
    bodyLarge = BodyStyle,
    bodyMedium = BodyStyle,
    bodySmall = FootnoteStyle,
    labelLarge = SubheadStyle.copy(fontSize = FootnoteStyle.fontSize, lineHeight = FootnoteStyle.lineHeight),
    labelMedium = CaptionStyle.copy(fontWeight = FontWeight.Medium),
    labelSmall = CaptionStyle,
)

private val DgShapes = Shapes(
    extraSmall = RoundedCornerShape(DgTokens.Radius.sign),
    small = RoundedCornerShape(DgTokens.Radius.control),
    medium = RoundedCornerShape(DgTokens.Radius.block),
    large = RoundedCornerShape(DgTokens.Radius.panel),
    extraLarge = RoundedCornerShape(DgTokens.Radius.sheet),
)

private fun DgColors.toMaterialColorScheme(dark: Boolean) = if (dark) {
    darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accentSoft,
        onPrimaryContainer = accent,
        secondary = sign,
        onSecondary = signFg,
        background = bg,
        onBackground = fg,
        surface = bg,
        onSurface = fg,
        surfaceVariant = bg2,
        onSurfaceVariant = muted,
        surfaceContainerLowest = bg,
        surfaceContainerLow = bg2,
        surfaceContainer = bg2,
        surfaceContainerHigh = bg2,
        surfaceContainerHighest = bg2,
        outline = line,
        outlineVariant = line,
        error = err,
        onError = Color.White,
    )
} else {
    lightColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accentSoft,
        onPrimaryContainer = accent,
        secondary = sign,
        onSecondary = signFg,
        background = bg,
        onBackground = fg,
        surface = bg,
        onSurface = fg,
        surfaceVariant = bg2,
        onSurfaceVariant = muted,
        surfaceContainerLowest = bg,
        surfaceContainerLow = bg2,
        surfaceContainer = bg2,
        surfaceContainerHigh = bg2,
        surfaceContainerHighest = bg2,
        outline = line,
        outlineVariant = line,
        error = err,
        onError = Color.White,
    )
}

@Composable
fun DgTheme(
    pref: ThemePref = ThemePref.System,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (pref) {
        ThemePref.System -> systemDark
        ThemePref.Light -> false
        ThemePref.Dark -> true
    }
    val colors = if (dark) DgTokens.dark else DgTokens.light

    CompositionLocalProvider(
        LocalDgColors provides colors,
        LocalIsDarkTheme provides dark,
    ) {
        MaterialTheme(
            colorScheme = colors.toMaterialColorScheme(dark),
            typography = DgTypography,
            shapes = DgShapes,
        ) {
            CompositionLocalProvider(LocalContentColor provides colors.fg) {
                content()
            }
        }
    }
}

@Composable
@ReadOnlyComposable
fun isDarkTheme(): Boolean = LocalIsDarkTheme.current ?: isSystemInDarkTheme()
