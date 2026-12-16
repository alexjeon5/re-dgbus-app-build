package net.hanggok.dgbus.android.screens.route

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.FlatIconButton
import net.hanggok.dgbus.android.ui.RouteSign
import net.hanggok.dgbus.store.DirTabUi
import net.hanggok.dgbus.store.FollowBarUi
import net.hanggok.dgbus.store.GapStripUi
import net.hanggok.dgbus.store.NearPinUi
import net.hanggok.dgbus.store.RouteUiState

private val tnum = TextStyle(fontFeatureSettings = "tnum")

/** Route head: back, sign, "A ↔ B" + status, ★, close. */
@Composable
internal fun RouteHeadRow(
    state: RouteUiState,
    favorite: Boolean,
    onBack: (() -> Unit)?,
    onToggleFavorite: () -> Unit,
) {
    val colors = Dg.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (onBack != null) FlatIconButton(DgIcons.Back, onBack, contentDescription = "뒤로")
        else Box(Modifier.padding(start = 8.dp))
        if (state.routeNo.isNotBlank()) {
            RouteSign(routeNo = state.routeNo, region = state.region, express = state.express)
        }
        Column(modifier = Modifier.weight(1f).padding(start = 6.dp)) {
            val sub = state.subtitle.ifBlank { state.typeLabel }
            if (sub.isNotBlank()) {
                Text(sub, color = colors.fg, fontSize = DgTokens.Type.bodySize, fontWeight = DgTokens.Type.strongWeight, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val status = listOf(state.typeLabel.takeIf { it != sub }.orEmpty(), state.statusText).filter { it.isNotBlank() }.joinToString(" · ")
            if (status.isNotEmpty()) {
                Text(
                    text = status,
                    color = if (state.statusStale) colors.muted else colors.fg,
                    fontSize = DgTokens.Type.chipSize,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (state.routeNo.isNotBlank()) {
            FlatIconButton(
                icon = if (favorite) DgIcons.StarFilled else DgIcons.Star,
                onClick = onToggleFavorite,
                contentDescription = if (favorite) "즐겨찾기 해제" else "즐겨찾기",
                tint = if (favorite) colors.accent else null,
            )
        }
        if (onBack != null) FlatIconButton(DgIcons.Close, onBack, contentDescription = "노선 닫기")
    }
}

/** "{종점} 방면 N대" tabs; nothing with fewer than two directions (a circular route has one). */
@Composable
internal fun DirTabs(tabs: List<DirTabUi>, active: String?, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    if (tabs.size < 2) return
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.control)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(shape)
            .background(colors.bg2)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (t in tabs) {
            val on = t.dir == active
            val tabShape = RoundedCornerShape(DgTokens.Radius.control - 3.dp)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 38.dp)
                    .clip(tabShape)
                    .then(if (on) Modifier.background(colors.bg).border(0.5.dp, colors.line, tabShape) else Modifier)
                    .dgClickable(role = Role.Tab) { onPick(t.dir) }
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = t.title,
                    color = if (on) colors.fg else colors.muted,
                    fontSize = DgTokens.Type.smallSize,
                    fontWeight = if (on) DgTokens.Type.strongWeight else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = " ${t.count}대",
                    color = if (on) colors.accent else colors.muted,
                    fontSize = DgTokens.Type.chipSize,
                    fontWeight = DgTokens.Type.strongWeight,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
internal fun BranchChips(chips: List<BranchChip>, onPick: (String?) -> Unit) {
    if (chips.isEmpty()) return
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items = chips, key = { it.key }) { chip -> RouteChip(chip.label, chip.selected) { onPick(chip.routeId) } }
    }
}

/** Selectable pill: 44 dp touch height around a 32 dp visual. */
@Composable
internal fun RouteChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.pill)
    Box(modifier = Modifier.heightIn(min = DgTokens.Size.touch).clip(shape).dgClickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .heightIn(min = DgTokens.Size.chip)
                .clip(shape)
                .background(if (selected) colors.accentSoft else colors.bg2)
                .then(if (selected) Modifier.border(1.dp, colors.accent, shape) else Modifier)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = if (selected) colors.accent else colors.fg,
                fontSize = DgTokens.Type.chipSize,
                fontWeight = if (selected) DgTokens.Type.strongWeight else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Nearest stop to me on this route: ETA of the next bus; tap opens the stop. */
@Composable
internal fun NearPinCard(pin: NearPinUi, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.block)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(shape)
            .background(colors.bg2)
            .dgClickable(role = Role.Button, onClick = onClick)
            .heightIn(min = DgTokens.Size.touch)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(pin.label, color = colors.accent, fontSize = DgTokens.Type.chipSize, fontWeight = DgTokens.Type.strongWeight, maxLines = 1)
            Text(pin.stopName, color = colors.fg, fontSize = DgTokens.Type.bodySize, fontWeight = DgTokens.Type.strongWeight, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (pin.meta.isNotBlank()) Text(pin.meta, color = colors.muted, fontSize = DgTokens.Type.chipSize, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (pin.eta.isNotBlank()) {
            Text(
                text = pin.eta,
                color = if (pin.pre) colors.muted else colors.accent,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                style = tnum,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** Dispatch-gap strip (layer 배차 간격 띠): the direction as a line, a dot per bus, me as a ring. */
@Composable
internal fun GapStrip(strip: GapStripUi, modifier: Modifier = Modifier) {
    val colors = Dg.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .semantics { contentDescription = "배차 간격" },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(16.dp)) {
            val cy = size.height / 2f
            val pad = 6.dp.toPx()
            val w = size.width - pad * 2
            drawLine(colors.line, Offset(pad, cy), Offset(pad + w, cy), 3.dp.toPx())
            for (f in strip.busFractions) drawCircle(colors.accent, 5.dp.toPx(), Offset(pad + w * f.toFloat().coerceIn(0f, 1f), cy))
            strip.meFraction?.let { f ->
                drawCircle(colors.fg, 6.dp.toPx(), Offset(pad + w * f.toFloat().coerceIn(0f, 1f), cy), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(strip.startName, color = colors.muted, fontSize = DgTokens.Type.chipSize, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text(strip.endName, color = colors.muted, fontSize = DgTokens.Type.chipSize, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        }
    }
}

/**
 * First/last bus line, closed-day and representative-branch lines: plain muted text, only the non-empty ones.
 * With [serviceRows] the service line is a button (web `updateServiceLine`) that lists them below when [open].
 */
@Composable
internal fun RouteNotes(
    serviceLine: String,
    serviceRows: List<String>,
    open: Boolean,
    onToggle: () -> Unit,
    others: List<String>,
) {
    val colors = Dg.colors
    val noteMod = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)
    if (serviceLine.isNotBlank()) {
        if (serviceRows.isEmpty()) {
            Text(serviceLine, color = colors.muted, fontSize = DgTokens.Type.chipSize, lineHeight = 17.sp, modifier = noteMod)
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = DgTokens.Size.touch)
                    .dgClickable(role = Role.Button, onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(serviceLine, color = colors.muted, fontSize = DgTokens.Type.chipSize, lineHeight = 17.sp, modifier = Modifier.weight(1f, fill = false))
                Icon(
                    imageVector = if (open) DgIcons.ArrowUp else DgIcons.ArrowDown,
                    contentDescription = if (open) "접기" else "펼치기",
                    tint = colors.muted,
                    modifier = Modifier.size(14.dp),
                )
            }
            if (open) {
                for (t in serviceRows) {
                    Text(t, color = colors.muted, fontSize = DgTokens.Type.chipSize, lineHeight = 17.sp, modifier = Modifier.fillMaxWidth().padding(start = 28.dp, end = 16.dp, top = 2.dp, bottom = 2.dp))
                }
            }
        }
    }
    for (t in others) {
        Text(t, color = colors.muted, fontSize = DgTokens.Type.chipSize, lineHeight = 17.sp, modifier = noteMod)
    }
}

/** Follow bar (web `#follow-bar`): who is followed, live status, next stop / near-stop lines and the actions. */
@Composable
internal fun FollowBar(
    bar: FollowBarUi,
    state: RouteUiState,
    refollow: Boolean,
    /** null = the controller cannot start a ride by hand (no "탑승하기"). */
    onRide: (() -> Unit)?,
    onStop: () -> Unit,
    onRefollow: () -> Unit,
) {
    val colors = Dg.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RouteSign(routeNo = bar.routeNo, region = state.region, express = state.express)
            Column(modifier = Modifier.weight(1f)) {
                Text(bar.title, color = colors.fg, fontSize = DgTokens.Type.bodySize, fontWeight = DgTokens.Type.strongWeight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(bar.status, color = if (bar.stale) colors.muted else colors.accent, fontSize = DgTokens.Type.chipSize, maxLines = 1, overflow = TextOverflow.Ellipsis)
                bar.vehLine?.let { Text(it, color = colors.muted, fontSize = DgTokens.Type.chipSize, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            TextAction("그만 보기", onStop)
        }
        if (bar.detail.isNotBlank()) Text(bar.detail, color = colors.fg, fontSize = DgTokens.Type.smallSize, maxLines = 2, overflow = TextOverflow.Ellipsis)
        bar.toMe?.let { Text(it, color = colors.accent, fontSize = DgTokens.Type.smallSize, fontWeight = DgTokens.Type.strongWeight, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        val ride = onRide.takeIf { bar.canRide }
        if (refollow || ride != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (refollow) PillButton("다시 따라가기", primary = false, onClick = onRefollow)
                if (ride != null) PillButton("탑승하기", primary = true, onClick = ride)
            }
        }
    }
}

@Composable
internal fun TextAction(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.heightIn(min = DgTokens.Size.touch).clip(RoundedCornerShape(DgTokens.Radius.control)).dgClickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Dg.colors.muted, fontSize = DgTokens.Type.smallSize, fontWeight = DgTokens.Type.strongWeight, maxLines = 1, softWrap = false)
    }
}

/** 44 dp button: filled accent when [primary], else a hairline outline. */
@Composable
internal fun PillButton(label: String, primary: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.control)
    Box(
        modifier = modifier
            .heightIn(min = DgTokens.Size.touch)
            .clip(shape)
            .background(if (primary) (if (enabled) colors.accent else colors.bg2) else colors.bg)
            .then(if (primary) Modifier else Modifier.border(1.dp, colors.line, shape))
            .dgClickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = when {
                primary && enabled -> colors.onAccent
                primary -> colors.muted
                else -> colors.fg
            },
            fontSize = DgTokens.Type.smallSize,
            fontWeight = DgTokens.Type.strongWeight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
