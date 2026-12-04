package net.hanggok.dgbus.map

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.BranchUi
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.MapLayers
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.RouteUiState
import net.hanggok.dgbus.store.VehicleUi
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val LAT = 35.87
private const val LNG = 128.60
private const val SCALE = 6371000 * Math.PI / 180

private fun pt(x: Double, y: Double) = LatLng(LAT + y / SCALE, LNG + x / (SCALE * cos(LAT * Math.PI / 180)))
private fun xy(p: LatLng) = (p.lng - LNG) * SCALE * cos(LAT * Math.PI / 180) to (p.lat - LAT) * SCALE

private fun stopsOf(n: Int, prefix: String = "s") =
    List(n) { RouteStopUi(bsId = "$prefix$it", name = "정류장$it", seq = it + 1, lat = 35.0 + it * 0.001, lng = 128.0) }

private fun route(
    n: Int = 10, routeNo: String = "401", tcd: String? = null, branches: List<BranchUi> = emptyList(),
    other: List<RouteStopUi> = emptyList(),
) = RouteUiState(
    routeId = "r", routeTCd = tcd, branches = branches, routeNo = routeNo,
    stops = mapOf("0" to stopsOf(n)) + if (other.isEmpty()) emptyMap() else mapOf("1" to other),
)

private fun vehicle(id: String, lat: Double?, lng: Double?, speed: Double? = 0.0, basis: PositionBasis = PositionBasis.Precise) = VehicleUi(
    id = id, plate = id, routeId = "r", routeNo = "401", routeTCd = null, dirLabel = null, region = Region.Daegu,
    express = false, lowFloor = null, model = null, modelYear = null, lat = lat, lng = lng, heading = null,
    basis = basis, speedKmh = speed, distM = null, approaching = null, inRadius = null,
)

class MapPlansTest {
    private val layers = MapLayers()

    @Test fun tierSteps() {
        fun visible(zoom: Double) = planRouteStops(route(), "0", zoom, layers, null, null).filter { it.visible }.map { it.index }
        assertEquals((0..9).toList(), visible(15.0))
        assertEquals(listOf(0, 2, 4, 6, 8, 9), visible(14.0))
        assertEquals(listOf(0, 4, 8, 9), visible(12.9))
    }

    @Test fun selectedAndRideTargetAlwaysVisible() {
        val plan = planRouteStops(route(), "0", 12.0, layers, "s5", "s7")
        val v = plan.filter { it.visible }.map { it.index }
        assertEquals(listOf(0, 4, 5, 7, 8, 9), v)
        assertTrue(plan[5].selected && plan[7].rideTarget && plan[5].showName && plan[7].showName)
        assertTrue(plan[0].end && plan[9].end && !plan[4].end)
    }

    @Test fun otherDirectionDimmedAndNames() {
        val r = route(5, other = stopsOf(5, "t"))
        val plan = planRouteStops(r, "0", 17.0, layers, null, null)
        assertTrue(plan.filter { it.dir == "0" }.all { !it.dimmed && it.showName })
        assertTrue(plan.filter { it.dir == "1" }.all { it.dimmed && !it.showName })
        assertTrue(planRouteStops(r, "0", 16.0, layers, null, null).none { it.showName })
        assertTrue(planRouteStops(r, "0", 15.0, layers.copy(names = true), null, null).filter { it.dir == "0" }.all { it.showName })
        assertTrue(planRouteStops(r.copy(circular = true), "0", 17.0, layers, null, null).none { it.dimmed })
    }

    @Test fun expressPlanRules() {
        val off = expressPlan(route(), 15.0, layers)
        assertTrue(!off.active && off.servedBsIds.isEmpty() && !off.showNames)
        val byTcd = expressPlan(route(tcd = "7"), 13.0, layers)
        assertTrue(byTcd.active && byTcd.showNames && byTcd.servedBsIds.size == 10)
        assertTrue(!expressPlan(route(tcd = "7"), 12.9, layers).showNames)
        assertTrue(expressPlan(route(routeNo = "급행1"), 15.0, layers).active)
        assertTrue(expressPlan(route(routeNo = " 직행2"), 15.0, layers).active)
        assertTrue(!expressPlan(route(routeNo = "수성 급행"), 15.0, layers).active)
        val branch = BranchUi("b", LiveMode.Starting, "", routeTCd = "1")
        assertTrue(expressPlan(route(branches = listOf(branch)), 15.0, layers).active)
        assertTrue(!expressPlan(route(tcd = "1"), 15.0, layers.copy(expressHi = false)).active)
        val plan = planRouteStops(route(tcd = "1"), "0", 15.0, layers, null, null)
        assertTrue(plan.all { it.express })
    }

