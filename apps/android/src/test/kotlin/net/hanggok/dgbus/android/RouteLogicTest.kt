package net.hanggok.dgbus.android

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.store.BranchUi
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.SeqKind
import net.hanggok.dgbus.store.VehicleUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteLogicTest {
    private fun stop(
        seq: Int,
        bsId: String? = "bs-$seq",
        name: String = "정류장 $seq",
        passed: Boolean = false,
        hereIds: List<String> = emptyList(),
        nextIds: List<String> = emptyList(),
    ) = RouteStopUi(
        bsId = bsId,
        name = name,
        seq = seq,
        lat = 35.87 + seq * 0.002,
        lng = 128.60,
        passed = passed,
        vehicleHere = hereIds.isNotEmpty(),
        vehicleNext = nextIds.isNotEmpty(),
        hereIds = hereIds,
        nextIds = nextIds,
    )

    private fun vehicle(
        id: String,
        lat: Double? = 35.87,
        lng: Double? = 128.60,
        basis: PositionBasis = PositionBasis.Precise,
        tcd: String? = "3",
        no: String = "649",
        moveDir: String? = "0",
        seq: Int? = null,
        seqKind: SeqKind? = null,
        stopBsId: String? = null,
    ) = VehicleUi(
        id = id,
        plate = "70$id",
        routeId = "649",
        routeNo = no,
        routeTCd = tcd,
        dirLabel = null,
        region = Region.Daegu,
        express = false,
        lowFloor = true,
        model = null,
        modelYear = null,
        lat = lat,
        lng = lng,
        heading = null,
        basis = basis,
        speedKmh = null,
        distM = null,
        approaching = null,
        inRadius = null,
        moveDir = moveDir,
        seq = seq,
        seqKind = seqKind,
        stopBsId = stopBsId,
    )

    private fun branch(
        routeId: String,
        routeTCd: String? = null,
        label: String = "",
        express: Boolean = false,
    ) = BranchUi(
        routeId = routeId,
        mode = LiveMode.Precise,
        message = "",
        routeTCd = routeTCd,
        label = label,
        express = express,
    )

    private val stops = (0..5).map { stop(it) }

    @Test
    fun mapDirectionFilterKeepsSelectedAndNullMoveDirOnly() {
        val v0 = vehicle("v0", moveDir = "0")
        val v1 = vehicle("v1", moveDir = "1")
        val vNull = vehicle("vn", moveDir = null)
        assertEquals(listOf("v0", "vn"), vehiclesForMapDirection(listOf(v0, v1, vNull), "0").map { it.id })
        assertEquals(listOf("v1", "vn"), vehiclesForMapDirection(listOf(v0, v1, vNull), "1").map { it.id })
        assertEquals(listOf("v0", "v1", "vn"), vehiclesForMapDirection(listOf(v0, v1, vNull), null).map { it.id })
    }

    @Test
    fun listRowsPlaceNextBeforeStopAndHereOnStop() {
        val vNext = vehicle("v-next", moveDir = "0", seq = 2, seqKind = SeqKind.Next, stopBsId = "bs-2")
        val vHere = vehicle("v-here", moveDir = "0", seq = 3, seqKind = SeqKind.At, stopBsId = "bs-3")
        val vOtherDir = vehicle("v-other", moveDir = "1", seq = 2, seqKind = SeqKind.Next, stopBsId = "bs-2")
        val vNoDir = vehicle("v-null", moveDir = null, seq = 3, seqKind = SeqKind.At, stopBsId = "bs-3")
        val dirStops = listOf(
            stop(0),
            stop(1),
            stop(2, nextIds = listOf("v-next", "v-other", "missing")),
            stop(3, hereIds = listOf("v-here", "v-null", "v-here")),
        )

        val rows = buildRouteListRows(dirStops, listOf(vNext, vHere, vOtherDir, vNoDir), dir = "0", followedId = null)
        assertEquals(5, rows.size)
        assertTrue(rows[0] is RouteListRow.Stop)
        assertTrue(rows[1] is RouteListRow.Stop)
        val between = rows[2] as RouteListRow.BetweenStops
        assertEquals("v-next", between.vehicle.id)
        assertEquals(2, between.targetStopIdx)
        assertFalse(between.passed)
        assertFalse(between.isFollowed)
        val stop2 = rows[3] as RouteListRow.Stop
        assertEquals("bs-2", stop2.stop.bsId)
        assertTrue(stop2.hereVehicles.isEmpty())
        val stop3 = rows[4] as RouteListRow.Stop
        assertEquals(listOf("v-here"), stop3.hereVehicles.map { it.id })
    }

    @Test
    fun dimRuleFollowsPassedStopsAndFollowedVehiclePosition() {
        val vBehind = vehicle("v-behind", moveDir = "0")
        val vFollow = vehicle("v-follow", moveDir = "0")
        val vAheadSameGap = vehicle("v-ahead-gap", moveDir = "0")
        val vAhead = vehicle("v-ahead", moveDir = "0")
        val dirStops = listOf(
            stop(0, passed = true),
            stop(1, passed = true, nextIds = listOf("v-behind")),
            stop(2, passed = false, nextIds = listOf("v-follow", "v-ahead-gap")),
            stop(3, passed = false, nextIds = listOf("v-ahead")),
        )

        val rows = buildRouteListRows(
            stops = dirStops,
            vehicles = listOf(vBehind, vFollow, vAheadSameGap, vAhead),
            dir = "0",
            followedId = "v-follow",
        )

        // Order: stop0(passed), v-behind(passed), stop1(passed), v-follow(followed,!passed),
        // v-ahead-gap(!passed), stop2(!passed), v-ahead(!passed), stop3(!passed)
        assertEquals(8, rows.size)
        assertTrue((rows[0] as RouteListRow.Stop).passed)
        assertTrue((rows[1] as RouteListRow.BetweenStops).passed)
        assertTrue((rows[2] as RouteListRow.Stop).passed)
        val followRow = rows[3] as RouteListRow.BetweenStops
        assertTrue(followRow.isFollowed)
        assertFalse(followRow.passed)
        assertFalse((rows[4] as RouteListRow.BetweenStops).passed)
        assertFalse((rows[5] as RouteListRow.Stop).passed)
        assertFalse((rows[6] as RouteListRow.BetweenStops).passed)
        assertFalse((rows[7] as RouteListRow.Stop).passed)
    }

    @Test
    fun nextBusBeforeFollowedAtStopIsMarkedPassed() {
        val vNext = vehicle("v-next", moveDir = "0")
        val vAt = vehicle("v-at", moveDir = "0")
        val dirStops = listOf(
            stop(0, passed = true),
            stop(1, passed = false, nextIds = listOf("v-next"), hereIds = listOf("v-at")),
        )

        val rows = buildRouteListRows(dirStops, listOf(vNext, vAt), dir = "0", followedId = "v-at")
        assertTrue((rows[0] as RouteListRow.Stop).passed)
        assertTrue((rows[1] as RouteListRow.BetweenStops).passed)
        assertFalse((rows[2] as RouteListRow.Stop).passed)
    }

    @Test
    fun toggleFollowClearsWhenTappedAgain() {
        assertEquals("v1", toggleFollowId(null, "v1"))
        assertNull(toggleFollowId("v1", "v1"))
        assertEquals("v2", toggleFollowId("v1", "v2"))
    }

    @Test
    fun autoScrollTargetIsFirstRowWithVehicleElseZero() {
        val vNext = vehicle("v1", moveDir = "0")
        val vHere = vehicle("v2", moveDir = "0")
        val rowsWithNext = buildRouteListRows(
            listOf(stop(0), stop(1), stop(2, nextIds = listOf("v1")), stop(3, hereIds = listOf("v2"))),
            listOf(vNext, vHere),
            dir = "0",
            followedId = null,
        )
        assertEquals(2, autoScrollTarget(rowsWithNext))

        val rowsWithHereOnly = buildRouteListRows(
            listOf(stop(0), stop(1), stop(2, hereIds = listOf("v2"))),
            listOf(vHere),
            dir = "0",
            followedId = null,
        )
        assertEquals(2, autoScrollTarget(rowsWithHereOnly))

        val rowsEmptyVehicles = buildRouteListRows(stops, emptyList(), dir = "0", followedId = null)
        assertEquals(0, autoScrollTarget(rowsEmptyVehicles))
        assertEquals(0, autoScrollTarget(emptyList()))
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
    fun branchChipsBuildFromBranchesWithAllAndFallbackLabels() {
        assertTrue(branchChips(emptyList(), null, "649").isEmpty())
        assertTrue(branchChips(listOf(branch("r1", routeTCd = "3", label = "본선")), null, "649").isEmpty())

        val branches = listOf(
            branch("r1", routeTCd = "1", label = "덕곡방면"),
            branch("r2", routeTCd = "5", label = ""),
            branch("r3", routeTCd = null, label = ""),
        )
        val allSelected = branchChips(branches, selectedRouteTCd = null, routeNo = "649")
        assertEquals(listOf("전체", "덕곡방면", "649", "649"), allSelected.map { it.label })
        assertEquals(listOf(null, "1", "5", null), allSelected.map { it.routeTCd })
        assertEquals(listOf(true, false, false, false), allSelected.map { it.selected })
        assertEquals(4, allSelected.map { it.key }.toSet().size)

        val oneSelected = branchChips(branches, selectedRouteTCd = "1", routeNo = "")
        assertEquals(listOf("전체", "덕곡방면", "r2", "r3"), oneSelected.map { it.label })
        assertEquals(listOf(false, true, false, false), oneSelected.map { it.selected })
    }

    @Test
    fun bannerOnlyForDegradedModesWithMessage() {
        assertEquals("오류", routeBanner(LiveMode.Error, "오류"))
        assertEquals("일부", routeBanner(LiveMode.Partial, "일부"))
        assertNull(routeBanner(LiveMode.Precise, "x"))
        assertNull(routeBanner(LiveMode.Error, ""))
    }
}
