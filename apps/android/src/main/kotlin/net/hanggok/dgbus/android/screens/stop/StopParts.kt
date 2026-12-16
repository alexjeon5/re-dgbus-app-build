package net.hanggok.dgbus.android.screens.stop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.EmptyHint
import net.hanggok.dgbus.android.ui.FlatIconButton
import net.hanggok.dgbus.android.ui.LowFloorMark
import net.hanggok.dgbus.android.ui.RouteSign
import net.hanggok.dgbus.store.ArrivalGroupUi
import net.hanggok.dgbus.store.ArrivalRowUi
import net.hanggok.dgbus.store.BusLineUi
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.android.screens.route.PillButton
import net.hanggok.dgbus.store.CurRouteBlockUi
import net.hanggok.dgbus.store.TimeCellUi

private val TIME_COL = 66.dp
private val SIGN_COL = 52.dp
private val TNUM = TextStyle(fontFeatureSettings = "tnum")

/**
 * Fixed region under the sheet handle: back chip + close, then name with refresh and star,
 * then the stop number and the opposite stop when there are any.
 */
@Composable
internal fun StopHeader(
    title: String,
    crumb: String?,
    numberLine: String?,
    opposite: CatalogStopUi?,
    favorite: Boolean,
    refreshing: Boolean,
    onBack: (() -> Unit)?,
    onRefresh: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpposite: () -> Unit,
) {
    val colors = Dg.colors
    Column(modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 4.dp)) {
        if (onBack != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier
                        .height(DgTokens.Size.touch)
                        .clip(RoundedCornerShape(DgTokens.Radius.control))
                        .dgClickable(role = Role.Button, onClick = onBack)
                        .semantics { contentDescription = if (crumb != null) "$crumb 화면으로 돌아가기" else "뒤로" }
                        .padding(start = 6.dp, end = if (crumb != null) 12.dp else 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(DgIcons.Back, contentDescription = null, tint = colors.fg, modifier = Modifier.size(20.dp))
                    if (crumb != null) {
                        Text(
                            text = crumb,
                            color = colors.muted,
                            fontSize = DgTokens.Type.smallSize,
                            fontWeight = DgTokens.Type.strongWeight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box(modifier = Modifier.weight(1f))
                FlatIconButton(icon = DgIcons.Close, onClick = onBack, contentDescription = "닫기")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 4.dp),
                color = colors.fg,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = DgTokens.Type.strongWeight,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            RefreshButton(refreshing = refreshing, onClick = onRefresh)
            FlatIconButton(
                icon = if (favorite) DgIcons.StarFilled else DgIcons.Star,
                onClick = onToggleFavorite,
                contentDescription = if (favorite) "즐겨찾기 해제" else "즐겨찾기",
                tint = if (favorite) colors.warn else colors.fg,
            )
        }
        if (numberLine != null || opposite != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (numberLine != null) {
                    Text(
                        text = numberLine,
                        color = colors.muted,
                        fontSize = DgTokens.Type.smallSize,
                        maxLines = 1,
                        style = TNUM,
                    )
                }
                if (opposite != null) {
                    Row(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .height(DgTokens.Size.chip)
                            .clip(RoundedCornerShape(DgTokens.Radius.pill))
                            .background(colors.bg2)
                            .dgClickable(role = Role.Button, onClick = onOpposite)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = oppositeLabel(opposite),
                            color = colors.fg,
                            fontSize = DgTokens.Type.smallSize,
                            fontWeight = DgTokens.Type.strongWeight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RefreshButton(refreshing: Boolean, onClick: () -> Unit) {
    val colors = Dg.colors
    Box(
        modifier = Modifier
            .size(DgTokens.Size.touch)
            .clip(CircleShape)
            .dgClickable(enabled = !refreshing, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "도착 정보 새로고침" },
        contentAlignment = Alignment.Center,
    ) {
        if (refreshing) {
            CircularProgressIndicator(
                color = colors.accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp),
            )
        } else {
            Icon(DgIcons.Refresh, contentDescription = null, tint = colors.fg, modifier = Modifier.size(20.dp))
        }
    }
}

/** Current route: title, up to two buses, and the 5-dot track to this stop. */
@Composable
internal fun CurrentRouteBlock(
    block: CurRouteBlockUi,
    showVno: Boolean,
    onClick: (() -> Unit)?,
    onAction: (BlockAction) -> Unit = {},
) {
    val colors = Dg.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(DgTokens.Radius.block))
            .background(colors.bg2)
            .then(if (onClick != null) Modifier.dgClickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = block.title,
            color = colors.fg,
            fontSize = DgTokens.Type.bodySize,
            fontWeight = DgTokens.Type.strongWeight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        block.buses.forEach { bus -> BlockBus(bus, showVno) }
        trackBus(block.trackIndex, block.trackLength)?.let { TrackLine(it, block.trackLength) }
        val buttons = blockButtons(block)
        if (buttons.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                buttons.forEach { b ->
                    PillButton(b.label, primary = b.primary, modifier = Modifier.weight(1f), onClick = { onAction(b.action) })
                }
            }
        }
    }
}

@Composable
private fun BlockBus(bus: BusLineUi, showVno: Boolean) {
    val colors = Dg.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = bus.gapText,
            color = colors.fg,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
        val text = busLineText(bus, showVno)
        if (bus.lowFloor == true || text.isNotEmpty()) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                LowFloorMark(bus.lowFloor)
                Text(
                    text = text,
                    color = colors.muted,
                    fontSize = DgTokens.Type.smallSize,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TrackLine(bus: TrackBus, length: Int) {
    val colors = Dg.colors
    Canvas(modifier = Modifier.fillMaxWidth().height(16.dp).semantics { contentDescription = "정류장까지 위치" }) {
        val pad = 8.dp.toPx()
        val w = size.width - 2 * pad
        val cy = size.height / 2
        drawLine(colors.line, Offset(pad, cy), Offset(pad + w, cy), strokeWidth = 2.dp.toPx())
        for (k in 0 until length) {
            val x = pad + w * k / length
            drawCircle(if (k < bus.passedDots) colors.passed else colors.muted, radius = 3.dp.toPx(), center = Offset(x, cy))
        }
        drawCircle(colors.fg, radius = 6.dp.toPx(), center = Offset(pad + w, cy))
        val bx = pad + w * bus.fraction
        drawCircle(colors.accent.copy(alpha = if (bus.far) 0.4f else 1f), radius = 7.dp.toPx(), center = Offset(bx, cy))
    }
}

/** List title plus the two column titles ("이번 차", "다음 차"). */
@Composable
internal fun StopListHead(label: String, showNext: Boolean) {
    val colors = Dg.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = colors.muted,
            fontSize = DgTokens.Type.chipSize,
            fontWeight = DgTokens.Type.strongWeight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        ColumnTitle("이번 차")
        if (showNext) ColumnTitle("다음 차")
    }
}

@Composable
private fun ColumnTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier.width(TIME_COL),
        color = Dg.colors.muted,
        fontSize = DgTokens.Type.chipSize,
        fontWeight = DgTokens.Type.strongWeight,
        textAlign = TextAlign.End,
        maxLines = 1,
    )
}

/**
 * One arrival row, three lines: direction, front bus, rear bus, and the two time columns.
 * [sign] is the route number on a head row; child rows leave the sign column empty.
 * [open] is null for a row without children, else the state of the ▾ toggle.
 */
@Composable
internal fun ArrivalRowView(
    row: ArrivalRowUi,
    sign: ArrivalGroupUi?,
    open: Boolean?,
    soon: Boolean,
    child: Boolean,
    showNext: Boolean,
    showVno: Boolean,
    onClick: (() -> Unit)?,
    onSignClick: (() -> Unit)?,
) {
    val colors = Dg.colors
    val dim = row.ended || row.closed
    Column(modifier = Modifier.fillMaxWidth().then(if (child) Modifier.background(colors.bg2) else Modifier)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 64.dp)
                .then(if (onClick != null) Modifier.dgClickable(role = Role.Button, onClick = onClick) else Modifier)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(SIGN_COL)
                    .then(
                        if (sign != null && onSignClick != null) {
                            Modifier.dgClickable(role = Role.Button, onClick = onSignClick)
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (sign != null) RouteSign(sign.routeNo, signRegion(sign.routeTCd), sign.express)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = row.label,
                        modifier = Modifier.weight(1f, fill = false),
                        color = if (dim) colors.muted else colors.fg,
                        fontSize = DgTokens.Type.bodySize,
                        lineHeight = 20.sp,
                        fontWeight = DgTokens.Type.strongWeight,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (open != null) {
                        Icon(
                            imageVector = if (open) DgIcons.ArrowUp else DgIcons.ArrowDown,
                            contentDescription = if (open) "접기" else "펼치기",
                            tint = colors.muted,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                row.front?.takeUnless { it.isEmpty() }?.let { BusLine(it, showVno) }
                row.rear?.takeUnless { it.isEmpty() }?.let { BusLine(it, showVno) }
            }
            TimeCellView(row.t1, soon = soon, dim = dim)
            if (showNext) TimeCellView(row.t2, soon = false, dim = dim)
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.line)
    }
}

@Composable
private fun BusLine(line: BusLineUi, showVno: Boolean) {
    val colors = Dg.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (line.gapText.isNotBlank()) {
            Text(
                text = line.gapText,
                color = colors.fg,
                fontSize = DgTokens.Type.chipSize,
                lineHeight = 16.sp,
                fontWeight = DgTokens.Type.strongWeight,
                maxLines = 1,
                softWrap = false,
            )
        }
        LowFloorMark(line.lowFloor)
        val text = busLineText(line, showVno)
        if (text.isNotEmpty()) {
            Text(
                text = text,
                modifier = Modifier.weight(1f, fill = false),
                color = colors.muted,
                fontSize = DgTokens.Type.chipSize,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TimeCellView(cell: TimeCellUi, soon: Boolean, dim: Boolean) {
    val colors = Dg.colors
    val v = cellView(cell)
    val color = when {
        v.none || dim || v.estimated -> colors.muted
        soon -> colors.accent
        else -> colors.fg
    }
    Column(
        modifier = Modifier.width(TIME_COL),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.Center,
    ) {
        if (v.gap.isNotBlank()) {
            Text(
                text = v.gap,
                color = colors.muted,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 1,
                softWrap = false,
            )
        }
        Text(
            text = v.main,
            color = color,
            fontSize = if (v.pre || dim) DgTokens.Type.smallSize else 16.sp,
            lineHeight = if (v.pre || dim) 17.sp else 20.sp,
            fontWeight = if (v.none || v.estimated) FontWeight.Normal else FontWeight.Bold,
            fontStyle = if (v.estimated) FontStyle.Italic else FontStyle.Normal,
            textAlign = TextAlign.End,
            style = TNUM,
            maxLines = 2,
        )
        if (v.clock != null) {
            Text(
                text = v.clock,
                color = colors.muted,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 1,
                style = TNUM,
            )
        }
    }
}

@Composable
internal fun StopNote(text: String, loading: Boolean) {
    if (loading) {
        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Dg.colors.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(26.dp))
        }
    } else {
        EmptyHint(text)
    }
}

@Composable
internal fun StopFoot(lines: List<String>) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        lines.forEach { line ->
            Text(text = line, color = Dg.colors.muted, fontSize = DgTokens.Type.chipSize, lineHeight = 16.sp)
        }
    }
}
