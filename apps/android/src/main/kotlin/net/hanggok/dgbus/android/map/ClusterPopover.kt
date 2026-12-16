package net.hanggok.dgbus.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.RouteSign
import net.hanggok.dgbus.store.VehicleUi
import kotlin.math.max
import kotlin.math.roundToInt

/** Buses behind one cluster badge, nearest first, and where the badge sits in the map view (px). */
data class ClusterPopoverState(val vehicles: List<VehicleUi>, val xPx: Float, val yPx: Float)

/** Popover position: centred over the badge, above it when there is room, clamped into the window. */
internal fun popoverOffset(
    anchorLeft: Int,
    anchorTop: Int,
    badgeX: Float,
    badgeY: Float,
    popupW: Int,
    popupH: Int,
    windowW: Int,
    windowH: Int,
    gapPx: Int,
    edgePx: Int,
): IntOffset {
    val x = (anchorLeft + badgeX - popupW / 2f).roundToInt().coerceIn(edgePx, max(edgePx, windowW - popupW - edgePx))
    val above = (anchorTop + badgeY).roundToInt() - popupH - gapPx
    val y = if (above >= edgePx) above else (anchorTop + badgeY).roundToInt() + gapPx
    return IntOffset(x, y.coerceIn(0, max(0, windowH - popupH)))
}

private fun distLabel(m: Int): String = if (m < 1000) "${m}m" else "%.1fkm".format(m / 1000.0)

/** List of the buses a cluster badge stands for (web cluster popover): a tap opens that bus's route. */
@Composable
fun ClusterPopover(
    state: ClusterPopoverState,
    onPick: (VehicleUi) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.block)
    val provider = remember(state) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset = popoverOffset(
                anchorBounds.left, anchorBounds.top, state.xPx, state.yPx,
                popupContentSize.width, popupContentSize.height, windowSize.width, windowSize.height,
                gapPx = 24, edgePx = 16,
            )
        }
    }
    Popup(
        popupPositionProvider = provider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 160.dp, max = 260.dp)
                .heightIn(max = 288.dp)
                .clip(shape)
                .background(colors.bg)
                .border(1.dp, colors.line, shape)
                .verticalScroll(rememberScrollState()),
        ) {
            state.vehicles.forEach { v ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = DgTokens.Size.touch)
                        .dgClickable(role = Role.Button) { onPick(v) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RouteSign(routeNo = v.routeNo, region = v.region, express = v.express)
                    Text(
                        text = v.plate,
                        color = colors.fg,
                        fontSize = DgTokens.Type.smallSize,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    v.distM?.let {
                        Text(text = distLabel(it), color = colors.muted, fontSize = DgTokens.Type.chipSize, maxLines = 1)
                    }
                }
            }
        }
    }
}
