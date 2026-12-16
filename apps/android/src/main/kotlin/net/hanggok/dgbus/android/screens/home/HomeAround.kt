package net.hanggok.dgbus.android

import androidx.compose.foundation.border
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.nav.LocalDgbus
import net.hanggok.dgbus.android.nav.recentRouteOf
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.RouteSign
import net.hanggok.dgbus.store.AroundRowUi
import net.hanggok.dgbus.store.Trend
import net.hanggok.dgbus.store.VehicleUi
import net.hanggok.dgbus.store.aroundCardDir
import net.hanggok.dgbus.store.aroundCardSub

private val tnum = TextStyle(fontFeatureSettings = "tnum")

/** One row of the around list: sign, direction and vehicle meta, big distance and state. Buses moving away are dimmed. */
@Composable
internal fun HomeAroundRow(
    row: AroundRowUi,
    onOpen: (VehicleUi) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Dg.colors
    val v = row.vehicle
    val openable = v.routeId != null
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .alpha(if (row.trend == Trend.Away) 0.55f else 1f)
            .then(if (openable) Modifier.dgClickable(role = Role.Button) { onOpen(v) } else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RouteSign(v.routeNo, v.region.takeUnless { it == Region.Unknown }, v.express)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = row.title,
                color = colors.fg,
                fontSize = DgTokens.Type.bodySize,
                fontWeight = FontWeight.Medium,
                lineHeight = 20.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.meta.isNotEmpty()) {
                Text(
                    text = row.meta.joinToString(" · "),
                    color = colors.muted,
                    fontSize = DgTokens.Type.chipSize,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            if (row.distText.isNotEmpty()) {
                Text(
                    text = row.distText,
                    color = colors.fg,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    style = tnum,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (row.stateText.isNotEmpty()) {
                Text(
                    text = row.stateText,
                    color = if (row.trend == Trend.Toward) colors.accent else colors.muted,
                    fontSize = DgTokens.Type.chipSize,
                    fontWeight = if (row.trend != null) DgTokens.Type.strongWeight else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** Swipeable cards of the collapsed sheet (web `.around-cards`): the centred card selects its bus on the map. */
@Composable
internal fun HomeAroundCards(
    rows: List<AroundRowUi>,
    pagerState: PagerState,
    emptyText: String,
    onOpen: (VehicleUi) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (rows.isEmpty()) {
        if (emptyText.isNotEmpty()) {
            Text(
                text = emptyText,
                color = Dg.colors.muted,
                fontSize = DgTokens.Type.smallSize,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        return
    }
    val recentsPush = LocalDgbus.current.recents()
    val openBus: (VehicleUi) -> Unit = { v ->
        recentRouteOf(v.routeNo, v.routeId, v.routeTCd)?.let(recentsPush::push)
        onOpen(v)
    }
    HorizontalPager(
        state = pagerState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        pageSize = PageSize.Fixed(220.dp),
        pageSpacing = 12.dp,
        key = { rows.getOrNull(it)?.vehicle?.id ?: "page-$it" },
    ) { page ->
        val row = rows.getOrNull(page) ?: return@HorizontalPager
        HomeAroundCard(row, selected = pagerState.currentPage == page, onOpen = openBus)
    }
}

@Composable
private fun HomeAroundCard(row: AroundRowUi, selected: Boolean, onOpen: (VehicleUi) -> Unit) {
    val colors = Dg.colors
    val v = row.vehicle
    val shape = RoundedCornerShape(DgTokens.Radius.block)
    val dir = aroundCardDir(v)
    Column(
        modifier = Modifier
            .width(220.dp)
            .clip(shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) colors.fg else colors.line, shape)
            .alpha(if (row.trend == Trend.Away && !selected) 0.55f else 1f)
            .then(if (v.routeId != null) Modifier.dgClickable(role = Role.Button) { onOpen(v) } else Modifier)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            RouteSign(v.routeNo, v.region.takeUnless { it == Region.Unknown }, v.express)
            Text(
                text = row.distText,
                color = colors.fg,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                style = tnum,
                maxLines = 1,
                softWrap = false,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Text(
                text = dir,
                color = colors.fg,
                fontSize = DgTokens.Type.chipSize,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (row.stateText.isNotEmpty()) {
                Text(
                    text = row.stateText,
                    color = if (row.trend == Trend.Toward) colors.accent else colors.muted,
                    fontSize = DgTokens.Type.chipSize,
                    fontWeight = DgTokens.Type.strongWeight,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (v.routeId != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = aroundCardSub(v) + "노선",
                    color = colors.muted,
                    fontSize = DgTokens.Type.chipSize,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(DgIcons.Chevron, contentDescription = null, tint = colors.muted, modifier = Modifier.size(14.dp))
            }
        }
    }
}
