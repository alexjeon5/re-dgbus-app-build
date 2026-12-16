package net.hanggok.dgbus.android.screens.route

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.LowFloorMark
import net.hanggok.dgbus.android.ui.regionColor
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RouteListRowUi
import net.hanggok.dgbus.store.VehicleUi

private val TrackWidth = 32.dp

/** Where a row sits in the vertical track: decides which half-lines are drawn and which are dimmed. */
internal data class TrackSlot(val first: Boolean, val last: Boolean, val abovePassed: Boolean, val belowPassed: Boolean)

/** Track slots of [rows]: a line segment is dimmed when the row it leaves from is behind the followed bus. */
internal fun trackSlots(rows: List<RouteListRowUi>): List<TrackSlot> = rows.mapIndexed { i, row ->
    TrackSlot(
        first = i == 0,
        last = i == rows.lastIndex,
        abovePassed = i > 0 && rowPassed(rows[i - 1]),
        belowPassed = rowPassed(row),
    )
}

internal fun rowPassed(row: RouteListRowUi): Boolean = when (row) {
    is RouteListRowUi.Stop -> row.passed
    is RouteListRowUi.Bus -> row.passedBehind
    else -> false
}

@Composable
private fun Track(slot: TrackSlot, modifier: Modifier = Modifier, dot: androidx.compose.ui.graphics.drawscope.DrawScope.(cx: Float, cy: Float) -> Unit) {
    val colors = Dg.colors
    val normal = colors.fg.copy(alpha = 0.8f)
    Canvas(modifier = modifier.width(TrackWidth).fillMaxHeight()) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val w = 3.dp.toPx()
        if (!slot.first) drawLine(if (slot.abovePassed) colors.passed else normal, Offset(cx, 0f), Offset(cx, cy), w)
        if (!slot.last) drawLine(if (slot.belowPassed) colors.passed else normal, Offset(cx, cy), Offset(cx, size.height), w)
        dot(cx, cy)
    }
}

