package net.hanggok.dgbus.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlinx.coroutines.CoroutineStart
import net.hanggok.dgbus.design.DgbusTokens
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Deceleration rate of the momentum projection (iOS `UIScrollView.DecelerationRate.normal`). */
internal const val PROJECTION_DECELERATION = 0.998f

/** A release faster than this (dp per millisecond) always moves at least one snap. */
internal const val FLICK_DP_PER_MS = 0.11f

/** Release speed (dp/s) above which the settle spring gets a little bounce. */
internal const val BOUNCE_DP_PER_SEC = 900f

/** Where a release at [current] with [velocity] (same unit per second) would coast to rest. */
internal fun projectedPosition(current: Float, velocity: Float, deceleration: Float = PROJECTION_DECELERATION): Float =
    current + (velocity / 1000f) * deceleration / (1f - deceleration)

/**
 * Which of the ascending [snaps] heights to settle on after a drag ended at [heightPx].
 * [velocityPxPerSec] is the vertical finger velocity (negative = up = taller); [density] converts the
 * flick threshold from dp. The sheet settles on the snap nearest to where its momentum would carry it;
 * a flick faster than [FLICK_DP_PER_MS] moves at least one snap in its direction.
 */
internal fun settleSnapIndex(snaps: List<Float>, heightPx: Float, velocityPxPerSec: Float, density: Float = 1f): Int {
    if (snaps.isEmpty()) return 0
    val growth = -velocityPxPerSec
    val projected = projectedPosition(heightPx, growth)
    val nearest = snaps.indices.minByOrNull { abs(snaps[it] - projected) } ?: 0
    if (abs(velocityPxPerSec) < FLICK_DP_PER_MS * 1000f * density) return nearest
    return if (growth > 0f) {
        val above = snaps.indexOfFirst { it > heightPx + 8f }.takeIf { it >= 0 } ?: snaps.lastIndex
        maxOf(nearest, above)
    } else {
        val below = snaps.indexOfLast { it < heightPx - 8f }.takeIf { it >= 0 } ?: 0
        minOf(nearest, below)
    }
}

/** Rubber band: how far the sheet follows a drag of [x] px past an edge with [space] px left to give. */
internal fun rubberBandOffset(x: Float, space: Float, coefficient: Float = RUBBER_BAND): Float {
    if (x <= 0f || space <= 0f) return 0f
    return x * space * coefficient / (space + coefficient * x)
}

private val RUBBER_BAND = DgbusTokens.Motion.rubberBand.toFloat()

/** Sheet height shown for an unbounded drag height [raw]: 1:1 between the snaps, banded past the first and last. */
internal fun rubberBandedHeight(raw: Float, lowest: Float, highest: Float, totalPx: Float): Float = when {
    raw > highest -> highest + rubberBandOffset(raw - highest, totalPx - highest)
    raw < lowest -> lowest - rubberBandOffset(lowest - raw, lowest)
    else -> raw
}

/** Settle spring: critically damped, a slight overshoot after a fast fling. Response 0.35 s. */
internal fun settleSpringDamping(velocityPxPerSec: Float, density: Float): Float =
    if (abs(velocityPxPerSec) > BOUNCE_DP_PER_SEC * density) DgbusTokens.Motion.Spring.Fling.damping.toFloat() else 1f

/** Stiffness of a spring with response [DgbusTokens.Motion.Spring.Default.response]: (2π / response)². */
internal val SETTLE_STIFFNESS: Float = ((2 * Math.PI / DgbusTokens.Motion.Spring.Default.response).let { it * it }).toFloat()

/** Handle tap: cycle forward through the snaps, back to the lowest after the last. */
internal fun nextSnapIndex(current: Int, count: Int): Int = if (count <= 0) 0 else (current + 1) % count

/**
 * Pure snap geometry of a sheet. A caller describes its snaps as ascending [fractions] of the available
 * height (peek / info / half / tall / full) and refers to them by their position in that list; two
 * fractions can end up at the same height (the peek minimum, a short screen), and the sheet cycles and
 * settles over the distinct heights only.
 */
internal class SnapSet(fractions: List<Float>, totalPx: Float, minPeekPx: Float) {
    /** Height of every caller snap, in caller order. */
    val heights: List<Float> = fractions.map { (it * totalPx).coerceAtLeast(minPeekPx).coerceAtMost(totalPx) }

    /** Distinct heights, ascending: what drags settle on and taps cycle through. */
    val snaps: List<Float> = heights.distinct().sorted()

