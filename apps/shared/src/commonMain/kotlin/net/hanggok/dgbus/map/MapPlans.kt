package net.hanggok.dgbus.map

import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.store.MapLayers
import net.hanggok.dgbus.store.RouteUiState
import net.hanggok.dgbus.store.VehicleUi

data class StopMarkerPlan(
    val bsId: String, val name: String, val lat: Double, val lng: Double, val dir: String,
    val index: Int, val end: Boolean, val visible: Boolean, val dimmed: Boolean, val showName: Boolean,
    val express: Boolean, val selected: Boolean, val rideTarget: Boolean,
)

/** Web `route.js updateStopStyle/applyStopVisibility`. STUB: every stop visible. */
fun planRouteStops(
    route: RouteUiState, activeDir: String?, zoom: Double, layers: MapLayers,
    selectedBsId: String?, rideTargetBsId: String?,
): List<StopMarkerPlan> = emptyList()

/** Catalog dots inside the viewport (web `catalog.js`), at most [MapDefaults.CAT_MAX_MARKERS]. STUB. */
fun planCatalogDots(
    catalog: List<CatalogStopUi>, boundsSw: LatLng, boundsNe: LatLng, zoom: Double, layers: MapLayers,
    excludeBsIds: Set<String>,
): List<CatalogStopUi> = emptyList()

/** Chaikin smoothing, endpoints preserved (web `smooth.js`). STUB: returns the input. */
fun smoothPath(points: List<LatLng>, iterations: Int = 2, maxPoints: Int = 4000): List<LatLng> = points

/** A pill of a multi-bus list on screen (px coordinates). */
data class PillItem(val id: String, val x: Double, val y: Double, val pinned: Boolean = false, val dist: Double = 0.0)

/** A leader pill with the pills it absorbed ("외 N"). */
data class PillGroup(val leader: PillItem, val members: List<PillItem>)

/** Web `cluster.js groupPills`. STUB: no grouping. */
fun groupPills(items: List<PillItem>, dx: Double = 34.0, dy: Double = 26.0): List<PillGroup> =
    items.map { PillGroup(it, emptyList()) }

/** Nearest catalog stop within [maxM] metres. STUB. */
fun nearestStop(lat: Double, lng: Double, stops: List<CatalogStopUi>, maxM: Double = 60.0): CatalogStopUi? = null

/** Stops where a live, non-stop-level vehicle with speed <= 1 km/h stands (web `stopped.js`). STUB. */
fun stoppedStops(vehicles: List<VehicleUi>, stops: List<CatalogStopUi>, nowMs: Long): List<CatalogStopUi> = emptyList()

data class ExpressPlan(val active: Boolean, val servedBsIds: Set<String>, val showNames: Boolean)

/** Web `express-hi.js`. STUB: inactive. */
fun expressPlan(route: RouteUiState, zoom: Double, layers: MapLayers): ExpressPlan = ExpressPlan(false, emptySet(), false)

/** Ids to cull in around/neighbour mode: keep <= 40 within 1200 m of the centre (web `applyPriority`). STUB. */
fun applyPriority(vehicles: List<VehicleUi>, centerLat: Double, centerLng: Double, protectedIds: Set<String>): Set<String> = emptySet()
