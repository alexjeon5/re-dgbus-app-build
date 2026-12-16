package net.hanggok.dgbus.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.hanggok.dgbus.design.DgbusTokens

/** Press scale of a control (tokens.motion.pressScale / pressScaleSmall for targets under 44 dp). */
internal fun pressScaleTarget(pressed: Boolean, small: Boolean): Float = when {
    !pressed -> 1f
    small -> DgbusTokens.Motion.pressScaleSmall.toFloat()
    else -> DgbusTokens.Motion.pressScale.toFloat()
}

/** Rows this wide (and wider) tint instead of scaling: scaling a full-width row shrinks its edges. */
internal val ROW_MIN_WIDTH: Dp = 280.dp

/** Controls with a side under this size use the stronger small scale. */
internal fun isSmallControl(widthPx: Int, heightPx: Int, density: Float): Boolean =
    minOf(widthPx, heightPx) < DgbusTokens.Size.touch * density

internal fun isFullWidthRow(widthPx: Int, density: Float): Boolean = widthPx >= ROW_MIN_WIDTH.value * density

private const val ROW_TINT_ALPHA = 0.06f

private fun pressSpring() = spring<Float>(dampingRatio = 1f, stiffness = 1500f)

/**
 * Scales the content down on press-down, driven by [interactionSource] so it follows the same press
 * the clickable sees (and is released when the finger leaves or the press is cancelled).
 * The spring is critically damped and retargets from its current value, so a quick tap never jumps.
 */
@Composable
fun Modifier.pressScale(small: Boolean = false, interactionSource: MutableInteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale = remember { Animatable(1f) }
    LaunchedEffect(pressed, small) { scale.animateTo(pressScaleTarget(pressed, small), pressSpring()) }
    return this.graphicsLayer {
        val s = scale.value
        scaleX = s
        scaleY = s
    }
}

/** Background tint (onSurface 6%) while pressed, for full-width rows. */
@Composable
internal fun Modifier.pressTint(interactionSource: MutableInteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val alpha = remember { Animatable(0f) }
    val tint = Dg.colors.fg
    LaunchedEffect(pressed) { alpha.animateTo(if (pressed) ROW_TINT_ALPHA else 0f, spring(1f, 1500f)) }
    return this.drawBehind { if (alpha.value > 0.001f) drawRect(tint.copy(alpha = alpha.value)) }
}

/**
 * Drop-in for `clickable` with the app's touch feel: wide rows get a background tint, everything
 * else the spring scale (stronger under 44 dp). The size class is read from the laid-out size.
 * Overload on clickable's parameter set so call sites only change the function name.
 */
@Composable
fun Modifier.dgClickable(
    enabled: Boolean = true,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val density = LocalDensity.current.density
    var size by remember { mutableStateOf(0 to 0) }
    val row = isFullWidthRow(size.first, density)
    val small = isSmallControl(size.first, size.second, density)
    return this
        .onSizeChanged { size = it.width to it.height }
        .then(if (row) Modifier.pressTint(source) else Modifier.pressScale(small, source))
        .clickable(interactionSource = source, indication = null, enabled = enabled, role = role, onClick = onClick)
}
