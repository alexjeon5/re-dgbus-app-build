package net.hanggok.dgbus.android

import net.hanggok.dgbus.map.MapDefaults
import net.hanggok.dgbus.map.MapInsets
import net.hanggok.dgbus.map.MapMath
import net.hanggok.dgbus.map.MotionEngine
import net.hanggok.dgbus.map.MotionSource
import net.hanggok.dgbus.map.PillGroup
import net.hanggok.dgbus.map.PillItem
import net.hanggok.dgbus.map.VisibleArea
import net.hanggok.dgbus.map.groupPills
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.store.Freshness
import net.hanggok.dgbus.store.MapLayers
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.RouteUiState
import net.hanggok.dgbus.store.VehicleUi
import net.hanggok.dgbus.store.freshness

/*
 * Pure map logic (no SDK types): layer flags, vehicle look, retention roster, camera maths, cluster plan.
 * Everything here is unit-tested on the JVM; the renderer (MapOverlays) only applies the results.
 */

/** The parts of the web `layers` that concern the map. */
data class MapFlags(
    /** Catalog dots (layer `stops`, plus the screen's own [SceneLayer.showCatalog]). */
    val catalog: Boolean,
    /** Stop names from zoom 15 instead of 17 (layer `names`). */
    val names: Boolean,
    /** Tails behind buses (layer `tail`). */
    val tails: Boolean,
    /** Cluster badges in pill mode (layer `cluster`). */
    val clusters: Boolean,
    /** Ring around stops where a bus stands (layer `stopHi`). */
    val stoppedRings: Boolean,
    /** Express highlight (layer `expressHi`). */
    val expressHi: Boolean,
)

fun mapFlags(layers: MapLayers, showCatalog: Boolean = true) = MapFlags(
    catalog = layers.stops && showCatalog,
    names = layers.names,
    tails = layers.tail,
    clusters = layers.cluster,
    stoppedRings = layers.stopHi,
    expressHi = layers.expressHi,
)

/** Zoom from which stop names are drawn (web `STOP_LABEL_ZOOM`, or `CAT_MIN_ZOOM` with the names layer). */
fun labelZoomOf(names: Boolean): Int = if (names) MapDefaults.CAT_MIN_ZOOM else MapDefaults.STOP_LABEL_ZOOM

/** Tails need the layer, an open route and zoom >= [MapDefaults.TAIL_ZOOM]. */
fun tailsActive(flags: MapFlags, routeOpen: Boolean, zoom: Int): Boolean =
    flags.tails && routeOpen && zoom >= MapDefaults.TAIL_ZOOM

/** Catalog dots need the flag and zoom >= [MapDefaults.CAT_MIN_ZOOM]. */
fun catalogActive(flags: MapFlags, zoom: Int): Boolean = flags.catalog && zoom >= MapDefaults.CAT_MIN_ZOOM

/** How one vehicle is drawn right now. */
data class VehicleLook(
    val visible: Boolean,
    val alpha: Float,
    val stopLevel: Boolean,
    val highlighted: Boolean,
    val otherDir: Boolean,
    val live: Boolean,
)

/**
 * Web `updateVehicleStyle`: lost fixes hide (a followed bus stays, dimmed), delayed fixes are .45,
 * the other direction of an open route .35, the followed bus is always opaque.
 */
fun vehicleLook(v: VehicleUi, nowMs: Long, followedId: String?, routeOpen: Boolean, activeDir: String?): VehicleLook {
    val fr = v.freshness(nowMs)
    val highlighted = followedId != null && v.id == followedId
    val otherDir = routeOpen && activeDir != null && v.moveDir != null && v.moveDir != activeDir
    val lost = fr == Freshness.Lost
    val alpha = when {
        lost && highlighted -> 0.45f
        else -> busAlpha(stale = fr == Freshness.Delayed, otherDir = otherDir, ambient = false, highlighted = highlighted)
    }
    return VehicleLook(
        visible = !lost || highlighted,
        alpha = alpha,
        stopLevel = fr == Freshness.StopLevel,
        highlighted = highlighted,
        otherDir = otherDir,
        live = fr == Freshness.Live,
    )
}

/**
 * Vehicles the map currently owns. Retention (web `GRACE_MS`, `FOLLOW_LOST_MS`) is the motion engine's:
 * a vehicle the server stops listing stays until the engine drops it, and so does its last [VehicleUi].
 */