    /** Position in [snaps] of the caller snap [callerIndex] (clamped). */
    fun snapIndexOf(callerIndex: Int): Int {
        if (heights.isEmpty()) return 0
        return snaps.indexOf(heights[callerIndex.coerceIn(0, heights.lastIndex)]).coerceAtLeast(0)
    }

    /** First caller snap that sits at snap height [snapIndex]. */
    fun callerIndexOf(snapIndex: Int): Int {
        val h = snaps.getOrNull(snapIndex) ?: return 0
        return heights.indexOfFirst { it == h }.coerceAtLeast(0)
    }

    fun heightOf(callerIndex: Int): Float =
        heights.getOrElse(callerIndex.coerceIn(0, (heights.size - 1).coerceAtLeast(0))) { 0f }
}

/** True when the user turned system animations off (reduced motion): the sheet then jumps instead of springing. */
@Composable
internal fun rememberReducedMotion(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember(context) {
        runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Bottom sheet over the map (web `.panel` on phones): solid surface, 28 dp handle, snap heights as
 * fractions of the available height. Reports the settled height (px) so the map can pad itself.
 *
 * Only the handle and the optional [header] drag the sheet, so a LazyColumn in [content] never fights it.
 * [initialIndex], [requestSnap] and [onSnapChanged] use positions in [snapFractions] (ascending).
 */
@Composable
fun DgSheet(
    snapFractions: List<Float>,
    initialIndex: Int,
    modifier: Modifier = Modifier,
    /** Pixels of height always kept (peek) in addition to fractions; lowest snap = max(this, first fraction). */
    minPeekDp: Int = 0,
    onSettledHeight: (Int) -> Unit = {},
    /** Index into [snapFractions] to jump to whenever this value changes. */
    requestSnap: Int? = null,
    onSnapChanged: (Int) -> Unit = {},
    /** Fixed region under the handle; with the handle the only drag area. */
    header: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Dg.colors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val reduced = rememberReducedMotion()
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val totalPx = with(density) { maxHeight.toPx() }
        val minPx = with(density) { minPeekDp.dp.toPx() }
        val set = remember(snapFractions, totalPx, minPx) { SnapSet(snapFractions, totalPx, minPx) }
        var index by remember { mutableIntStateOf(initialIndex.coerceIn(0, (snapFractions.size - 1).coerceAtLeast(0))) }
        val anim = remember { Animatable(set.heightOf(index)) }
        var dragging by remember { mutableStateOf(false) }
        var dragPx by remember { mutableFloatStateOf(0f) }
        val gesture = remember { SheetGesture() }
        val currentSet by rememberUpdatedState(set)
        val reportSettled by rememberUpdatedState(onSettledHeight)
        val reportSnap by rememberUpdatedState(onSnapChanged)
        val haptics = rememberDgHaptics()
        val density1 = density.density

        LaunchedEffect(set) {
            val target = set.heightOf(index)
            if (!dragging) anim.snapTo(target)
            reportSettled(target.toInt())
        }

        /** Springs to caller snap [i], seeded with the release [velocity] (px/s, height direction). */
        fun animateToCaller(i: Int, velocity: Float = 0f) {
            val s = currentSet
            val clamped = i.coerceIn(0, (s.heights.size - 1).coerceAtLeast(0))
            val changed = clamped != index
            index = clamped
            val target = s.heightOf(clamped)
            reportSettled(target.toInt())
            if (changed) reportSnap(clamped)
            scope.launch {
                if (reduced) anim.snapTo(target)
                else anim.animateTo(
                    target,
                    spring(dampingRatio = settleSpringDamping(velocity, density1), stiffness = SETTLE_STIFFNESS),
                    initialVelocity = velocity,
                )
            }
        }

        /** Release at displayed height [fromPx]: decide the detent, tick once, then let the spring finish. */
        fun settleFrom(fromPx: Float, fingerVelocity: Float) {
            val s = currentSet
            val snapIdx = settleSnapIndex(s.snaps, fromPx, fingerVelocity, density1)
            if (snapIdx != s.snapIndexOf(index)) haptics.perform(DgHaptic.DetentChange)
            scope.launch {
                anim.snapTo(fromPx)
                dragging = false
                animateToCaller(s.callerIndexOf(snapIdx), velocity = -fingerVelocity)
            }
        }

        LaunchedEffect(requestSnap) {
            if (requestSnap != null) animateToCaller(requestSnap)
        }

        // Touch-down anywhere on the sheet catches a running settle: the spring stops where it is, no jump.
        val catchModifier = Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                gesture.dragged = false
                gesture.caught = anim.isRunning
                if (gesture.caught) scope.launch(start = CoroutineStart.UNDISPATCHED) { anim.snapTo(anim.value) }
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
                if (gesture.caught && !gesture.dragged) settleFrom(anim.value, 0f)
            }
        }

        val dragModifier = Modifier.pointerInput(Unit) {
            val tracker = VelocityTracker()
            var total = 0f
            val endDrag = { velocity: Float ->
                settleFrom(dragPx, velocity)
            }
            detectVerticalDragGestures(
                onDragStart = {
                    dragging = true
                    gesture.dragged = true
                    gesture.raw = anim.value
                    dragPx = anim.value
                    total = 0f
                    tracker.resetTracking()
                    scope.launch { anim.stop() }
                },
                onVerticalDrag = { change, amount ->
                    change.consume()
                    total += amount
                    tracker.addPosition(change.uptimeMillis, Offset(0f, total))
                    val s = currentSet.snaps
                    gesture.raw -= amount
                    dragPx = rubberBandedHeight(gesture.raw, s.first(), s.last(), totalPx)
                },
                onDragEnd = { endDrag(tracker.calculateVelocity().y) },
                onDragCancel = { endDrag(0f) },
            )
        }

        val heightPx = (if (dragging) dragPx else anim.value).coerceIn(0f, totalPx)
        val shape = RoundedCornerShape(topStart = DgTokens.Radius.sheet, topEnd = DgTokens.Radius.sheet)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(with(density) { heightPx.toDp() })
                .shadow(8.dp, shape, clip = false)
                .clip(shape)
                .background(colors.bg)
                .then(catchModifier),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SHEET_HANDLE_AREA)
                    .semantics { contentDescription = "패널 높이 바꾸기" }
                    .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                        if (!dragging && !gesture.caught) {
                            val s = currentSet
                            haptics.perform(DgHaptic.DetentChange)
                            animateToCaller(s.callerIndexOf(nextSnapIndex(s.snapIndexOf(index), s.snaps.size)))
                        }
                    }
                    .then(dragModifier),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(DgTokens.Size.sheetHandleWidth)
                        .height(DgTokens.Size.sheetHandleHeight)
                        .clip(RoundedCornerShape(DgTokens.Radius.pill))
                        .background(colors.line),
                )
            }
            if (header != null) {
                Column(modifier = Modifier.fillMaxWidth().then(dragModifier), content = header)
            }
            content()
        }
    }
}

