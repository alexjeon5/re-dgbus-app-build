package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.ui.DgHaptic
import net.hanggok.dgbus.android.ui.rememberDgHaptics
import androidx.compose.foundation.background
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.nav.LocalDgbus
import net.hanggok.dgbus.android.nav.recentRouteOf
import net.hanggok.dgbus.android.nav.recentStopOf
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.RouteSign
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.FavSort
import net.hanggok.dgbus.store.Favorite
import net.hanggok.dgbus.store.FavoriteKind
import net.hanggok.dgbus.store.FavoritesStore
import net.hanggok.dgbus.store.HomeExtras
import net.hanggok.dgbus.store.HomeStore
import net.hanggok.dgbus.store.HomeUiState
import net.hanggok.dgbus.store.RecentItem
import net.hanggok.dgbus.store.RecentStore
import net.hanggok.dgbus.store.StopCardUi
import net.hanggok.dgbus.store.StopCatalog

/** What a tap on a row opens. */
internal class HomeOpeners(
    val route: (routeId: String, routeNo: String?) -> Unit,
    /** Route known by number only: looked up first. */
    val routeByNo: (routeNo: String) -> Unit,
    val stop: (bsId: String) -> Unit,
    /** A route opened from a stop's arrival row: the route screen centres and highlights that stop. */
    val routeAtStop: (routeId: String, routeNo: String?, bsId: String, moveDir: String?) -> Unit = { id, no, _, _ -> route(id, no) },
)

@Composable
private fun homeListPadding(): PaddingValues {
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return PaddingValues(bottom = bottom + 24.dp)
}

@Composable
private fun HomeRefreshButton(loading: Boolean, onClick: () -> Unit) {
    if (loading) {
        Box(
            modifier = Modifier
                .size(DgTokens.Size.touch)
                .clip(RoundedCornerShape(DgTokens.Radius.pill))
                .dgClickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Dg.colors.accent)
        }
    } else {
        HomeIconAction(DgIcons.Refresh, "새로고침", onClick)
    }
}

