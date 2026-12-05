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
import androidx.compose.ui.unit.sp
import net.hanggok.dgbus.store.ThemePref

private val LocalIsDarkTheme = staticCompositionLocalOf<Boolean?> { null }

private val DgTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = DgTokens.Type.strongWeight,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = DgTokens.Type.strongWeight,
        fontSize = 17.sp,
        lineHeight = 24.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = DgTokens.Type.strongWeight,
        fontSize = DgTokens.Type.bodySize,
        lineHeight = DgTokens.Type.bodyLineHeight,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = DgTokens.Type.bodySize,
        lineHeight = DgTokens.Type.bodyLineHeight,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = DgTokens.Type.bodySize,
        lineHeight = DgTokens.Type.bodyLineHeight,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = DgTokens.Type.smallSize,
        lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = DgTokens.Type.strongWeight,
        fontSize = DgTokens.Type.smallSize,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = DgTokens.Type.chipSize,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = DgTokens.Type.chipSize,
        lineHeight = 16.sp,
    ),
)

private val DgShapes = Shapes(
    extraSmall = RoundedCornerShape(DgTokens.Radius.sign),
    small = RoundedCornerShape(DgTokens.Radius.control),
    medium = RoundedCornerShape(DgTokens.Radius.block),
    large = RoundedCornerShape(DgTokens.Radius.panel),
    extraLarge = RoundedCornerShape(DgTokens.Radius.panel),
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
