package net.hanggok.dgbus.stores

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.model.StopArrival
import net.hanggok.dgbus.model.StopInfoResponse
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.RouteUiState
import net.hanggok.dgbus.store.SeqKind
import net.hanggok.dgbus.store.StopRow
import net.hanggok.dgbus.store.StopRowsBuilder
import net.hanggok.dgbus.store.VehicleUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CurRouteBlockTest {
    private val arrival = StopArrival(routeId = "R1", routeNo = "401", moveDir = "0", vhcNo2 = "1234", arrState = "", bsGap = 2, arrTime = 300)
    private val stops = (0..5).map { RouteStopUi("S$it", "정류장$it", it, 35.0 + it * 0.001, 128.0) }
    private val bus = VehicleUi(
        id = "v1", plate = "1234", routeId = "R1", routeNo = "401", routeTCd = "3", dirLabel = null, region = Region.Daegu,
        express = false, lowFloor = null, model = null, modelYear = null, lat = 35.0, lng = 128.0, heading = null,
        basis = PositionBasis.Precise, speedKmh = null, distM = null, approaching = null, inRadius = null,
        moveDir = "0", seq = 1, seqKind = SeqKind.At, vhcNo = "서울70바1234",
    )

    private fun row(vararg a: StopArrival) = StopRow(mutableSetOf("R1"), "R1", "401", "3", "0", null, null, null, null, null, a.toMutableList())

    private fun block(route: RouteUiState, r: StopRow) =
        StopRowsBuilder(StopInfoResponse(bsId = "S3"), 0L, null, false, null, emptyMap()).route(true, null, "0").currentBlock(r, route, "S3")

    @Test
    fun followsTheFirstArrivalsBusAndOffersTheOtherDirection() {
        val route = RouteUiState(routeId = "R1", routeNo = "401", vehicles = listOf(bus), stops = mapOf("0" to stops), dir = "0", circular = false)
        val b = block(route, row(arrival))
        assertEquals("v1", b.followVehicleId)
        assertEquals("1", b.reverseDir)
    }

    @Test
    fun noFollowWithoutAVehicleAndNoReverseOnACircularRoute() {
        val route = RouteUiState(routeId = "R1", routeNo = "401", vehicles = emptyList(), stops = mapOf("0" to stops), dir = "0", circular = true)
        val b = block(route, row(arrival))
        assertNull(b.followVehicleId)
        assertNull(b.reverseDir)
    }
}
