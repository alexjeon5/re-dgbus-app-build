package net.hanggok.dgbus.store

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.model.Chunk
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.model.Vehicle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal fun testVehicleUi(
    id: String = "v1",
    plate: String = "1234",
    routeId: String? = "r1",
    gpsTm: String? = null,
    basis: PositionBasis = PositionBasis.Precise,
    lowFloor: Boolean? = null,
    vhcNo: String? = null,
    chunks: List<TrackChunk> = emptyList(),
    stopPos: LatLng? = null,
    heading: Double? = null,
    speedKmh: Double? = null,
) = VehicleUi(
    id = id, plate = plate, routeId = routeId, routeNo = "401", routeTCd = null, dirLabel = null,
    region = Region.Daegu, express = false, lowFloor = lowFloor, model = null, modelYear = null,
    lat = stopPos?.lat ?: chunks.lastOrNull()?.points?.lastOrNull()?.lat,
    lng = stopPos?.lng ?: chunks.lastOrNull()?.points?.lastOrNull()?.lng,
    heading = heading, basis = basis, speedKmh = speedKmh, distM = null, approaching = null, inRadius = null,
    vhcNo = vhcNo, gpsTm = gpsTm, chunks = chunks, stopPos = stopPos,
)

class VehicleUiTest {
    // 08:30:16 KST on an arbitrary day (= 23:30:16 UTC the day before).
    private val now = (20_000L * 86_400 + 23 * 3_600 + 30 * 60 + 16) * 1000

    @Test
    fun ageAndFreshnessClasses() {
        assertEquals(4, testVehicleUi(gpsTm = "083012").ageSec(now))
        assertEquals(Freshness.Live, testVehicleUi(gpsTm = "083012").freshness(now))
        assertEquals(20, testVehicleUi(gpsTm = "082956").ageSec(now))
        assertEquals(Freshness.Delayed, testVehicleUi(gpsTm = "082956").freshness(now))
        assertEquals(40, testVehicleUi(gpsTm = "082936").ageSec(now))
        assertEquals(Freshness.Lost, testVehicleUi(gpsTm = "082936").freshness(now))
    }

    @Test
    fun classBoundaries() {
        assertEquals(Freshness.Live, testVehicleUi(gpsTm = "083006").freshness(now))
        assertEquals(Freshness.Delayed, testVehicleUi(gpsTm = "083005").freshness(now))
        assertEquals(Freshness.Delayed, testVehicleUi(gpsTm = "082946").freshness(now))
        assertEquals(Freshness.Lost, testVehicleUi(gpsTm = "082945").freshness(now))
    }

    @Test
    fun midnightWrap() {
        // 00:00:05 KST = 15:00:05 UTC
        val t = (20_000L * 86_400 + 15 * 3_600 + 5) * 1000
        assertEquals(7, testVehicleUi(gpsTm = "235958").ageSec(t))
    }

    @Test
    fun unknownAndFutureFixesAreLive() {
        assertNull(testVehicleUi(gpsTm = null).ageSec(now))
        assertNull(testVehicleUi(gpsTm = "0830").ageSec(now))
        assertNull(testVehicleUi(gpsTm = "ab3012").ageSec(now))
        assertNull(testVehicleUi(gpsTm = "083100").ageSec(now))
        assertEquals(Freshness.Live, testVehicleUi(gpsTm = "083100").freshness(now))
        assertEquals(Freshness.Live, testVehicleUi(gpsTm = null).freshness(now))
    }

    @Test
    fun stopLevelWinsAndHasNoAge() {
        val v = testVehicleUi(gpsTm = "082936", basis = PositionBasis.StopLevel)
        assertNull(v.ageSec(now))
        assertEquals(Freshness.StopLevel, v.freshness(now))
    }

    @Test
    fun markerLabel() {
        assertEquals("1234", testVehicleUi(plate = "1234").markerLabel())
        assertEquals("1234 저상", testVehicleUi(plate = "1234", lowFloor = true).markerLabel())
        assertEquals("1234", testVehicleUi(plate = "1234", lowFloor = false).markerLabel())
        assertEquals("대구71사1234 저상", testVehicleUi(plate = "", vhcNo = "대구71사1234", lowFloor = true).markerLabel())
        assertEquals("", testVehicleUi(plate = "").markerLabel())
    }

    @Test
    fun toUiFillsTrackFields() {
        val a = listOf(LatLng(35.0, 128.0), LatLng(35.0001, 128.0))
        val v = Vehicle(
            id = "c1", vhcNo = "대구71사1234", vhcNo2 = "1234", co = "dg", routeId = "r1", gpsTm = "083012",
            chunks = listOf(
                Chunk(posNo = 1, speed = 10.0, dstBsNm = "반월당", v = a),
                Chunk(posNo = 2, speed = 12.0, dstBsNm = null, v = a),
            ),
        )
        val ui = v.toUi()
        assertEquals("대구71사1234", ui.vhcNo)
        assertEquals("083012", ui.gpsTm)
        assertEquals("반월당", ui.dstBsNm)
        assertEquals(listOf(TrackChunk(1, 10.0, a), TrackChunk(2, 12.0, a)), ui.chunks)
        assertNull(ui.stopPos)

        val stop = Vehicle(id = "c2", co = "gs", stopPos = LatLng(35.8, 128.7), seq = 3).toUi()
        assertEquals(LatLng(35.8, 128.7), stop.stopPos)
        assertEquals(PositionBasis.StopLevel, stop.basis)
        assertEquals(emptyList(), stop.chunks)
    }
}
