package net.hanggok.dgbus.map

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.store.Freshness
import net.hanggok.dgbus.store.MapLayers
import net.hanggok.dgbus.store.RouteUiState
import net.hanggok.dgbus.store.VehicleUi
import net.hanggok.dgbus.store.freshness

data class StopMarkerPlan(
    val bsId: String, val name: String, val lat: Double, val lng: Double, val dir: String,
    val index: Int, val end: Boolean, val visible: Boolean, val dimmed: Boolean, val showName: Boolean,
    val express: Boolean, val selected: Boolean, val rideTarget: Boolean,
)

private fun haversineM(aLat: Double, aLng: Double, bLat: Double, bLng: Double): Double {
    val rad = kotlin.math.PI / 180
    val dLat = (bLat - aLat) * rad
    val dLng = (bLng - aLng) * rad
    val h = sin(dLat / 2).let { it * it } + cos(aLat * rad) * cos(bLat * rad) * sin(dLng / 2).let { it * it }
    return 12742000 * asin(sqrt(h))
}

/** Web `route.js updateStopStyle/applyStopVisibility`: every stop with its thinning, dimming and name flags. */
fun planRouteStops(
    route: RouteUiState, activeDir: String?, zoom: Double, layers: MapLayers,
    selectedBsId: String?, rideTargetBsId: String?,
): List<StopMarkerPlan> {
    val step = MapMath.stopTier(zoom).step
    val labelZoom = if (layers.names) MapDefaults.CAT_MIN_ZOOM else MapDefaults.STOP_LABEL_ZOOM
    val express = expressPlan(route, zoom, layers)
    val out = ArrayList<StopMarkerPlan>()
    for ((dir, stops) in route.stops) {
        val current = route.circular || activeDir == null || dir == activeDir
        stops.forEachIndexed { index, s ->
            val id = s.bsId ?: ""
            val end = index == 0 || index == stops.size - 1
            val selected = s.bsId != null && s.bsId == selectedBsId
            val ride = s.bsId != null && s.bsId == rideTargetBsId
            val served = express.active && id in express.servedBsIds
            val showName = selected || ride ||
                (current && (zoom >= labelZoom || (served && express.showNames)))
            out += StopMarkerPlan(
                bsId = id, name = s.name, lat = s.lat, lng = s.lng, dir = dir, index = index, end = end,
                visible = index % step == 0 || end || selected || ride,
                dimmed = !current && !selected && !ride, showName = showName,
                express = served, selected = selected, rideTarget = ride,
            )
        }
    }
    return out
}

/** Catalog dots inside the viewport (web `catalog.js`), at most [MapDefaults.CAT_MAX_MARKERS]. */
fun planCatalogDots(
    catalog: List<CatalogStopUi>, boundsSw: LatLng, boundsNe: LatLng, zoom: Double, layers: MapLayers,
    excludeBsIds: Set<String>,
): List<CatalogStopUi> {
    if (!layers.stops || zoom < MapDefaults.CAT_MIN_ZOOM) return emptyList()
    val out = ArrayList<CatalogStopUi>()
    for (c in catalog) {
        if (c.bsId in excludeBsIds) continue
        if (c.lat < boundsSw.lat || c.lat > boundsNe.lat || c.lng < boundsSw.lng || c.lng > boundsNe.lng) continue
        out += c
        if (out.size >= MapDefaults.CAT_MAX_MARKERS) break
    }
    return out
}

private const val RAD = kotlin.math.PI / 180
private const val EARTH_R = 6371000.0

private fun mix(a: DoubleArray, b: DoubleArray, t: Double) =
    doubleArrayOf(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)

private fun len(a: DoubleArray, b: DoubleArray) = hypot(b[0] - a[0], b[1] - a[1])