@Composable
internal fun RouteStopRow(
    row: RouteListRowUi.Stop,
    slot: TrackSlot,
    endpoint: Boolean,
    hasBus: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Dg.colors
    val s = row.stop
    val fill = when {
        row.rideTarget -> colors.accent
        row.passed -> colors.bg
        endpoint -> colors.fg
        else -> colors.bg
    }
    val stroke = when {
        row.rideTarget -> colors.accent
        row.passed -> colors.passed
        else -> colors.fg
    }
    val highlight = row.nearMe || row.rideTarget
    val shape = RoundedCornerShape(DgTokens.Radius.control)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .heightIn(min = DgTokens.Size.touch)
            .clip(shape)
            .then(if (highlight) Modifier.background(colors.accentSoft) else Modifier)
            .dgClickable(enabled = s.bsId != null, role = Role.Button, onClick = onClick)
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Track(slot) { cx, cy ->
            val r = if (row.rideTarget || row.nearMe) 6.5.dp.toPx() else 5.5.dp.toPx()
            drawCircle(fill, r, Offset(cx, cy))
            drawCircle(stroke, r, Offset(cx, cy), style = Stroke(2.dp.toPx()))
        }
        Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = s.name,
                color = if (row.passed) colors.muted.copy(alpha = 0.7f) else colors.fg,
                fontSize = DgTokens.Type.bodySize,
                fontWeight = if (highlight || hasBus) DgTokens.Type.strongWeight else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.rideTarget) {
                Text("내릴 곳", color = colors.accent, fontSize = DgTokens.Type.chipSize, fontWeight = DgTokens.Type.strongWeight)
            }
        }
        if (row.nearMe) {
            Icon(DgIcons.Locate, contentDescription = null, tint = colors.accent, modifier = Modifier.padding(end = 4.dp).size(16.dp))
        }
        row.distText?.let {
            Text(
                text = it,
                color = colors.accent,
                fontSize = DgTokens.Type.smallSize,
                fontWeight = DgTokens.Type.strongWeight,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
internal fun RouteBusRow(
    row: RouteListRowUi.Bus,
    slot: TrackSlot,
    showModel: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Dg.colors
    val v = row.vehicle
    val estimate = v.basis == PositionBasis.StopLevel
    val dotColor = when {
        row.followed -> colors.accent
        row.passedBehind -> colors.passed
        else -> regionColor(v.region, v.express, colors)
    }
    val shape = RoundedCornerShape(DgTokens.Radius.control)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .heightIn(min = DgTokens.Size.touch)
            .clip(shape)
            .then(if (row.followed) Modifier.background(colors.accentSoft) else Modifier)
            .dgClickable(role = Role.Button, onClick = onClick)
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Track(slot) { cx, cy ->
            val r = if (row.followed) 7.dp.toPx() else 6.dp.toPx()
            if (estimate) {
                drawCircle(colors.bg, r, Offset(cx, cy))
                drawCircle(dotColor, r, Offset(cx, cy), style = Stroke(2.dp.toPx()))
            } else {
                drawCircle(dotColor, r, Offset(cx, cy))
                drawCircle(colors.bg, r, Offset(cx, cy), style = Stroke(2.dp.toPx()))
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 6.dp)
                .then(if (row.passedBehind && !row.followed) Modifier.alpha(0.55f) else Modifier),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = v.plate.ifBlank { v.routeNo },
                    color = if (row.followed) colors.accent else colors.fg,
                    fontSize = DgTokens.Type.bodySize,
                    fontWeight = DgTokens.Type.strongWeight,
                    maxLines = 1,
                )
                BusChips(v, showModel)
            }
            if (row.meta.isNotEmpty()) {
                Text(
                    text = row.meta.joinToString(" · "),
                    color = colors.muted,
                    fontSize = DgTokens.Type.chipSize,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            row.toMeText?.let {
                Text(
                    text = it,
                    color = colors.accent,
                    fontSize = DgTokens.Type.chipSize,
                    fontWeight = DgTokens.Type.strongWeight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun BusChips(v: VehicleUi, showModel: Boolean) {
    val colors = Dg.colors
    val text = when (v.lowFloor) { true -> "저상"; false -> "일반"; null -> null }
    val model = if (showModel) modelText(v) else ""
    if (text != null) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(DgTokens.Radius.sign))
                .border(0.5.dp, colors.line, RoundedCornerShape(DgTokens.Radius.sign))
                .padding(horizontal = 6.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (v.lowFloor == true) LowFloorMark(true, Modifier.size(12.dp))
            Text(text, color = colors.muted, fontSize = DgTokens.Type.chipSize, maxLines = 1)
        }
    }
    if (model.isNotEmpty()) {
        Text(model, color = colors.muted, fontSize = DgTokens.Type.chipSize, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** "24년식 · 모델" (layer 상세 차종·연식), empty when neither is known. */
internal fun modelText(v: VehicleUi): String {
    val y = v.modelYear?.takeIf { it in 1900..2099 }?.let { (it % 100).toString().padStart(2, '0') + "년식" }
    return listOfNotNull(y, v.model?.trim()?.takeIf { it.isNotEmpty() }).joinToString(" · ")
}

/** "▸ 갈래 N개 · 정류장 M개" + "버스 K대": the collapsible fork row of the merged list. */
@Composable
internal fun RouteForkHead(row: RouteListRowUi.ForkHead, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Dg.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = DgTokens.Size.touch)
            .clip(RoundedCornerShape(DgTokens.Radius.control))
            .dgClickable(role = Role.Button, onClick = onClick)
            .padding(start = TrackWidth, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = DgIcons.Chevron,
            contentDescription = if (row.open) "접기" else "펼치기",
            tint = colors.muted,
            modifier = Modifier.size(16.dp).then(if (row.open) Modifier.rotate(90f) else Modifier),
        )
        Text(row.label, color = colors.fg, fontSize = DgTokens.Type.smallSize, fontWeight = DgTokens.Type.strongWeight, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (row.busCount > 0) {
            Text("버스 ${row.busCount}대", color = colors.muted, fontSize = DgTokens.Type.chipSize, maxLines = 1)
        }
    }
}

@Composable
internal fun RouteForkBranch(row: RouteListRowUi.ForkBranch, modifier: Modifier = Modifier) {
    Text(
        text = row.label,
        color = Dg.colors.muted,
        fontSize = DgTokens.Type.chipSize,
        fontWeight = DgTokens.Type.strongWeight,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth().padding(start = TrackWidth + 24.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
    )
}