class VehicleRoster(val engine: MotionEngine = MotionEngine()) {
    private val byId = LinkedHashMap<String, VehicleUi>()

    /** Feeds a snapshot; returns the ids that left the roster (markers to remove). */
    fun ingest(vehicles: List<VehicleUi>, nowMs: Long, routeOpen: Boolean, followedId: String?): List<String> {
        engine.protectedIds = setOfNotNull(followedId)
        engine.ingest(vehicles, nowMs, if (routeOpen) MotionSource.Route else MotionSource.Around, informative = true)
        val removed = ArrayList<String>()
        for ((old, _) in engine.lastRekeys) {
            if (byId.remove(old) != null) removed += old
        }
        for (v in vehicles) {
            if (v.id.isNotEmpty() && engine.contains(v.id)) byId[v.id] = v
        }
        val it = byId.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (!engine.contains(e.key)) {
                removed += e.key
                it.remove()
            }
        }
        return removed
    }

    fun vehicles(): Collection<VehicleUi> = byId.values

    operator fun get(id: String): VehicleUi? = byId[id]

    fun contains(id: String): Boolean = id in byId

    fun clear(): List<String> {
        val ids = byId.keys.toList()
        byId.clear()
        engine.clear()
        return ids
    }
}

/** Roster key: when it changes the vehicles of the old scene must not linger on the new one. */
data class RosterKey(val routeOpen: Boolean, val routeNo: String, val pill: Boolean)

// --- camera / insets ---

fun MapInsetsPx.toMapInsets() = MapInsets(
    top = top.toDouble(), right = right.toDouble(), bottom = bottom.toDouble(), left = left.toDouble(),
)

/** Px offset between the view centre and the visible-area centre (web `shifted`): (right-left)/2, (bottom-top)/2. */
fun cameraShiftPx(raw: MapInsetsPx, viewW: Int, viewH: Int): Pair<Double, Double> =
    MapMath.shiftOffsetPx(MapMath.effectiveInsets(raw.toMapInsets(), viewW.toDouble(), viewH.toDouble()))

/** Web `visibleArea()` for the padded view; the centre is that of the whole view. */
fun visibleAreaOf(
    viewCenterLat: Double,
    viewCenterLng: Double,
    viewW: Int,
    viewH: Int,
    raw: MapInsetsPx,
    metersPerPx: Double,
): VisibleArea = MapMath.visibleArea(
    viewCenterLat, viewCenterLng, viewW.toDouble(), viewH.toDouble(), raw.toMapInsets(), metersPerPx,
)

/** Insets the screen asks for, with the left side widened by the side panels covering the map. */
fun sceneInsets(layerInsets: MapInsetsPx, panelLeftPx: Int) = MapInsetsPx(
    left = maxOf(layerInsets.left, panelLeftPx),
    top = layerInsets.top,
    right = layerInsets.right,
    bottom = layerInsets.bottom,
)

/** Points the route fit covers: the stops of the active direction and its official line. */
fun fitPointsOf(layer: SceneLayer): List<LatLng> {
    val out = ArrayList<LatLng>(layer.routeStops.size)
    for (s in layer.routeStops) out += LatLng(s.lat, s.lng)
    val dir = layer.activeDir
    for ((key, parts) in layer.lines) {
        if (dir != null && key != dir) continue
        for (part in parts) out += part
    }
    return out.filter { it.lat.isFinite() && it.lng.isFinite() }
}

/** After the fit the route may still use less than half of the padded rect: one more zoom step (web `fitArea`). */
fun needsExtraFitStep(boundsWpx: Double, boundsHpx: Double, rectWpx: Double, rectHpx: Double): Boolean =
    rectWpx > 0 && rectHpx > 0 && boundsWpx * 2 <= rectWpx && boundsHpx * 2 <= rectHpx

/** How long after a route fit (and after each refit) a viewport change refits the route again (web `S.refit`, 1.5 s). */
const val REFIT_WINDOW_MS = 1500L

/** Wait after a viewport change before refitting, so the map has taken the new size (web `onViewportResize`, 150 ms). */
const val REFIT_DELAY_MS = 150L