private fun turn(a: DoubleArray, b: DoubleArray, c: DoubleArray): Double {
    val ab = len(a, b)
    val bc = len(b, c)
    if (ab == 0.0 || bc == 0.0) return 0.0
    val dot = ((b[0] - a[0]) * (c[0] - b[0]) + (b[1] - a[1]) * (c[1] - b[1])) / (ab * bc)
    return acos(dot.coerceIn(-1.0, 1.0)) / RAD
}

/** Chaikin smoothing, endpoints preserved (web `smooth.js`). */
fun smoothPath(points: List<LatLng>, iterations: Int = 2, maxPoints: Int = 4000): List<LatLng> {
    if (points.isEmpty()) return emptyList()
    if (points.size < 3) return points.toList()
    val cap = maxOf(2, minOf(4000, points.size * 4, if (maxPoints > 0) maxPoints else 4000))
    val passes = (if (iterations > 0) iterations else 2).coerceIn(2, 3)
    val lat = points[0].lat
    val lng = points[0].lng
    val xScale = EARTH_R * RAD * maxOf(1e-6, cos(lat * RAD))
    val yScale = EARTH_R * RAD
    var path = points.map { doubleArrayOf((it.lng - lng) * xScale, (it.lat - lat) * yScale) }

    val dense = ArrayList<DoubleArray>()
    dense += path[0]
    for (i in 1 until path.size - 1) {
        val a = path[i - 1]; val b = path[i]; val c = path[i + 1]
        if (turn(a, b, c) > 25) {
            if (len(a, b) > 60) dense += mix(b, a, 25 / len(a, b))
            dense += b
            if (len(b, c) > 60) dense += mix(b, c, 25 / len(b, c))
        } else dense += b
    }
    dense += path.last()
    path = dense
    repeat(passes) {
        val next = ArrayList<DoubleArray>()
        next += path[0]
        for (i in 1 until path.size - 1) {
            val a = path[i - 1]; val b = path[i]; val c = path[i + 1]
            if (turn(a, b, c) < 8) next += b
            else {
                next += mix(b, a, min(0.25, 25 / len(a, b)))
                next += mix(b, c, min(0.25, 25 / len(b, c)))
            }
        }
        next += path.last()
        path = next
    }
    if (path.size > cap) {
        val src = path
        path = List(cap) { i -> src[((i.toDouble() * (src.size - 1)) / (cap - 1)).let { kotlin.math.floor(it + 0.5).toInt() }] }
    }
    val result = path.map { LatLng(lat + it[1] / yScale, lng + it[0] / xScale) }.toMutableList()
    result[0] = points.first()
    result[result.size - 1] = points.last()
    return result
}

/** A pill of a multi-bus list on screen (px coordinates). */
data class PillItem(val id: String, val x: Double, val y: Double, val pinned: Boolean = false, val dist: Double = 0.0)

/** A leader pill with the pills it absorbed ("외 N"). */
data class PillGroup(val leader: PillItem, val members: List<PillItem>)

/**
 * Web `cluster.js groupPills`. One group per leader (pinned first, then nearest, then id); [PillGroup.members]
 * excludes the leader, so a pill that absorbed nothing has an empty list. Pinned pills are never absorbed.
 */
fun groupPills(items: List<PillItem>, dx: Double = 34.0, dy: Double = 26.0): List<PillGroup> {
    val ranked = items.filter { it.x.isFinite() && it.y.isFinite() }
        .sortedWith(compareBy<PillItem>({ !it.pinned }, { if (it.dist.isFinite()) it.dist else Double.POSITIVE_INFINITY }, { it.id }))
    val assigned = HashSet<String>()
    val groups = ArrayList<PillGroup>()
    for (leader in ranked) {
        if (!assigned.add(leader.id)) continue
        val members = ArrayList<PillItem>()
        for (item in ranked) {
            if (item.id in assigned || item.pinned) continue
            if (abs(item.x - leader.x) <= dx && abs(item.y - leader.y) <= dy) {
                assigned += item.id
                members += item
            }
        }
        groups += PillGroup(leader, members)
    }
    return groups
}

