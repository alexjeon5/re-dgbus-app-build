package net.hanggok.dgbus.android.screens.ride

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.hanggok.dgbus.android.ride.rideConfirmLabel
import net.hanggok.dgbus.android.ride.rideLeftText
import net.hanggok.dgbus.android.ride.rideRecentChips
import net.hanggok.dgbus.android.ride.rideTrackIndices
import net.hanggok.dgbus.android.screens.route.PillButton
import net.hanggok.dgbus.android.screens.route.RouteChip
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.store.RideUiState
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.VehicleUi

private val tnum = TextStyle(fontFeatureSettings = "tnum")

/** "{no} · {plate} 에 타셨나요?" — the detection prompt (web notice `prompt`), with its two actions. */
@Composable
internal fun RidePromptCard(s: RideUiState, onAccept: () -> Unit, onDismiss: () -> Unit) {
    val colors = Dg.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(DgTokens.Radius.block))
            .background(colors.accentSoft)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "${s.routeNo} · ${s.vehicleLabel} 에 타셨나요?",
            color = colors.fg,
            fontSize = DgTokens.Type.bodySize,
            fontWeight = DgTokens.Type.strongWeight,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("네, 내릴 곳 고르기", primary = true, onClick = onAccept)
            PillButton("아니요", primary = false, onClick = onDismiss)
        }
    }
}

/** Pick phase header: question, recent drop-offs the bus has not passed, confirm / cancel. */
@Composable
internal fun RidePickBlock(
    s: RideUiState,
    onPickRecent: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = Dg.colors
    Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "어디서 내리세요?",
            color = colors.fg,
            fontSize = DgTokens.Type.bodySize,
            fontWeight = DgTokens.Type.strongWeight,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        val chips = rideRecentChips(s)
        if (chips.isNotEmpty()) {
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(items = chips, key = { it.bsId }) { r ->
                    RouteChip("최근: ${r.name}", selected = s.targetBsId == r.bsId) { onPickRecent(r.bsId) }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillButton(rideConfirmLabel(s), primary = true, enabled = s.targetBsId != null, modifier = Modifier.weight(1f), onClick = onConfirm)
            PillButton("취소", primary = false, onClick = onCancel)
        }
    }
}

/** One selectable stop of the pick list. */
@Composable
internal fun RidePickRow(stop: RouteStopUi, selected: Boolean, onClick: () -> Unit) {
    val colors = Dg.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DgTokens.Size.touch)
            .clip(RoundedCornerShape(DgTokens.Radius.control))
            .then(if (selected) Modifier.background(colors.accentSoft) else Modifier)
            .dgClickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stop.name,
            color = if (selected) colors.accent else colors.fg,
            fontSize = DgTokens.Type.bodySize,
            fontWeight = if (selected) DgTokens.Type.strongWeight else FontWeight.Normal,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (selected) Text("내릴 곳", color = colors.accent, fontSize = DgTokens.Type.chipSize, fontWeight = DgTokens.Type.strongWeight)
    }
}

/** "{plate} · 31km/h" / "· 정차 중" for the riding block (web `ride.veh` + speed). */
internal fun rideBusLine(s: RideUiState, v: VehicleUi?): String {
    val speed = if (v != null && v.basis == net.hanggok.dgbus.store.PositionBasis.Precise) {
        val k = v.speedKmh
        if (k != null && k > 0) "${k.toInt()}km/h" else "정차 중"
    } else null
    return listOfNotNull(s.vehicleLabel.takeIf { it.isNotBlank() }, speed).joinToString(" · ")
}

/** Riding block: target, "다음 …", stops left, 5-dot track, note and the two actions. */
@Composable
internal fun RideRidingBlock(
    s: RideUiState,
    busLine: String,
    onChangeTarget: () -> Unit,
    onEnd: () -> Unit,
) {
    val colors = Dg.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(DgTokens.Radius.block))
            .background(colors.bg2)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text("내릴 곳", color = colors.muted, fontSize = DgTokens.Type.chipSize)
                Text(s.targetName.orEmpty(), color = colors.fg, fontSize = 18.sp, fontWeight = DgTokens.Type.strongWeight, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(rideLeftText(s.stopsLeft), color = colors.accent, fontSize = 22.sp, fontWeight = FontWeight.Bold, style = tnum, maxLines = 1, softWrap = false)
                s.nextStopName?.let { Text("다음 $it", color = colors.muted, fontSize = DgTokens.Type.chipSize, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        RideTrack(s)
        if (busLine.isNotBlank()) Text(busLine, color = colors.muted, fontSize = DgTokens.Type.chipSize, maxLines = 1)
        if (s.note.isNotBlank()) Text(s.note, color = colors.muted, fontSize = DgTokens.Type.chipSize, lineHeight = 16.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("내릴 곳 변경", primary = false, modifier = Modifier.weight(1f), onClick = onChangeTarget)
            PillButton("탑승 종료", primary = true, modifier = Modifier.weight(1f), onClick = onEnd)
        }
    }
}

/** Up to five dots: the bus (filled accent) at the first, the target (ring) at the last, stop names under both ends. */
@Composable
private fun RideTrack(s: RideUiState) {
    val colors = Dg.colors
    val idx = rideTrackIndices(s)
    if (idx.size < 2) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(modifier = Modifier.fillMaxWidth().height(16.dp)) {
            val pad = 8.dp.toPx()
            val w = size.width - pad * 2
            val cy = size.height / 2f
            val n = idx.size
            val xs = List(n) { i -> pad + w * i / (n - 1) }
            for (i in 0 until n - 1) drawLine(if (i == 0) colors.accent else colors.line, Offset(xs[i], cy), Offset(xs[i + 1], cy), 3.dp.toPx())
            for (i in 0 until n) {
                val c = Offset(xs[i], cy)
                when (i) {
                    0 -> drawCircle(colors.accent, 6.dp.toPx(), c)
                    n - 1 -> {
                        drawCircle(colors.bg2, 6.dp.toPx(), c)
                        drawCircle(colors.accent, 6.dp.toPx(), c, style = Stroke(2.5.dp.toPx()))
                    }
                    else -> drawCircle(colors.muted, 3.5.dp.toPx(), c)
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(s.stops.getOrNull(idx.first())?.name.orEmpty(), color = colors.muted, fontSize = DgTokens.Type.chipSize, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text(s.stops.getOrNull(idx.last())?.name.orEmpty(), color = colors.fg, fontSize = DgTokens.Type.chipSize, fontWeight = DgTokens.Type.strongWeight, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        }
    }
}
