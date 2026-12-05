package net.hanggok.dgbus.android.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Alpha for the near-opaque translucent glass surface.
 * [sdkInt] is retained so opacity can be tuned per API level later.
 */
@Suppress("UNUSED_PARAMETER")
internal fun glassAlpha(dark: Boolean, strong: Boolean, sdkInt: Int): Float = when {
    strong && dark -> 0.95f
    strong -> 0.96f
    dark -> 0.90f
    else -> 0.92f
}

@Suppress("ComposableModifierFactory")
@Composable
fun Modifier.glass(
    shape: Shape = RoundedCornerShape(16.dp),
    strong: Boolean = false,
): Modifier {
    val colors = Dg.colors
    val dark = isDarkTheme()
    val alpha = glassAlpha(dark = dark, strong = strong, sdkInt = Build.VERSION.SDK_INT)
    val bgColor = colors.bg.copy(alpha = alpha)
    val lineColor = colors.line
    val shadowColor = if (dark) DgTokens.Shadow.darkColor else DgTokens.Shadow.lightColor

    val surface = remember(shape, bgColor, lineColor, shadowColor) {
        Modifier
            .shadow(
                elevation = DgTokens.Shadow.elevation,
                shape = shape,
                clip = false,
                ambientColor = shadowColor,
                spotColor = shadowColor,
            )
            .clip(shape)
            .background(bgColor, shape)
            .border(width = 0.5.dp, color = lineColor, shape = shape)
    }
    return this.then(surface)
}

@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(DgTokens.Radius.panel),
    strong: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = Dg.colors
    Box(
        modifier = modifier.glass(shape = shape, strong = strong),
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.fg) {
            content()
        }
    }
}