/** Nearest catalog stop within [maxM] metres (haversine). */
fun nearestStop(lat: Double, lng: Double, stops: List<CatalogStopUi>, maxM: Double = 60.0): CatalogStopUi? {
    if (!lat.isFinite() || !lng.isFinite() || abs(lat) > 90 || abs(lng) > 180 || !maxM.isFinite() || maxM < 0) return null
    var nearest: CatalogStopUi? = null
    var best = maxM
    for (s in stops) {
        if (!s.lat.isFinite() || !s.lng.isFinite() || abs(s.lat) > 90 || abs(s.lng) > 180) continue
        if (abs(s.lat - lat) > maxM / 110000) continue
        val m = haversineM(lat, lng, s.lat, s.lng)
        if (m <= best && (nearest == null || m < best)) { nearest = s; best = m }
    }
    return nearest
}

/** Stops where a live, non-stop-level vehicle with speed <= 1 km/h stands (web `stopped.js`). */
fun stoppedStops(vehicles: List<VehicleUi>, stops: List<CatalogStopUi>, nowMs: Long): List<CatalogStopUi> {
    val found = LinkedHashMap<String, CatalogStopUi>()
    for (v in vehicles) {
        val lat = v.lat ?: continue
        val lng = v.lng ?: continue
        val speed = v.speedKmh ?: continue
        if (!speed.isFinite() || speed < 0 || speed > 1) continue
        if (v.freshness(nowMs) != Freshness.Live) continue
        val stop = nearestStop(lat, lng, stops) ?: continue
        found[stop.bsId] = stop
    }
    return found.values.toList()
}

data class ExpressPlan(val active: Boolean, val servedBsIds: Set<String>, val showNames: Boolean)

private val EXPRESS_NO = Regex("^(급행|급|직행)")

/** Web `express-hi.js`. */
fun expressPlan(route: RouteUiState, zoom: Double, layers: MapLayers): ExpressPlan {
    fun code(c: String?) = c == "1" || c == "7"
    val isExpress = code(route.routeTCd) || route.branches.any { code(it.routeTCd) } ||
        EXPRESS_NO.containsMatchIn(route.routeNo.trim())
    val active = layers.expressHi && isExpress
    val served = HashSet<String>()
    if (active) for (list in route.stops.values) for (s in list) s.bsId?.let { served += it }
    return ExpressPlan(active, served, active && zoom >= 13)
}

/** Ids to cull in around/neighbour mode: keep <= 40 within 1200 m of the centre (web `applyPriority`). */
fun applyPriority(vehicles: List<VehicleUi>, centerLat: Double, centerLng: Double, protectedIds: Set<String>): Set<String> =
    cullByPriority(vehicles, centerLat, centerLng, protectedIds, null)

/** As above, and with [nowMs] a non-protected [Freshness.Lost] vehicle is culled so it takes no slot of the cap. */
fun applyPriority(vehicles: List<VehicleUi>, centerLat: Double, centerLng: Double, protectedIds: Set<String>, nowMs: Long): Set<String> =
    cullByPriority(vehicles, centerLat, centerLng, protectedIds, nowMs)

private fun cullByPriority(
    vehicles: List<VehicleUi>, centerLat: Double, centerLng: Double, protectedIds: Set<String>, nowMs: Long?,
): Set<String> {
    val culled = HashSet<String>()
    val eligible = ArrayList<Pair<VehicleUi, Double>>()
    for (v in vehicles) {
        if (v.id in protectedIds) continue
        val lat = v.lat
        val lng = v.lng
        if (lat == null || lng == null || (nowMs != null && v.freshness(nowMs) == Freshness.Lost)) { culled += v.id; continue }
        eligible += v to haversineM(centerLat, centerLng, lat, lng)
    }
    eligible.sortedBy { it.second }.forEachIndexed { rank, (v, d) ->
        if (d > MapDefaults.PRIORITY_RANGE_M || rank >= MapDefaults.PRIORITY_MAX) culled += v.id
    }
    return culled
}