    @Test fun catalogDotsFilterAndCap() {
        val cat = List(900) { CatalogStopUi("c$it", "n$it", 35.0 + it * 1e-5, 128.0) }
        val sw = LatLng(34.9, 127.9)
        val ne = LatLng(35.1, 128.1)
        assertEquals(700, planCatalogDots(cat, sw, ne, 15.0, layers, emptySet()).size)
        assertEquals(0, planCatalogDots(cat, sw, ne, 14.9, layers, emptySet()).size)
        assertEquals(0, planCatalogDots(cat, sw, ne, 17.0, layers.copy(stops = false), emptySet()).size)
        val some = planCatalogDots(cat.take(5), sw, ne, 16.0, layers, setOf("c1", "c3"))
        assertEquals(listOf("c0", "c2", "c4"), some.map { it.bsId })
        val inside = planCatalogDots(cat.take(5), LatLng(35.00001, 127.9), ne, 16.0, layers, emptySet())
        assertEquals(listOf("c1", "c2", "c3", "c4"), inside.map { it.bsId })
        assertEquals(0, planCatalogDots(cat.take(5), LatLng(35.5, 128.0), LatLng(35.6, 128.1), 16.0, layers, emptySet()).size)
    }

    // ---- smooth.mjs

    @Test fun smoothTrivialInputs() {
        assertEquals(emptyList(), smoothPath(emptyList()))
        val one = listOf(pt(0.0, 0.0))
        assertEquals(one, smoothPath(one))
        val two = listOf(pt(0.0, 0.0), pt(100.0, 0.0))
        assertEquals(two, smoothPath(two))
    }

    @Test fun smoothCornerKeepsEndpointsAndStaysLocal() {
        val corner = listOf(pt(0.0, 0.0), pt(300.0, 0.0), pt(300.0, 300.0))
        val r = smoothPath(corner)
        assertEquals(corner.first(), r.first())
        assertEquals(corner.last(), r.last())
        assertTrue(r.size > corner.size && r.size <= 4 * corner.size)
        val curve = r.map(::xy).filter { (x, y) -> x < 300 - 0.01 && y > 0.01 }
        assertTrue(curve.size >= 2)
        assertTrue(curve.all { (x, y) -> hypot(x - 300, y) < 30 })
        assertTrue(r.map(::xy).all { (x, y) -> x in -0.01..300.01 && y in -0.01..300.01 })
    }

    @Test fun smoothStraightAndShallowUnchanged() {
        val straight = List(101) { pt(it * 10.0, it * 5.0) }
        assertEquals(straight.size, smoothPath(straight).size)
        val shallow = listOf(pt(0.0, 0.0), pt(100.0, 0.0), pt(200.0, 5.0))
        assertEquals(3, smoothPath(shallow).size)
        val dup = listOf(pt(0.0, 0.0), pt(0.0, 0.0), pt(100.0, 0.0), pt(100.0, 100.0))
        assertTrue(smoothPath(dup).all { it.lat.isFinite() && it.lng.isFinite() })
    }

    @Test fun smoothCaps() {
        for (n in listOf(10, 1000, 5000)) {
            val zig = List(n) { pt(it * 10.0, (it % 2) * 20.0) }
            val r = smoothPath(zig, iterations = 3)
            assertTrue(r.size <= minOf(n * 4, 4000))
            assertEquals(zig.first(), r.first())
            assertEquals(zig.last(), r.last())
        }
        val corner = listOf(pt(0.0, 0.0), pt(300.0, 0.0), pt(300.0, 300.0))
        assertEquals(5, smoothPath(corner, maxPoints = 5).size)
    }

    // ---- cluster.js (map-overlay-regression.mjs fixtures); JS returns only groups with > 1 member

    private fun clusters(items: List<PillItem>) =
        groupPills(items).filter { it.members.isNotEmpty() }.map { it.leader.id to (listOf(it.leader) + it.members).map { m -> m.id } }