/** Favourite stop cards, 내 근처 정류장, 즐겨찾는 노선 and 최근 검색 (web home view). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeFavoritesList(
    state: HomeUiState,
    extras: HomeExtras,
    favs: List<Favorite>,
    sort: FavSort,
    anchor: LatLng?,
    editing: Boolean,
    onEditing: (Boolean) -> Unit,
    located: Boolean,
    recents: List<RecentItem>,
    catalog: StopCatalog,
    store: HomeStore,
    favorites: FavoritesStore,
    recentStore: RecentStore,
    open: HomeOpeners,
    modifier: Modifier = Modifier,
) {
    val colors = Dg.colors
    val haptics = rememberDgHaptics()
    val stopCards = homeOrderedStopCards(state.favoriteCards, favs, sort, anchor)
    val routeFavs = favs.filter { it.kind == FavoriteKind.Route }
    val loading = state.favoriteCards.any { it.loading } || extras.nearCard?.loading == true
    val refresh: @Composable () -> Unit = { HomeRefreshButton(loading) { store.refreshCards(true) } }
    val editToggle: @Composable () -> Unit = {
        HomeTextAction(if (editing) "완료" else "편집", { onEditing(!editing) })
    }

    // Long-press drag on a handle: the picked row follows the finger, and swaps with a neighbour once half over it.
    val listState = rememberLazyListState()
    val favsNow by rememberUpdatedState(favs)
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragDy by remember { mutableFloatStateOf(0f) }
    // Swaps the picked row with a neighbour once half over it; returns the offset that stays.
    val settle: (String, Float) -> Float = remember(favorites, listState) {
        { id, offsetIn ->
            var offset = offsetIn
            val list = favsNow
            val me = list.firstOrNull { it.id == id }
            if (me != null) {
                val peers = list.filter { it.kind == me.kind }
                val i = peers.indexOfFirst { it.id == id }
                fun sizeOf(f: Favorite?): Int? {
                    val key = when (f?.kind) {
                        null -> return null
                        FavoriteKind.Stop -> "fav-${f.id}"
                        else -> "route-${f.id}"
                    }
                    return listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.size
                }
                val step = homeDragStep(offset, sizeOf(peers.getOrNull(i - 1)), sizeOf(peers.getOrNull(i + 1)))
                if (step.step != 0) {
                    homeMoveTarget(list, id, step.step)?.let { (from, to) -> favorites.move(from, to) }
                    offset = step.offsetPx
                }
            }
            offset
        }
    }
    val drag = remember(favorites, listState, settle) {
        HomeFavDrag(
            onStart = { id ->
                dragId = id
                dragDy = 0f
            },
            onDrag = { id, dy -> dragDy = settle(id, dragDy + dy) },
            onEnd = {
                dragId = null
                dragDy = 0f
            },
        )
    }
    // Near the top or bottom edge the list scrolls on its own; the row stays under the finger, so its offset takes
    // up what the list moved.
    val density = LocalDensity.current
    LaunchedEffect(dragId, listState) {
        val id = dragId ?: return@LaunchedEffect
        val edge = with(density) { 56.dp.toPx() }
        val maxStep = with(density) { 18.dp.toPx() }
        val keys = listOf<Any>("fav-$id", "route-$id")
        while (true) {
            withFrameNanos { }
            val info = listState.layoutInfo
            val row = info.visibleItemsInfo.firstOrNull { it.key in keys } ?: continue
            val delta = homeDragAutoScroll(row.offset + dragDy, row.size, info.viewportStartOffset, info.viewportEndOffset, edge, maxStep)
            if (delta == 0f) continue
            val moved = listState.scrollBy(delta)
            if (moved != 0f) dragDy = settle(id, dragDy + moved)
        }
    }
    fun pickedUp(id: String): Modifier = if (dragId == id) {
        Modifier.zIndex(1f).graphicsLayer { translationY = dragDy }.background(colors.bg)
    } else {
        Modifier
    }

    // A favourite card knows its alias, a route favourite its type: push them before the generic push of the screen.
    val recentsPush = recentStore
    val openStop: (String, String) -> Unit = { bsId, name ->
        recentStopOf(bsId, name)?.let(recentsPush::push)
        open.stop(bsId)
    }
    val openRoute: (String, String?, String?) -> Unit = { id, no, tcd ->
        recentRouteOf(no, id, tcd)?.let(recentsPush::push)
        open.route(id, no)
    }
    val openRouteAtStop: (String, String?, String, String?) -> Unit = { id, no, bsId, dir ->
        recentRouteOf(no, id, null)?.let(recentsPush::push)
        open.routeAtStop(id, no, bsId, dir)
    }
    LazyColumn(state = listState, modifier = modifier, contentPadding = homeListPadding()) {
        if (stopCards.isNotEmpty()) {
            item(key = "fav-head") {
                HomeSectionHead("즐겨찾기") {
                    if (editing) {
                        HomeTextAction("가까운 순", { favorites.setSort(FavSort.Near) }, selected = sort == FavSort.Near)
                        HomeTextAction("직접 정렬", { favorites.setSort(FavSort.Custom) }, selected = sort == FavSort.Custom)
                    } else {
                        refresh()
                    }
                    editToggle()
                }
            }
            items(stopCards, key = { "fav-${it.first.id}" }) { (fav, card) ->
                Column(modifier = pickedUp(fav.id)) {
                    HomeStopCard(
                        card = card,
                        onOpenStop = { openStop(card.bsId, card.title) },
                        onOpenRoute = { id, no, dir -> openRouteAtStop(id, no, card.bsId, dir) },
                        onRetry = { store.refreshCards(true) },
                        editBlock = if (editing) {
                            { HomeStopEdit(fav, card, sort, drag, favorites) }
                        } else {
                            null
                        },
                    )
                    HomeDivider()
                }
            }
        }

        item(key = "near-head") {
            HomeSectionHead("내 근처 정류장") { if (stopCards.isEmpty() && extras.nearCard != null) refresh() }
        }
        if (state.nearChips.isNotEmpty()) {
            item(key = "near-chips") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.nearChips, key = { it.bsId }) { stop ->
                        val on = stop.bsId == state.selectedNearBsId
                        val shape = RoundedCornerShape(DgTokens.Radius.control)
                        Column(
                            modifier = Modifier
                                .defaultMinSize(minHeight = DgTokens.Size.touch)
                                .clip(shape)
                                .background(if (on) colors.accent else colors.bg2)
                                .dgClickable(role = Role.Tab) { store.selectNearStop(stop.bsId) }
                                .semantics { selected = on }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = stop.name,
                                color = if (on) colors.onAccent else colors.fg,
                                fontSize = DgTokens.Type.smallSize,
                                fontWeight = DgTokens.Type.strongWeight,
                                maxLines = 1,
                            )
                            Text(
                                text = stop.distText,
                                color = if (on) colors.onAccent else colors.muted,
                                fontSize = 11.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        item(key = "near-body") {
            val card = extras.nearCard
            if (card != null) {
                Column {
                    HomeStopCard(
                        card = card,
                        onOpenStop = { openStop(card.bsId, card.title) },
                        onOpenRoute = { id, no, dir -> openRouteAtStop(id, no, card.bsId, dir) },
                        onRetry = { store.refreshCards(true) },
                    )
                    HomeTextAction(
                        text = card.title + " 정류장 전체 보기",
                        onClick = { openStop(card.bsId, card.title) },
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            } else {
                Text(
                    text = homeNearNote(located),
                    color = colors.muted,
                    fontSize = DgTokens.Type.smallSize,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
        item(key = "near-end") { HomeDivider() }

        if (stopCards.isEmpty()) {
            item(key = "fav-hint") {
                Column {
                    HomeSectionHead("즐겨찾기") { if (routeFavs.isNotEmpty()) editToggle() }
                    Text(
                        text = HOME_FAV_HINT,
                        color = colors.muted,
                        fontSize = DgTokens.Type.smallSize,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }

        if (routeFavs.isNotEmpty()) {
            item(key = "routes-head") {
                HomeSectionHead("즐겨찾는 노선")
            }
            if (editing) {
                items(routeFavs, key = { "route-${it.id}" }) { f ->
                    Row(
                        modifier = pickedUp(f.id).fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RouteSign(homeFavoriteRouteNo(f), f.region.takeUnless { it == Region.Unknown }, f.routeTCd == "1" || f.routeTCd == "7")
                        Box(Modifier.weight(1f))
                        HomeEditActions(f.id, f.kind, sort, drag, favorites)
                    }
                }
            } else {
                item(key = "routes-chips") {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (f in routeFavs) {
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = DgTokens.Size.touch, minHeight = DgTokens.Size.touch)
                                    .clip(RoundedCornerShape(DgTokens.Radius.control))
                                    .dgClickable(role = Role.Button) {
                                        val id = homeFavoriteRouteId(f)
                                        if (id != null) {
                                            openRoute(id, homeFavoriteRouteNo(f), f.routeTCd)
                                        } else {
                                            recentRouteOf(homeFavoriteRouteNo(f), null, f.routeTCd)?.let(recentsPush::push)
                                            open.routeByNo(homeFavoriteRouteNo(f))
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                RouteSign(homeFavoriteRouteNo(f), f.region.takeUnless { it == Region.Unknown }, f.routeTCd == "1" || f.routeTCd == "7")
                            }
                        }
                    }
                }
            }
            item(key = "routes-end") { HomeDivider() }
        }

        if (recents.isNotEmpty()) {
            item(key = "recent-head") {
                HomeSectionHead("최근 검색") {
                    HomeTextAction("전체 삭제", { recentStore.clear() }, color = colors.muted)
                }
            }
            items(recents, key = { "recent-" + homeRecentKey(it) }) { item ->
                val isFav = when (item) {
                    is RecentItem.Stop -> favs.any { it.kind == FavoriteKind.Stop && (it.bsId ?: it.id) == item.bsId }
                    is RecentItem.Route -> favs.any { it.kind == FavoriteKind.Route && it.routeNo == item.routeNo }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = DgTokens.Size.touch)
                            .dgClickable(role = Role.Button) {
                                // Opening a recent moves it to the front, like the web.
                                recentsPush.push(item)
                                when (item) {
                                    is RecentItem.Stop -> open.stop(item.bsId)
                                    is RecentItem.Route -> if (item.routeId.isNotBlank()) open.route(item.routeId, item.routeNo) else open.routeByNo(item.routeNo)
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = if (item is RecentItem.Stop) DgIcons.Search else DgIcons.Bus,
                            contentDescription = null,
                            tint = colors.muted,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = homeRecentLabel(item),
                            color = colors.fg,
                            fontSize = DgTokens.Type.bodySize,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    HomeIconAction(
                        icon = if (isFav) DgIcons.StarFilled else DgIcons.Star,
                        description = if (isFav) "즐겨찾기 해제" else "즐겨찾기",
                        tint = if (isFav) colors.accent else colors.muted,
                        onClick = {
                            when (item) {
                                is RecentItem.Stop -> {
                                    val c = catalog.entries.value.firstOrNull { it.bsId == item.bsId }
                                    favorites.toggleStop(item.bsId, item.bsNm, c?.lat, c?.lng)
                                }
                                is RecentItem.Route -> favorites.toggleRoute(item.routeNo, item.routeId, item.routeTCd.orEmpty(), null)
                            }.let { on -> if (on) haptics.perform(DgHaptic.FavoriteOn) }
                        },
                    )
                    HomeIconAction(DgIcons.Close, "삭제", { recentStore.remove(item) }, tint = colors.muted)
                }
            }
        }

        if (state.budgetWarn) {
            item(key = "budget") {
                Text(
                    text = "오늘 조회량 증가로 갱신 지연",
                    color = colors.warn,
                    fontSize = DgTokens.Type.smallSize,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}

/** Around list: status line, count notes and the rows (web `around-view`). */
@Composable
internal fun HomeAroundList(
    state: HomeUiState,
    extras: HomeExtras,
    onOpen: (net.hanggok.dgbus.store.VehicleUi) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Dg.colors
    val recentsPush = LocalDgbus.current.recents()
    val openBus: (net.hanggok.dgbus.store.VehicleUi) -> Unit = { v ->
        recentRouteOf(v.routeNo, v.routeId, v.routeTCd)?.let(recentsPush::push)
        onOpen(v)
    }
    LazyColumn(modifier = modifier, contentPadding = homeListPadding()) {
        if (state.aroundMessage.isNotEmpty()) {
            item(key = "around-message") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.refreshing || state.aroundMessage.startsWith("찾는") || state.aroundMessage.startsWith("다시 찾는")) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.accent)
                    }
                    Text(
                        text = state.aroundMessage,
                        color = colors.muted,
                        fontSize = DgTokens.Type.smallSize,
                        lineHeight = 18.sp,
                    )
                }
            }
        }
        if (state.rows.isEmpty() && extras.emptyText.isNotEmpty()) {
            item(key = "around-empty") {
                Text(
                    text = extras.emptyText,
                    color = colors.muted,
                    fontSize = DgTokens.Type.smallSize,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                )
            }
        }
        items(state.rows, key = { "bus-" + it.vehicle.id }) { row ->
            HomeAroundRow(row, openBus)
            HomeDivider()
        }
        if (extras.awayNote.isNotEmpty()) {
            item(key = "around-away") {
                Text(
                    text = extras.awayNote,
                    color = colors.muted,
                    fontSize = DgTokens.Type.smallSize,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}
