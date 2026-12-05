package net.hanggok.dgbus.android.screens.route

import net.hanggok.dgbus.android.LatLngD
import net.hanggok.dgbus.android.MapInsetsPx
import net.hanggok.dgbus.android.SceneLayer
import net.hanggok.dgbus.android.location.Fix
import net.hanggok.dgbus.store.BranchUi
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.MapLayers
import net.hanggok.dgbus.store.RouteListRowUi
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.RouteUiState
import net.hanggok.dgbus.store.VehicleUi

/** Web `offerRefollow`: the "다시 따라가기" chip is offered for 30 s after the user dragged the map away. */
internal const val REFOLLOW_MS = 30_000L

/** Sheet snap indices of the route screen: info (map large), half, full. */
internal const val SNAP_INFO = 0
internal const val SNAP_HALF = 1
internal const val SNAP_FULL = 2
internal val ROUTE_SNAP_FRACTIONS = listOf(0.30f, 0.50f, 0.88f)

/** Toggles vehicle follow: tapping the followed vehicle clears follow. */
internal fun toggleFollowId(currentFollowedId: String?, tappedId: String): String? =
    if (currentFollowedId == tappedId) null else tappedId

/** The direction the screen shows: the store's, else the first one that has stops. */
internal fun activeDir(state: RouteUiState): String? =
    state.dir ?: state.stops.filterValues { it.isNotEmpty() }.keys.minOrNull()

/** Stops of the active direction in route order (what the map draws as the route). */
internal fun activeStops(state: RouteUiState): List<RouteStopUi> =
    state.stops[activeDir(state)].orEmpty().sortedBy { it.seq }

/** The map layer of an open route (CONTRACT: raw shared types, the map does the rest). */
internal fun buildRouteScene(
    state: RouteUiState,
    layers: MapLayers,
    me: Fix?,
    rideTargetBsId: String?,
    fitRequest: Int,
    followCamera: Boolean,
    insets: MapInsetsPx,
    onVehicleTap: (VehicleUi) -> Unit,
    onStopTap: (String) -> Unit,
    onUserMove: () -> Unit,
    followKeepZoom: Boolean = false,
): SceneLayer = SceneLayer(
    vehicles = state.vehicles,
    routeStops = activeStops(state),
    lines = state.lines,
    activeDir = activeDir(state),
    routeNo = state.routeNo,
    region = state.region,
    express = state.express,
    followedId = state.followedId,
    rideTargetBsId = rideTargetBsId,
    me = me?.let { LatLngD(it.lat, it.lng) },
    meAccM = me?.accM,
    routeOpen = true,
    layers = layers,
    insets = insets,
    fitRouteRequest = fitRequest,
    followCamera = followCamera && state.followedId != null,
    followKeepZoom = followKeepZoom,
    onVehicleTap = onVehicleTap,
    onStopTap = onStopTap,
    onUserMove = onUserMove,
)

/** Whether the "다시 따라가기" chip is offered: still following, camera released by a drag, within [REFOLLOW_MS]. */
internal fun refollowOffered(followedId: String?, cameraFollowing: Boolean, releasedAtMs: Long?, nowMs: Long): Boolean =
    followedId != null && !cameraFollowing && releasedAtMs != null && nowMs - releasedAtMs <= REFOLLOW_MS

/**
 * Unique, stable LazyColumn keys of [rows]: a stop keeps its key while buses come and go around it;
 * repeated stops (the same stop on two forks) get a suffix.
 */
internal fun routeRowKeys(rows: List<RouteListRowUi>): List<String> {
    val seen = HashMap<String, Int>()
    return rows.mapIndexed { i, row ->
        val base = when (row) {
            is RouteListRowUi.Stop -> "s:${row.stop.bsId ?: "-"}:${row.stop.seq}"
            is RouteListRowUi.Bus -> "b:${row.vehicle.id}"
            is RouteListRowUi.ForkHead -> "f:${row.key}"
            is RouteListRowUi.ForkBranch -> "fb:${row.label}"
        }
        val n = seen.merge(base, 1, Int::plus) ?: 1
        if (n == 1) base else "$base#$i"
    }
}

/**
 * List row to scroll to on open (web RT17): the followed bus, else the stop nearest to me, else the first bus,
 * else the top. One row above is kept visible.
 */
internal fun autoScrollIndex(rows: List<RouteListRowUi>): Int {
    val target = rows.indexOfFirst { it is RouteListRowUi.Bus && it.followed }.takeIf { it >= 0 }
        ?: rows.indexOfFirst { it is RouteListRowUi.Stop && it.nearMe }.takeIf { it >= 0 }
        ?: rows.indexOfFirst { it is RouteListRowUi.Bus }.takeIf { it >= 0 }
        ?: 0
    return (target - 1).coerceAtLeast(0)
}

/** A branch chip of the picker: [routeId] null = "전체 노선". */
internal data class BranchChip(val key: String, val routeId: String?, val label: String, val selected: Boolean)

/** "전체 노선" plus one chip per branch; hidden (empty) with fewer than 2 branches. */
internal fun branchChips(state: RouteUiState): List<BranchChip> {
    if (state.branches.size < 2) return emptyList()
    val fallback = state.routeNo.takeIf { it.isNotBlank() }
    val all = BranchChip("all", null, "전체 노선", state.branchAll)
    return listOf(all) + state.branches.map { b -> b.toChip(fallback, !state.branchAll && b.routeId == state.listBranchId) }
}

private fun BranchUi.toChip(fallback: String?, selected: Boolean) =
    BranchChip("b:$routeId", routeId, label.ifBlank { fallback ?: routeId }, selected)

/** Banner text for a degraded live state; null when the list is fine. */
internal fun routeBanner(mode: LiveMode, message: String): String? =
    if ((mode == LiveMode.Error || mode == LiveMode.Partial || mode == LiveMode.Starting) && message.isNotBlank()) message else null

/** Where the sheet should jump to when the screen mode changes (null = leave it where the user put it). */
internal fun desiredSnap(riding: RideMode, following: Boolean): Int? = when (riding) {
    RideMode.Pick -> SNAP_HALF
    RideMode.Riding -> SNAP_INFO
    RideMode.Prompt, RideMode.None -> if (following) SNAP_INFO else null
}

/** The ride phases the layout cares about. */
internal enum class RideMode { None, Prompt, Pick, Riding }

/** Favourite key: the first branch type the route reports, "" when unknown. */
internal fun favoriteRouteTCd(state: RouteUiState): String =
    state.routeTCd ?: state.branches.firstNotNullOfOrNull { it.routeTCd }.orEmpty()

/** The route id to store with a favourite: all branch ids as opened, so the favourite reopens the whole route. */
internal fun favoriteRouteId(state: RouteUiState): String = state.routeId
