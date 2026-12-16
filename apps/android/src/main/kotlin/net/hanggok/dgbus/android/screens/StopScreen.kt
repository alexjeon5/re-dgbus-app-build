package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.ui.DgHaptic
import net.hanggok.dgbus.android.ui.rememberDgHaptics
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.hanggok.dgbus.android.nav.LocalDgbus
import net.hanggok.dgbus.android.screens.stop.ArrivalRowView
import net.hanggok.dgbus.android.screens.stop.BlockAction
import net.hanggok.dgbus.android.screens.stop.CurrentRouteBlock
import net.hanggok.dgbus.android.screens.stop.StopFoot
import net.hanggok.dgbus.android.screens.stop.StopHeader
import net.hanggok.dgbus.android.screens.stop.StopItem
import net.hanggok.dgbus.android.screens.stop.StopListHead
import net.hanggok.dgbus.android.screens.stop.StopNote
import net.hanggok.dgbus.android.screens.stop.crumbLabel
import net.hanggok.dgbus.android.screens.stop.isStopFavorite
import net.hanggok.dgbus.android.screens.stop.starStopsOf
import net.hanggok.dgbus.android.screens.stop.stopItems
import net.hanggok.dgbus.android.screens.stop.stopNumberLine
import net.hanggok.dgbus.android.ui.ScreenFrame
import net.hanggok.dgbus.store.FavoritesStore
import net.hanggok.dgbus.store.StopStore
import net.hanggok.dgbus.store.StopUiState

/** Position of the stop with its map label; null until the lookup found both coordinates (kept for HomeLogicTest). */
internal fun stopMapPoint(state: StopUiState): Pair<LatLngD, MapStop>? {
    val lat = state.lat ?: return null
    val lng = state.lng ?: return null
    val label = state.name?.takeIf { it.isNotBlank() } ?: state.bsId
    return LatLngD(lat, lng) to MapStop(bsId = state.bsId, name = label, lat = lat, lng = lng)
}

/**
 * Stop screen: header (crumb, name, refresh, star, opposite stop), the current-route block when the
 * stop was opened from a route, then the arrival rows grouped by route number.
 *
 * [onOpenStop] opens another stop (the opposite one); without it the map just moves there.
 * [previousLabel] names the screen behind this one ("홈", "내 주변", "검색"); when null the route
 * number of the current-route block stands in.
 */