/** Per-gesture bookkeeping of [DgSheet]; plain fields, never read by composition. */
private class SheetGesture {
    var raw = 0f
    var caught = false
    var dragged = false
}

/** Height of the handle strip (web `.grab`). */
internal val SHEET_HANDLE_AREA = 28.dp

/** Plain icon button for sheet / panel headers (web `.icon-btn`): 44 dp touch target, no glass. */
@Composable
fun FlatIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    tint: androidx.compose.ui.graphics.Color? = null,
) {
    Box(
        modifier = modifier
            .size(DgTokens.Size.touch)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .dgClickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint ?: Dg.colors.fg,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Screen body: a bottom sheet over the map on phones, a full-height solid panel on two-pane layouts
 * (the map keeps living behind it). On the panel the [header] is simply drawn above [content].
 */
@Composable
fun ScreenFrame(
    snapFractions: List<Float>,
    initialIndex: Int,
    minPeekDp: Int = 0,
    onSettledHeight: (Int) -> Unit = {},
    requestSnap: Int? = null,
    onSnapChanged: (Int) -> Unit = {},
    header: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (net.hanggok.dgbus.android.LocalPanelMode.current) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Dg.colors.bg)
                .statusBarsPadding(),
        ) {
            header?.invoke(this)
            content()
        }
    } else {
        DgSheet(
            snapFractions = snapFractions,
            initialIndex = initialIndex,
            minPeekDp = minPeekDp,
            onSettledHeight = onSettledHeight,
            requestSnap = requestSnap,
            onSnapChanged = onSnapChanged,
            header = header,
            content = content,
        )
    }
}


/** Solid content surface (web `.panel`): no glass, hairline + soft shadow. */
@Composable
fun SolidSheet(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(topStart = DgTokens.Radius.sheet, topEnd = DgTokens.Radius.sheet),
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .shadow(8.dp, shape, clip = false)
            .clip(shape)
            .background(Dg.colors.bg),
        content = content,
    )
}