    @Test fun groupOverlapDistanceThresholds() {
        val items = listOf(PillItem("b", 10.0, 10.0, dist = 20.0), PillItem("a", 0.0, 0.0, dist = 10.0))
        assertEquals(listOf("a" to listOf("a", "b")), clusters(items))
        assertEquals("b", items[0].id)
        assertEquals(emptyList(), clusters(listOf(PillItem("a", 0.0, 0.0), PillItem("b", 35.0, 0.0))))
        assertEquals(listOf("a" to listOf("a", "b")), clusters(listOf(PillItem("a", 0.0, 0.0), PillItem("b", 34.0, 26.0))))
        assertEquals(emptyList(), clusters(listOf(PillItem("a", 0.0, 0.0), PillItem("b", 0.0, 27.0))))
        assertEquals(listOf("a" to listOf("a", "b")), clusters(listOf(PillItem("bad", Double.NaN, 0.0)) + items))
    }

    @Test fun groupPinnedAndGreedy() {
        assertEquals(
            listOf("followed" to listOf("followed", "near")),
            clusters(listOf(
                PillItem("near", 0.0, 0.0, dist = 0.0),
                PillItem("selected", 0.0, 0.0, pinned = true, dist = 20.0),
                PillItem("followed", 0.0, 0.0, pinned = true, dist = 10.0),
            )),
        )
        assertEquals(
            listOf("a" to listOf("a", "b")),
            clusters(listOf(PillItem("a", 0.0, 0.0, dist = 1.0), PillItem("b", 30.0, 0.0, dist = 2.0), PillItem("c", 60.0, 0.0, dist = 3.0))),
        )
        assertEquals(emptyList(), groupPills(emptyList()))
    }

    // ---- stopped.js

    @Test fun nearestStopMetersAndCap() {
        val close = CatalogStopUi("close", "c", LAT + 0.0001, LNG)
        val farther = CatalogStopUi("farther", "f", LAT + 0.0004, LNG)
        val tooFar = CatalogStopUi("far", "x", LAT + 0.0006, LNG)
        assertEquals(close, nearestStop(LAT, LNG, listOf(farther, close)))
        assertNull(nearestStop(LAT, LNG, listOf(tooFar)))
        assertEquals(tooFar, nearestStop(LAT, LNG, listOf(tooFar), 80.0))
        assertNull(nearestStop(Double.NaN, LNG, listOf(close)))
        assertNull(nearestStop(LAT, LNG, listOf(close), -1.0))
        assertNotNull(nearestStop(LAT, LNG, listOf(CatalogStopUi("z", "z", LAT, LNG)), 0.0))
        assertNull(nearestStop(LAT, LNG, emptyList()))
    }

    @Test fun stoppedStopsFiltersVehicles() {
        val stop = CatalogStopUi("s", "정류장", LAT + 0.0001, LNG)
        val stops = listOf(stop)
        val now = 1_000_000L
        assertEquals(listOf(stop), stoppedStops(listOf(vehicle("a", LAT, LNG, 0.0), vehicle("b", LAT, LNG, 1.0)), stops, now))
        for (v in listOf(
            vehicle("fast", LAT, LNG, 1.5), vehicle("neg", LAT, LNG, -1.0), vehicle("nospeed", LAT, LNG, null),
            vehicle("nopos", null, null, 0.0), vehicle("stoplevel", LAT, LNG, 0.0, PositionBasis.StopLevel),
            vehicle("away", LAT + 0.01, LNG, 0.0),
        )) assertEquals(emptyList(), stoppedStops(listOf(v), stops, now), v.id)
    }

    // ---- tracker.js applyPriority

    @Test fun priorityKeeps40Within1200m() {
        val vs = List(60) { vehicle("v$it", LAT + it * 0.0001, LNG) }
        val culled = applyPriority(vs, LAT, LNG, emptySet())
        assertEquals((40 until 60).map { "v$it" }.toSet(), culled)
        val far = vehicle("far", LAT + 0.02, LNG)
        assertEquals(setOf("far"), applyPriority(listOf(vs[0], far), LAT, LNG, emptySet()))
        assertEquals(emptySet(), applyPriority(listOf(vs[0], far), LAT, LNG, setOf("far")))
        val noPos = vehicle("nopos", null, null)
        assertEquals(setOf("nopos"), applyPriority(listOf(noPos), LAT, LNG, emptySet()))
        assertEquals(emptySet(), applyPriority(listOf(noPos), LAT, LNG, setOf("nopos")))
    }
}