@Composable
fun StopScreen(
    store: StopStore,
    favorites: FavoritesStore,
    onOpenRoute: (routeId: String, routeNo: String?, moveDir: String?) -> Unit,
    onBack: (() -> Unit)? = null,
    onOpenStop: ((bsId: String) -> Unit)? = null,
    previousLabel: String? = null,
    /** Close the stop and follow this vehicle on the route screen; null when the stop was not opened from a route. */
    onFollowBus: ((vehicleId: String) -> Unit)? = null,
    /** Close the stop and show the other direction of the route around this stop. */
    onReverseDir: ((dir: String) -> Unit)? = null,
) {
    val state by store.state.collectAsStateWithLifecycle()
    val favItems by favorites.items.collectAsStateWithLifecycle()
    val settings = LocalDgbus.current.settings
    val haptics = rememberDgHaptics()
    val hasError = state.arrivalError != null
    LaunchedEffect(hasError) { if (hasError) haptics.perform(DgHaptic.Error) }
    val layers by settings.layers.collectAsStateWithLifecycle()

    val title = state.name?.takeIf { it.isNotBlank() } ?: state.bsId
    val isFavorite = remember(favItems, state.bsId) { isStopFavorite(favItems, state.bsId) }
    val items = remember(state, layers.showLiveTime) { stopItems(state, layers.showLiveTime) }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val scene = LocalMapScene.current
    val panelMode = LocalPanelMode.current
    var sheetPx by remember { mutableIntStateOf(0) }
    val stars = remember(favItems) { starStopsOf(favItems) }
    LaunchedEffect(state.bsId, layers, stars, sheetPx, panelMode) {
        scene.stop = SceneLayer(
            selectedBsId = state.bsId,
            starStops = stars,
            showCatalog = true,
            routeOpen = false,
            layers = layers,
            insets = if (panelMode) MapInsetsPx.Zero else MapInsetsPx(bottom = sheetPx),
        )
    }
    val sheetReady = panelMode || sheetPx > 0
    LaunchedEffect(state.lat, state.lng, sheetReady) {
        val lat = state.lat
        val lng = state.lng
        // A stop picked from a route list zooms to 16, one from search/around/catalog to 17 (never zooms out).
        val minZoom = if (onFollowBus != null) FocusZooms.ROUTE_STOP else FocusZooms.CATALOG_STOP
        if (lat != null && lng != null && sheetReady) scene.focus(lat, lng, minZoom = minZoom)
    }
    DisposableEffect(scene) { onDispose { scene.stop = null } }

    val openOpposite: () -> Unit = {
        state.opposite?.let { opp ->
            if (onOpenStop != null) onOpenStop(opp.bsId) else scene.focus(opp.lat, opp.lng, minZoom = FocusZooms.CATALOG_STOP)
        }
    }
    val listState = rememberLazyListState()

    ScreenFrame(
        snapFractions = listOf(0.30f, 0.50f, 0.72f, 0.88f),
        initialIndex = 2,
        minPeekDp = 180,
        onSettledHeight = { sheetPx = it },
        header = {
            StopHeader(
                title = title,
                crumb = crumbLabel(previousLabel, state.currentBlock),
                numberLine = stopNumberLine(state.wincId, layers.showStopNo),
                opposite = state.opposite,
                favorite = isFavorite,
                refreshing = state.refreshing,
                onBack = onBack,
                onRefresh = store::refresh,
                onToggleFavorite = {
                    if (state.bsId.isNotBlank() && favorites.toggleStop(state.bsId, title, state.lat, state.lng)) {
                        haptics.perform(DgHaptic.FavoriteOn)
                    }
                },
                onOpposite = openOpposite,
            )
        },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = navBottom + 16.dp),
        ) {
            items(items = items, key = { it.key }) { item ->
                when (item) {
                    is StopItem.Note -> StopNote(item.text, item.loading)
                    is StopItem.Block -> CurrentRouteBlock(
                        block = item.block,
                        showVno = layers.showVno,
                        onClick = onBack,
                        onAction = { action ->
                            when (action) {
                                BlockAction.Follow -> item.block.followVehicleId?.let { onFollowBus?.invoke(it) }
                                BlockAction.Reverse -> item.block.reverseDir?.let { onReverseDir?.invoke(it) }
                            }
                        },
                    )
                    is StopItem.ListHead -> StopListHead(item.label, showNext = layers.showNextBus)
                    is StopItem.Group -> {
                        val g = item.group
                        val toggle = item.open != null
                        ArrivalRowView(
                            row = g.head,
                            sign = g,
                            open = item.open,
                            soon = item.soon,
                            child = false,
                            showNext = layers.showNextBus,
                            showVno = layers.showVno,
                            onClick = when {
                                toggle -> { { store.toggleGroup(g.routeNo) } }
                                g.head.routeId != null -> { { onOpenRoute(g.head.routeId!!, g.routeNo, g.head.moveDir) } }
                                else -> null
                            },
                            onSignClick = if (toggle) g.head.routeId?.let { id -> { onOpenRoute(id, g.routeNo, g.head.moveDir) } } else null,
                        )
                    }
                    is StopItem.Child -> ArrivalRowView(
                        row = item.row,
                        sign = null,
                        open = null,
                        soon = false,
                        child = true,
                        showNext = layers.showNextBus,
                        showVno = layers.showVno,
                        onClick = item.row.routeId?.let { id -> { onOpenRoute(id, item.group.routeNo, item.row.moveDir) } },
                        onSignClick = null,
                    )
                    is StopItem.Foot -> StopFoot(item.lines)
                }
            }
        }
    }
}
