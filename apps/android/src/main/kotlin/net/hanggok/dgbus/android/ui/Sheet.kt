package net.hanggok.dgbus.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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

/** Fling speed (px/s) above which a drag moves one snap in its direction instead of settling on the nearest. */
internal const val SNAP_FLING_PX_PER_SEC = 900f

/**
 * Which of the ascending [snaps] heights to settle on after a drag ended at [heightPx].
 * [velocityPxPerSec] is the vertical finger velocity (negative = up = taller).
 */
internal fun settleSnapIndex(snaps: List<Float>, heightPx: Float, velocityPxPerSec: Float): Int {
    if (snaps.isEmpty()) return 0
    val nearest = snaps.indices.minByOrNull { abs(snaps[it] - heightPx) } ?: 0
    if (abs(velocityPxPerSec) < SNAP_FLING_PX_PER_SEC) return nearest
    return if (velocityPxPerSec < 0f) {
        snaps.indexOfFirst { it > heightPx + 8f }.takeIf { it >= 0 } ?: snaps.lastIndex
    } else {
        snaps.indexOfLast { it < heightPx - 8f }.takeIf { it >= 0 } ?: 0
    }
}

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
        val currentSet by rememberUpdatedState(set)
        val reportSettled by rememberUpdatedState(onSettledHeight)
        val reportSnap by rememberUpdatedState(onSnapChanged)

        LaunchedEffect(set) {
            val target = set.heightOf(index)
            if (!dragging) anim.snapTo(target)
            reportSettled(target.toInt())
        }

        fun animateToCaller(i: Int) {
            val s = currentSet
            val clamped = i.coerceIn(0, (s.heights.size - 1).coerceAtLeast(0))
            val changed = clamped != index
            index = clamped
            val target = s.heightOf(clamped)
            reportSettled(target.toInt())
            if (changed) reportSnap(clamped)
            scope.launch {
                if (reduced) anim.snapTo(target)
                else anim.animateTo(target, spring(stiffness = Spring.StiffnessMediumLow))
            }
        }

        LaunchedEffect(requestSnap) {
            if (requestSnap != null) animateToCaller(requestSnap)
        }

        val dragModifier = Modifier.pointerInput(Unit) {
            val tracker = VelocityTracker()
            var total = 0f
            val endDrag = { velocity: Float ->
                val s = currentSet
                val snapIdx = settleSnapIndex(s.snaps, dragPx, velocity)
                scope.launch {
                    anim.snapTo(dragPx)
                    dragging = false
                    animateToCaller(s.callerIndexOf(snapIdx))
                }
                Unit
            }
            detectVerticalDragGestures(
                onDragStart = {
                    dragging = true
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
                    dragPx = (dragPx - amount).coerceIn(s.first(), s.last())
                },
                onDragEnd = { endDrag(tracker.calculateVelocity().y) },
                onDragCancel = { endDrag(0f) },
            )
        }

        val heightPx = (if (dragging) dragPx else anim.value).coerceIn(0f, totalPx)
        val shape = RoundedCornerShape(topStart = DgTokens.Radius.panel, topEnd = DgTokens.Radius.panel)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(with(density) { heightPx.toDp() })
                .shadow(8.dp, shape, clip = false)
                .clip(shape)
                .background(colors.bg),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SHEET_HANDLE_AREA)
                    .semantics { contentDescription = "패널 높이 바꾸기" }
                    .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                        if (!dragging) {
                            val s = currentSet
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
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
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
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(topStart = DgTokens.Radius.panel, topEnd = DgTokens.Radius.panel),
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
