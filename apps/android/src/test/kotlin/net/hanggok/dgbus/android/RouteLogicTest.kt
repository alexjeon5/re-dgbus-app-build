package net.hanggok.dgbus.android

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.VehicleUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteLogicTest {
    private fun stop(seq: Int, bsId: String? = "bs-$seq", name: String = "정류장 $seq") =
        RouteStopUi(bsId, name, seq, 35.87 + seq * 0.002, 128.60)

    private fun vehicle(
        id: String,
        lat: Double? = 35.87,
        lng: Double? = 128.60,
        basis: PositionBasis = PositionBasis.Precise,
        tcd: String? = "3",
        no: String = "649",
    ) = VehicleUi(
        id = id, plate = "70$id", routeId = "649", routeNo = no, routeTCd = tcd, dirLabel = null,
        region = Region.Daegu, express = false, lowFloor = true, model = null, modelYear = null,
        lat = lat, lng = lng, heading = null, basis = basis, speedKmh = null, distM = null,
        approaching = null, inRadius = null,
    )

    private val stops = (0..5).map { stop(it) }

    @Test
    fun assignsVehicleToNearestStop() {
        val v = vehicle("1", lat = stops[3].lat + 0.0002)
        assertEquals(mapOf(3 to listOf(v)), assignVehiclesToStops(stops, listOf(v)))
    }

    @Test
    fun skipsVehiclesWithoutPositionOrFarFromEveryStop() {
        val none = vehicle("1", lat = null, lng = null)
        val far = vehicle("2", lat = 36.5)
        assertTrue(assignVehiclesToStops(stops, listOf(none, far)).isEmpty())
        assertTrue(assignVehiclesToStops(emptyList(), listOf(vehicle("3"))).isEmpty())
    }

    @Test
    fun groupsSeveralVehiclesAtOneStop() {
        val a = vehicle("1", lat = stops[2].lat)
        val b = vehicle("2", lat = stops[2].lat + 0.0001)
        assertEquals(listOf(a, b), assignVehiclesToStops(stops, listOf(a, b))[2])
    }

    @Test
    fun autoScrollTargetIsFirstStopWithVehicleElseZero() {
        val vs = listOf(vehicle("1", lat = stops[4].lat), vehicle("2", lat = stops[2].lat))
        assertEquals(2, autoScrollTarget(stops, vs))
        assertEquals(0, autoScrollTarget(stops, emptyList()))
        assertEquals(0, autoScrollTarget(emptyList(), vs))
    }

    @Test
    fun mapCenterUsesFirstPositionedVehicleElseMiddleStopElseNull() {
        val vs = listOf(vehicle("1", lat = null, lng = null), vehicle("2", lat = 35.9, lng = 128.7))
        assertEquals(LatLngD(35.9, 128.7), routeMapCenter(stops, vs))
        assertEquals(LatLngD(stops[3].lat, stops[3].lng), routeMapCenter(stops, emptyList()))
        assertNull(routeMapCenter(emptyList(), emptyList()))
    }

    @Test
    fun polylineFollowsStopOrderAndDirectionPicksBySeq() {
        val shuffled = mapOf("0" to listOf(stop(2), stop(0), stop(1)), "1" to emptyList())
        assertEquals(listOf("0"), routeDirections(shuffled))
        val ordered = directionStops(shuffled, "0")
        assertEquals(listOf(0, 1, 2), ordered.map { it.seq })
        assertEquals(ordered.map { it.lat to it.lng }, routePolyline(ordered))
    }

    @Test
    fun directionLabelNamesTheTerminal() {
        assertEquals("정류장 5 방면", directionLabel(stops))
        assertEquals("", directionLabel(emptyList()))
    }

    @Test
    fun mapStopsKeepOnlyStopsWithBsIdAndDeduplicate() {
        val list = listOf(stop(0), stop(1, bsId = null), stop(2, bsId = "bs-0"))
        assertEquals(listOf(MapStop("bs-0", "정류장 0", list[0].lat, list[0].lng)), routeMapStops(list))
    }

    @Test
    fun mapBusesDropUnpositionedAndFlagStopLevelEstimates() {
        val buses = routeMapBuses(
            listOf(
                vehicle("1", basis = PositionBasis.StopLevel),
                vehicle("2"),
                vehicle("3", lat = null, lng = null),
            ),
        )
        assertEquals(listOf("1", "2"), buses.map { it.id })
        assertEquals(listOf(true, false), buses.map { it.stopLevel })
    }

    @Test
    fun branchChipsStayAfterFilterAndMarkSelection() {
        val known = mergeBranchCodes(emptyList(), listOf(vehicle("1", tcd = "5"), vehicle("2", tcd = "1", no = "급행1")))
        assertEquals(listOf("1", "5"), known)
        // After selecting "1" only its vehicles remain; both codes stay known.
        assertEquals(known, mergeBranchCodes(known, listOf(vehicle("2", tcd = "1"))))
        val chips = branchChips(known, "1", listOf(vehicle("2", tcd = "1", no = "급행1")))
        assertEquals(listOf(null, "1", "5"), chips.map { it.routeTCd })
        assertEquals(listOf(false, true, false), chips.map { it.selected })
        assertTrue(branchChips(listOf("3"), null, emptyList()).isEmpty())
    }

    @Test
    fun bannerOnlyForDegradedModesWithMessage() {
        assertEquals("오류", routeBanner(LiveMode.Error, "오류"))
        assertEquals("일부", routeBanner(LiveMode.Partial, "일부"))
        assertNull(routeBanner(LiveMode.Precise, "x"))
        assertNull(routeBanner(LiveMode.Error, ""))
    }
}