/** What sizes the visible rectangle of the map: the view and the content padding after the 120 px guard. */
data class ViewportKey(val viewW: Int, val viewH: Int, val left: Int, val top: Int, val right: Int, val bottom: Int)

/** A real change of the viewport (rotation, keyboard, sheet height); the first measurement (view not laid out yet) is none. */
fun viewportChanged(prev: ViewportKey?, now: ViewportKey): Boolean =
    prev != null && prev.viewW > 0 && prev.viewH > 0 && now.viewW > 0 && now.viewH > 0 && prev != now

/**
 * Whether a viewport change refits the route (web `S.refit`): inside the one window opened by the route fit (a refit
 * does not extend it), the route is still displayed, no bus is followed (the follow owns the camera) and the user
 * has not dragged ([untilMs] 0 = cleared).
 */
fun refitWanted(untilMs: Long, nowMs: Long, routeOpen: Boolean, followedId: String?): Boolean =
    routeOpen && followedId == null && untilMs > 0L && nowMs <= untilMs

/** End of the refit window started at [nowMs]. */
fun refitUntil(nowMs: Long): Long = nowMs + REFIT_WINDOW_MS

/** The follow pan runs every [MapDefaults.FOLLOW_MS], never while a finger is on the map. */
fun followDue(nowMs: Long, lastMs: Long, touching: Boolean): Boolean =
    !touching && nowMs - lastMs >= MapDefaults.FOLLOW_MS

/** Duration of one follow pan (web: duration 650 of the 700 ms tick). */
const val FOLLOW_PAN_MS = 650L

/** Duration of the pan that follows my own position on home (web `panTo(me, 500, easeOutCubic)`). */
const val ME_PAN_MS = 500L

// --- focus zoom / follow start / drag-vs-pinch (web follow.js `setFollow`, map.js dragstart) ---

/** Zoom levels of a camera focus (plan: zoom IN only, never out unless the caller keeps the current zoom). */
object FocusZooms {
    const val BUS = 16.0
    const val ME = 16.0
    const val ROUTE_STOP = 16.0
    const val CATALOG_STOP = 17.0
    const val START_GPS = 15.0
    const val START_IP = 13.0
}

/** Start zoom by where the start position came from ("gps" = a device fix, anything else = IP lookup). */
fun startZoomOf(source: String?): Double = if (source == "gps") FocusZooms.START_GPS else FocusZooms.START_IP

/** Zoom after a focus: [current] when [keepZoom], else at least [minZoom] (never zooms out). */
fun focusZoom(current: Double, minZoom: Double, keepZoom: Boolean): Double =
    if (keepZoom) current else maxOf(current, minZoom)

/** What the follow camera is doing: which bus, and whether the camera (not only the highlight) follows it. */
data class FollowKey(val id: String?, val camera: Boolean)

/** The followed bus changed (none/other -> bus) or the released camera resumed: jump to the bus once. */
fun followKickWanted(prev: FollowKey?, now: FollowKey): Boolean = now.id != null && now.camera && prev != now

/** A pending jump to a followed bus; dropped after [FOLLOW_KICK_WAIT_MS] when the bus never shows up. */
data class FollowKick(val id: String, val keepZoom: Boolean, val createdMs: Long)

/** How long a jump waits for the bus position to become available (web: the route data, 10 s). */
const val FOLLOW_KICK_WAIT_MS = 10_000L

enum class KickStep { None, Wait, Run }

/** Next step of the pending jump: run when the bus position is known, wait until then, drop (None) when stale. */
fun followKickStep(kick: FollowKick?, followedId: String?, posKnown: Boolean, nowMs: Long): KickStep = when {
    kick == null -> KickStep.None
    kick.id != followedId -> KickStep.None
    nowMs - kick.createdMs > FOLLOW_KICK_WAIT_MS -> KickStep.None
    posKnown -> KickStep.Run
    else -> KickStep.Wait
}

/** A map drag below this many dp is a touch jitter, not a release of the follow. */
const val DRAG_RELEASE_DP = 8.0

/** A zoom change above this (levels) during a gesture marks it as a pinch. */
const val PINCH_ZOOM_EPS = 0.02

/** A gesture releases the follow only when it is a pan: never a pinch (two fingers or the zoom changed). */
fun shouldReleaseFollow(multiTouch: Boolean, zoomDelta: Double, movedDp: Double): Boolean =
    !multiTouch && kotlin.math.abs(zoomDelta) < PINCH_ZOOM_EPS && movedDp >= DRAG_RELEASE_DP

