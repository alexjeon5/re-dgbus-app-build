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
 * Alpha of the glass surface: tokens.material.glass (light white .72, dark rgba(28,29,33,.84)).
 * [strong] is the near-opaque variant for text-heavy surfaces over a busy map.
 * [sdkInt] is retained so opacity can be tuned per API level later.
 */
@Suppress("UNUSED_PARAMETER")
internal fun glassAlpha(dark: Boolean, strong: Boolean, sdkInt: Int): Float = when {
    strong && dark -> 0.95f
    strong -> 0.96f
    dark -> DgTokens.Glass.darkBg.alpha
    else -> DgTokens.Glass.lightBg.alpha
}

/** Glass tint and 1 px edge highlight of the current theme (tokens.material.glass). */
internal fun glassTint(dark: Boolean): androidx.compose.ui.graphics.Color =
    if (dark) DgTokens.Glass.darkBg else DgTokens.Glass.lightBg

internal fun glassEdge(dark: Boolean): androidx.compose.ui.graphics.Color =
    if (dark) DgTokens.Glass.edgeDark else DgTokens.Glass.edgeLight

@Suppress("ComposableModifierFactory")
@Composable
fun Modifier.glass(
    shape: Shape = RoundedCornerShape(16.dp),
    strong: Boolean = false,
): Modifier {
    val colors = Dg.colors
    val dark = isDarkTheme()
    val alpha = glassAlpha(dark = dark, strong = strong, sdkInt = Build.VERSION.SDK_INT)
    // The token tint is the glass colour itself; the strong variant mixes in the opaque surface colour.
    val bgColor = if (strong) colors.bg.copy(alpha = alpha) else glassTint(dark)
    val edgeColor = glassEdge(dark)
    val shadowColor = if (dark) DgTokens.Shadow.darkColor else DgTokens.Shadow.lightColor

    val surface = remember(shape, bgColor, edgeColor, shadowColor) {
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
            .border(width = 1.dp, color = edgeColor, shape = shape)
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
