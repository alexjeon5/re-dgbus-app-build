package net.hanggok.dgbus.map

import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.MapLayers
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.RouteUiState
import net.hanggok.dgbus.store.TrackChunk
import net.hanggok.dgbus.store.testVehicleUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapFixRoundTest {
    private val lat0 = 35.87
    private val lng0 = 128.60
    private val mLat = 1.0 / 111_320.0

    private fun north(n: Int) = List(n) { LatLng(lat0 + it * mLat, lng0) }
    private fun bus(id: String, plate: String = id) =
        testVehicleUi(id = id, plate = plate, chunks = listOf(TrackChunk(1, 0.0, north(5))))

    // ---- #3 stores are separate

    @Test
    fun neighborFramesDoNotExpireRouteVehicles() {
        val e = MotionEngine()
        e.ingest(listOf(bus("r1")), 0, MotionSource.Route)
        e.ingest(emptyList(), 20_000, MotionSource.Neighbor)
        assertTrue(e.contains("r1", MotionSource.Route))
        assertTrue(e.frame("r1", 20_000) != null)
    }

    @Test
    fun routeFramesDoNotExpireNeighborVehicles() {
        val e = MotionEngine()
        e.ingest(listOf(bus("n1")), 0, MotionSource.Neighbor)
        e.ingest(emptyList(), 20_000, MotionSource.Route)
        assertTrue(e.contains("n1", MotionSource.Neighbor))
        e.ingest(emptyList(), 20_000, MotionSource.Neighbor)
        assertFalse(e.contains("n1"))
    }

    @Test
    fun rekeyStaysInsideItsStore() {
        val e = MotionEngine()
        e.ingest(listOf(bus("old", plate = "7777")), 0, MotionSource.Neighbor)
        e.ingest(listOf(bus("new", plate = "7777")), 1_000, MotionSource.Route)
        assertEquals(emptyList(), e.lastRekeys)
        assertTrue(e.contains("old", MotionSource.Neighbor) && e.contains("new", MotionSource.Route))
        e.ingest(listOf(bus("new2", plate = "7777")), 2_000, MotionSource.Route)
        assertEquals(listOf("new" to "new2"), e.lastRekeys)
        assertTrue(e.contains("old", MotionSource.Neighbor))
    }

    // ---- #29

    @Test
    fun trailWithoutScaleKeepsMoreThanThirtyMeters() {
        val e = MotionEngine()
        e.ingest(listOf(testVehicleUi(chunks = listOf(TrackChunk(1, 3.6, north(150))))), 0, MotionSource.Route)
        var f = e.frame("v1", 0)!!
        var t = 0L
        repeat(60) { t += 250; f = e.frame("v1", t)!! }
        val len = f.trail.zipWithNext().sumOf { (a, b) -> MotionEngine.distM(a, b) }
        assertTrue(len > 31.0, "len $len")
    }

    // ---- #14

    private val now = (20_000L * 86_400 + 23 * 3_600 + 30 * 60 + 16) * 1000

    @Test
    fun priorityCullsLostVehiclesWhenTimeIsGiven() {
        val at = LatLng(lat0, lng0)
        val live = testVehicleUi(id = "live", gpsTm = "083010", stopPos = at)
        val lost = testVehicleUi(id = "lost", gpsTm = "082000", stopPos = at)
        assertEquals(emptySet(), applyPriority(listOf(live, lost), lat0, lng0, emptySet()))
        assertEquals(setOf("lost"), applyPriority(listOf(live, lost), lat0, lng0, emptySet(), now))
        assertEquals(emptySet(), applyPriority(listOf(live, lost), lat0, lng0, setOf("lost"), now))
    }

    // ---- #15

    private fun stops(prefix: String) = List(4) {
        RouteStopUi(bsId = "$prefix$it", name = "정류장$it", seq = it + 1, lat = 35.0 + it * 0.001, lng = 128.0)
    }

    private val twoWay = RouteUiState(routeId = "r", routeNo = "401", stops = mapOf("0" to stops("a"), "1" to stops("b")))

    @Test
    fun selectedAndRideStopsOfOtherDirectionStayVisibleAndUndimmed() {
        val plan = planRouteStops(twoWay, "0", 12.0, MapLayers(), "b1", "b2")
        val sel = plan.single { it.bsId == "b1" }
        val ride = plan.single { it.bsId == "b2" }
        assertTrue(sel.selected && sel.visible && sel.showName && !sel.dimmed)
        assertTrue(ride.rideTarget && ride.visible && ride.showName && !ride.dimmed)
        assertTrue(plan.filter { it.dir == "1" && it.bsId != "b1" && it.bsId != "b2" }.all { it.dimmed })
    }

    @Test
    fun stopWithoutIdNeverMatchesEmptySelection() {
        val r = twoWay.copy(stops = mapOf("0" to listOf(RouteStopUi(bsId = null, name = "x", seq = 1, lat = 35.0, lng = 128.0))))
        val plan = planRouteStops(r, "0", 15.0, MapLayers(), "", "")
        assertTrue(plan.none { it.selected || it.rideTarget })
    }

    // ---- #30

    @Test
    fun groupPillsRanksNonFiniteDistanceLast() {
        val groups = groupPills(listOf(
            PillItem("a", 0.0, 0.0, dist = Double.NEGATIVE_INFINITY),
            PillItem("b", 500.0, 0.0, dist = 10.0),
        ))
        assertEquals(listOf("b", "a"), groups.map { it.leader.id })
    }
}