/** Web mercator metres per dp from the SDK's metres per physical pixel. */
fun metersPerDp(metersPerPx: Double, density: Float): Double = metersPerPx * density

// --- plans ---

/** [RouteUiState] shell that the shared plans (`planRouteStops`, `expressPlan`) read from a scene layer. */
fun planRouteOf(layer: SceneLayer): RouteUiState {
    val dir = layer.activeDir ?: "0"
    return RouteUiState(
        routeId = "",
        routeTCd = if (layer.express) "1" else null,
        routeNo = layer.routeNo,
        express = layer.express,
        region = layer.region,
        stops = if (layer.routeStops.isEmpty()) emptyMap() else mapOf(dir to layer.routeStops),
        dir = dir,
    )
}

/** Ids of the stops the catalog must not draw again: the route's stops, the selected one, the stars. */
fun catalogExclusions(layer: SceneLayer): Set<String> {
    val out = HashSet<String>()
    for (s in layer.routeStops) s.bsId?.let { out += it }
    layer.selectedBsId?.let { out += it }
    layer.rideTargetBsId?.let { out += it }
    return out
}

/** Stops a standing bus can be matched to: the catalog, route coordinates win for the same stop. */
fun stoppedCandidates(catalog: List<CatalogStopUi>, routeStops: List<RouteStopUi>): List<CatalogStopUi> {
    if (routeStops.isEmpty()) return catalog
    val route = routeStops.mapNotNull { s -> s.bsId?.let { CatalogStopUi(it, s.name, s.lat, s.lng) } }
    if (route.isEmpty()) return catalog
    val ids = route.mapTo(HashSet()) { it.bsId }
    return catalog.filter { it.bsId !in ids } + route
}

// --- clusters ---

/** One pill in screen dp. */
data class PillPoint(val id: String, val xDp: Double, val yDp: Double, val distM: Double?, val pinned: Boolean)

/** Web `cluster.js`: pills within 34 x 26 dp of a leader fold into it; pinned ones are never absorbed. */
fun clusterPlan(points: List<PillPoint>, enabled: Boolean): List<PillGroup> {
    val items = points.map { PillItem(it.id, it.xDp, it.yDp, it.pinned, it.distM ?: Double.NaN) }
    if (!enabled) return items.map { PillGroup(it, emptyList()) }
    return groupPills(items)
}

/** The badge sits right of the pill and flips to the left when it would leave the map. */
fun badgeOnLeft(leaderXPx: Float, pillHalfPx: Float, badgeWidthPx: Float, gapPx: Float, viewWidthPx: Int): Boolean =
    leaderXPx + pillHalfPx + gapPx + badgeWidthPx > viewWidthPx

/** Popover order: nearest first, unknown distance last, then plate. */
fun popoverOrder(vehicles: List<VehicleUi>): List<VehicleUi> =
    vehicles.sortedWith(compareBy<VehicleUi>({ it.distM ?: Int.MAX_VALUE }, { it.routeNo }, { it.plate }))

/** `lat`/`lng` inside the box (margin included by the caller). */
class GeoBox(val south: Double, val west: Double, val north: Double, val east: Double) {
    fun contains(lat: Double, lng: Double) = lat in south..north && lng in west..east

    companion object {
        /** Box grown by [fraction] of its span on every side, so markers just off screen keep moving. */
        fun grown(south: Double, west: Double, north: Double, east: Double, fraction: Double): GeoBox {
            val dLat = (north - south) * fraction
            val dLng = (east - west) * fraction
            return GeoBox(south - dLat, west - dLng, north + dLat, east + dLng)
        }
    }
}

/** Idle detection of the frame loop: stop animating after [IDLE_FRAMES] frames without a change. */
const val IDLE_FRAMES = 45

/** Frame cap of the loop (~30 fps). */
const val FRAME_MS = 33L

/** The loop wakes at least this often to refresh freshness / cluster / ring styles. */
const val STYLE_TICK_MS = 1000L

/** Cluster recompute interval (web: at most every 400 ms). */
const val CLUSTER_MS = 400L

/** Stopped-ring re-evaluation interval (web: every 2 s). */
const val STOPPED_MS = 2000L
