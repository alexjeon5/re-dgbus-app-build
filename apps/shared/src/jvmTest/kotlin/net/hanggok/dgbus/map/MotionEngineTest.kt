package net.hanggok.dgbus.map

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.hanggok.dgbus.live.ContractFiles
import net.hanggok.dgbus.model.DgbusJson
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.model.Vehicle
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.TrackChunk
import net.hanggok.dgbus.store.VehicleUi
import net.hanggok.dgbus.store.testVehicleUi
import net.hanggok.dgbus.store.toUi
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MotionEngineTest {
    private val lat0 = 35.87
    private val lng0 = 128.60
    private val mLat = 1.0 / 111_320.0
    private val mLng = 1.0 / (111_320.0 * cos(lat0 * PI / 180))

    private fun north(n: Int, from: Int = 0) = (from until from + n).map { LatLng(lat0 + it * mLat, lng0) }
    private fun east(n: Int) = (0 until n).map { LatLng(lat0, lng0 + it * mLng) }
    private fun chunk(posNo: Int, points: List<LatLng>, speed: Double? = 0.0) = TrackChunk(posNo, speed, points)
    private fun bus(id: String = "v1", vararg chunks: TrackChunk, plate: String = "1234", routeId: String? = "r1", heading: Double? = null) =
        testVehicleUi(id = id, plate = plate, routeId = routeId, chunks = chunks.toList(), heading = heading)

    private fun dist(a: LatLng, b: LatLng) = MotionEngine.distM(a, b)

    private fun expectedRate(speedKmh: Double, buffer: Double): Double {
        val base = max(0.0, speedKmh) / 3.6
        return if (base < 0.3) buffer / 2.0 else base * min(2.5, max(0.5, buffer / max(base * 2, 2.0)))
    }

    @Test
    fun consumptionRateFollowsSpeed() {
        for (speed in listOf(0.0, 20.0, 60.0)) {
            val e = MotionEngine()
            val pts = north(41)
            e.ingest(listOf(bus(chunks = arrayOf(chunk(1, pts, speed)))), 0, MotionSource.Route)
            val f0 = e.frame("v1", 0)!!
            assertEquals(pts[0].lat, f0.lat, 1e-12)
            val f1 = e.frame("v1", 250)!!
            val moved = dist(pts[0], LatLng(f1.lat, f1.lng))
            assertEquals(expectedRate(speed, 40.0) * 0.25, moved, 0.02, "speed $speed")
        }
    }

    @Test
    fun rateIsClampedBetweenHalfAndTwoAndAHalf() {
        // 60 km/h with a 4 m buffer: ratio 4/33.3 -> clamp 0.5 -> 8.33 vertices/s
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(5), 60.0)))), 0, MotionSource.Route)
        e.frame("v1", 0)
        val f = e.frame("v1", 250)!!
        assertEquals(60 / 3.6 * 0.5 * 0.25, dist(north(1)[0], LatLng(f.lat, f.lng)), 0.02)
    }

    @Test
    fun frameDtIsCappedAndIdempotent() {
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(100), 0.0)))), 0, MotionSource.Route)
        e.frame("v1", 0)
        val a = e.frame("v1", 10_000)!!
        val b = e.frame("v1", 10_000)!!
        assertEquals(a.lat, b.lat)
        // dt capped at 0.25 s: rate 99/2 = 49.5 v/s -> about 12.4 m
        assertEquals(12.4, dist(north(1)[0], LatLng(a.lat, a.lng)), 0.1)
    }

    @Test
    fun headingIsBearingToEighthVertex() {
        val pts = east(5) + (1..8).map { LatLng(lat0 + it * mLat, lng0 + 4 * mLng) }
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, pts, 20.0)))), 0, MotionSource.Route)
        val f = e.frame("v1", 0)!!
        val a = pts[0]
        val b = pts[8]
        val want = (atan2((b.lng - a.lng) * cos(a.lat * PI / 180), b.lat - a.lat) * 180 / PI + 360) % 360
        assertEquals(want, f.headingDeg, 1e-9)
        assertEquals(MotionEngine.bearing(pts[0], pts[8])!!, f.headingDeg, 1e-9)
    }

    @Test
    fun serverHeadingOnlyBeforeFirstReplay() {
        val e = MotionEngine()
        e.ingest(listOf(bus(heading = 123.0, chunks = arrayOf(chunk(1, listOf(LatLng(lat0, lng0))))), ), 0, MotionSource.Route)
        assertEquals(123.0, e.frame("v1", 0)!!.headingDeg, 1e-9)
        // replay starts: heading comes from the coordinates (due north), not the server's 123
        e.ingest(listOf(bus(heading = 123.0, chunks = arrayOf(chunk(1, listOf(LatLng(lat0, lng0))), chunk(2, north(10), 10.0)))), 1000, MotionSource.Route)
        e.frame("v1", 1000)
        assertEquals(0.0, e.frame("v1", 1100)!!.headingDeg, 1e-6)
    }

    @Test
    fun headingStaysWhenBearingIsNull() {
        val e = MotionEngine()
        val same = List(5) { LatLng(lat0, lng0) }
        e.ingest(listOf(bus(heading = 77.0, chunks = arrayOf(chunk(1, same, 10.0)))), 0, MotionSource.Route)
        assertEquals(77.0, e.frame("v1", 0)!!.headingDeg, 1e-9)
        assertEquals(77.0, e.frame("v1", 250)!!.headingDeg, 1e-9)
    }

    @Test
    fun firstSightReplaysOnlyNewestChunk() {
        val c1 = chunk(1, north(10))
        val c2 = chunk(2, north(10, 10))
        val c3 = chunk(3, north(10, 20))
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(c1, c2, c3))), 0, MotionSource.Route)
        assertEquals(c3.points[0].lat, e.frame("v1", 0)!!.lat, 1e-12)
        // old chunks are ignored; a newer one is appended behind the queue
        val c4 = chunk(4, north(10, 30))
        e.ingest(listOf(bus(chunks = arrayOf(c2, c3, c4))), 1000, MotionSource.Route)
        assertEquals(c3.points[0].lat, e.frame("v1", 0)!!.lat, 1e-9)
    }

    @Test
    fun queuedChunksAppendInOrder() {
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(2), 10.0)))), 0, MotionSource.Route)
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(2), 10.0), chunk(2, north(2, 2), 10.0)))), 500, MotionSource.Route)
        e.frame("v1", 500)
        // walk the whole queue: ends at the last vertex of chunk 2 after enough time
        var f = e.frame("v1", 500)!!
        var t = 500L
        repeat(40) { t += 250; f = e.frame("v1", t)!! }
        assertEquals(north(4)[3].lat, f.lat, 1e-9)
    }

    @Test
    fun overflowOver400KeepsLast60() {
        val pts = north(450)
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, pts)))), 0, MotionSource.Route)
        assertEquals(pts[390].lat, e.frame("v1", 0)!!.lat, 1e-12)
        // exactly 400 stays
        val e2 = MotionEngine()
        e2.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(400))))), 0, MotionSource.Route)
        assertEquals(north(1)[0].lat, e2.frame("v1", 0)!!.lat, 1e-12)
        // overflow through a later append
        e2.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(400)), chunk(2, north(100, 400))))), 100, MotionSource.Route)
        assertEquals(north(500)[440].lat, e2.frame("v1", 0)!!.lat, 1e-12) // same frame time: no walking yet
    }

    @Test
    fun lowerPosNoResetsReplay() {
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(9, north(10))))), 0, MotionSource.Route)
        val other = chunk(2, north(10, 100))
        e.ingest(listOf(bus(chunks = arrayOf(other))), 1000, MotionSource.Route)
        e.frame("v1", 1000)
        val f = e.frame("v1", 1000)!!
        assertTrue(f.lat >= other.points[0].lat - 1e-12)
    }

    @Test
    fun stopLevelTweensOneSecond() {
        val p1 = LatLng(35.80, 128.50)
        val p2 = LatLng(35.82, 128.52)
        val e = MotionEngine()
        val a = testVehicleUi(basis = PositionBasis.StopLevel, stopPos = p1, heading = 10.0)
        e.ingest(listOf(a), 0, MotionSource.Route)
        val f0 = e.frame("v1", 0)!!
        assertEquals(p1.lat, f0.lat, 1e-12)
        assertTrue(f0.stopLevel)
        e.ingest(listOf(a.copy(stopPos = p2, lat = p2.lat, lng = p2.lng)), 5000, MotionSource.Route)
        val mid = e.frame("v1", 5500)!!
        assertEquals((p1.lat + p2.lat) / 2, mid.lat, 1e-9)
        assertEquals((p1.lng + p2.lng) / 2, mid.lng, 1e-9)
        val end = e.frame("v1", 6500)!!
        assertEquals(p2.lat, end.lat, 1e-12)
        assertEquals(emptyList(), end.trail)
    }

    @Test
    fun rekeySamePlateAndRoute() {
        val e = MotionEngine()
        e.ingest(listOf(bus("old", chunk(5, north(10)), plate = "1234", routeId = "r1")), 0, MotionSource.Route)
        e.frame("old", 0)
        e.ingest(listOf(bus("new", chunk(1, north(10, 20)), plate = "1234", routeId = "r1")), 1000, MotionSource.Route)
        assertEquals(listOf("old" to "new"), e.lastRekeys)
        assertNull(e.frame("old", 1000))
        assertNotNull(e.frame("new", 1000))
        assertEquals(1, e.size)
        // the new id replays from its first chunk (posNo restarted)
        val f = e.frame("new", 1000)!!
        assertTrue(f.lat >= north(1)[0].lat)
    }

    @Test
    fun noRekeyWhenBothIdsArePresentOrAmbiguous() {
        val e = MotionEngine()
        e.ingest(listOf(bus("old", chunk(1, north(5)), plate = "1234")), 0, MotionSource.Route)
        e.ingest(listOf(bus("old", chunk(1, north(5)), plate = "1234"), bus("new", chunk(1, north(5)), plate = "1234")), 100, MotionSource.Route)
        assertEquals(2, e.size)
        assertEquals(emptyList(), e.lastRekeys)
        val e2 = MotionEngine()
        e2.ingest(listOf(bus("a", chunk(1, north(5)), plate = "1234"), bus("b", chunk(1, north(5)), plate = "1234")), 0, MotionSource.Route)
        e2.ingest(listOf(bus("c", chunk(1, north(5)), plate = "1234")), 100, MotionSource.Route)
        assertEquals(emptyList(), e2.lastRekeys)
        assertEquals(3, e2.size)
    }

    @Test
    fun graceRetention() {
        assertEquals(8_000L, MotionEngine.GRACE_ROUTE_MS)
        assertEquals(6_000L, MotionEngine.GRACE_AROUND_MS)
        assertEquals(6_000L, MotionEngine.GRACE_NEIGHBOR_MS)
        assertEquals(45_000L, MotionEngine.FOLLOW_LOST_MS)
        for ((source, grace) in listOf(
            MotionSource.Route to 8_000L, MotionSource.Around to 6_000L, MotionSource.Neighbor to 6_000L,
        )) {
            val e = MotionEngine()
            e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(5))))), 0, source)
            e.ingest(emptyList(), grace, source)
            assertNotNull(e.frame("v1", grace), "$source kept at grace")
            e.ingest(emptyList(), grace + 1, source)
            assertNull(e.frame("v1", grace + 1), "$source dropped after grace")
        }
    }

    @Test
    fun uninformativeResponseNeverDropsButExpiresAt90s() {
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(5))))), 0, MotionSource.Around)
        e.ingest(emptyList(), 80_000, MotionSource.Around, informative = false)
        assertNotNull(e.frame("v1", 80_000))
        e.ingest(emptyList(), 90_001, MotionSource.Around, informative = false)
        assertNull(e.frame("v1", 90_001))
    }

    @Test
    fun protectedVehicleNeedsInformativeAbsenceOf45s() {
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(5))))), 0, MotionSource.Route)
        e.protectedIds = setOf("v1")
        for (t in listOf(1_000L, 11_000L, 21_000L, 31_000L, 41_000L)) e.ingest(emptyList(), t, MotionSource.Route)
        assertNotNull(e.frame("v1", 41_000), "40 s of absence")
        e.ingest(emptyList(), 51_000, MotionSource.Route)
        assertNull(e.frame("v1", 51_000), "50 s of absence")
    }

    @Test
    fun protectedAbsenceIgnoresUninformativeAndLongGapsCountTenSeconds() {
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(5))))), 0, MotionSource.Route)
        e.protectedIds = setOf("v1")
        e.ingest(emptyList(), 1_000, MotionSource.Route)
        e.ingest(emptyList(), 100_000, MotionSource.Route, informative = false)
        e.ingest(emptyList(), 200_000, MotionSource.Route, informative = false)
        assertNotNull(e.frame("v1", 200_000))
        // a seen response resets the timer
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(5))))), 210_000, MotionSource.Route)
        for (t in listOf(211_000L, 221_000L, 231_000L, 241_000L)) e.ingest(emptyList(), t, MotionSource.Route)
        assertNotNull(e.frame("v1", 241_000))
    }

    @Test
    fun branchInformativeOverridesTopLevel() {
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(5))))), 0, MotionSource.Route)
        e.ingest(emptyList(), 20_000, MotionSource.Route, informative = true, branchInformative = mapOf("r1" to false))
        assertNotNull(e.frame("v1", 20_000))
        e.ingest(emptyList(), 20_001, MotionSource.Route, informative = false, branchInformative = mapOf("r1" to true))
        assertNull(e.frame("v1", 20_001))
    }

    @Test
    fun circleKeepsUnlistedVehicleFor15s() {
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(5))))), 0, MotionSource.Around)
        e.frame("v1", 0)
        e.ingest(emptyList(), 10_000, MotionSource.Around, true, LatLng(lat0, lng0), 500.0)
        assertNotNull(e.frame("v1", 10_000))
        e.ingest(emptyList(), 15_001, MotionSource.Around, true, LatLng(lat0, lng0), 500.0)
        assertNull(e.frame("v1", 15_001))
    }

    @Test
    fun newAroundVehicleWithoutPositionIsIgnoredButRouteKeepsIt() {
        val none = testVehicleUi(id = "x")
        val around = MotionEngine()
        around.ingest(listOf(none), 0, MotionSource.Around)
        assertEquals(0, around.size)
        val route = MotionEngine()
        route.ingest(listOf(none), 0, MotionSource.Route)
        assertEquals(1, route.size)
        assertNull(route.frame("x", 0))
    }

    private fun trailLen(t: List<LatLng>) = t.zipWithNext().sumOf { (a, b) -> dist(a, b) }

    /** 1 m/s base speed: with a deep buffer the engine runs at 2.5 vertices/s. */
    private fun drive(seconds: Int, metersPerPx: Double, vertices: Int = 150): MotionFrame {
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(vertices), 3.6)))), 0, MotionSource.Route)
        var f = e.frame("v1", 0, metersPerPx)!!
        var t = 0L
        repeat(seconds * 4) { t += 250; f = e.frame("v1", t, metersPerPx)!! }
        return f
    }

    @Test
    fun trailIsLimitedToTwentySeconds() {
        val f = drive(30, 10.0)
        val len = trailLen(f.trail)
        assertTrue(len in 45.0..52.0, "len $len")
    }

    @Test
    fun trailIsCappedAtThirtyMetersOrFiftySixPixels() {
        val small = drive(15, 0.0)
        assertTrue(trailLen(small.trail) in 33.0..38.0, "no scale keeps the 20 s window: ${trailLen(small.trail)}")
        val floor = drive(15, 0.1) // 56 px * 0.1 m/px = 5.6 m, the 30 m floor applies
        assertTrue(trailLen(floor.trail) in 27.0..30.0, "cap 30 m: ${trailLen(floor.trail)}")
        // 56 px * 0.8 m/px = 44.8 m
        val wide = drive(19, 0.8) // 2.5 m/s: 47 m driven, the 20 s window still holds all of it
        assertTrue(trailLen(wide.trail) in 41.0..44.8, "cap 44.8 m: ${trailLen(wide.trail)}")
        // the newest point is the vehicle itself
        assertEquals(small.lat, small.trail.last().lat, 1e-12)
    }

    @Test
    fun neighborsKeepNoTrailAndTrailIsEmptyUntilTwoPoints() {
        val e = MotionEngine()
        e.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(50), 3.6)))), 0, MotionSource.Neighbor)
        e.frame("v1", 0)
        var f = e.frame("v1", 250)!!
        repeat(20) { f = e.frame("v1", 500L + it * 250)!! }
        assertEquals(emptyList(), f.trail)
        val r = MotionEngine()
        r.ingest(listOf(bus(chunks = arrayOf(chunk(1, north(50), 3.6)))), 0, MotionSource.Route)
        assertEquals(emptyList(), r.frame("v1", 0)!!.trail)
    }

    @Test
    fun replaysContractSnapshot() {
        val snap = ContractFiles.parse(ContractFiles.v2.resolve("examples/snap_routes.json")).jsonObject
        val raw = snap["data"]!!.jsonObject["vehicles"]!!.jsonArray
        val vehicles: List<Vehicle> = DgbusJson.json.decodeFromJsonElement(ListSerializer(Vehicle.serializer()), raw)
        val uis: List<VehicleUi> = vehicles.map { it.toUi() }
        assertTrue(uis.isNotEmpty())
        val e = MotionEngine()
        e.ingest(uis, 1_000, MotionSource.Route)
        for (u in uis) {
            val chunks = u.chunks
            if (chunks.isEmpty()) continue
            val f0 = e.frame(u.id, 1_000)!!
            val first = chunks.last().points.first()
            assertEquals(first.lat, f0.lat, 1e-12)
            assertEquals(first.lng, f0.lng, 1e-12)
            if (chunks.last().points.size >= 2) {
                val pts = chunks.last().points
                assertEquals(MotionEngine.bearing(pts[0], pts[min(8, pts.size - 1)])!!, f0.headingDeg, 1e-9)
                val f1 = e.frame(u.id, 1_250)!!
                assertTrue(dist(first, LatLng(f1.lat, f1.lng)) > 0.0)
                // never beyond the last vertex of the chunk
                assertTrue(dist(first, LatLng(f1.lat, f1.lng)) <= dist(first, pts.last()) + 1e-6)
            }
        }
    }
}
