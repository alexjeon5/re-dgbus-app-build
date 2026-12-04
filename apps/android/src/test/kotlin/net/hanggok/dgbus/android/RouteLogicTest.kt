package net.hanggok.dgbus.android

import net.hanggok.dgbus.BranchChip
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.RouteStopRow
import net.hanggok.dgbus.StopSummary
import net.hanggok.dgbus.StopUiState
import net.hanggok.dgbus.VehicleView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteLogicTest {
    private fun stop(
        index: Int,
        bsId: String = "bs-$index",
        name: String = "정류장 $index",
        lat: Double = 35.87 + index * 0.001,
        lng: Double = 128.60 + index * 0.001,
        passed: Boolean = false,
        vehicleIds: List<String> = emptyList(),
    ): RouteStopRow = RouteStopRow(
        bsId = bsId,
        name = name,
        index = index,
        lat = lat,
        lng = lng,
        passed = passed,
        vehicleIds = vehicleIds,
    )

    private fun vehicle(
        id: String,
        stopIndex: Int?,
        lat: Double = 35.8714,
        lng: Double = 128.6014,
        region: Region = Region.Daegu,
    ): VehicleView = VehicleView(
        id = id,
        routeId = "649",
        routeNo = "649",
        region = region,
        express = false,
        lowFloor = true,
        lat = lat,
        lng = lng,
        heading = 0f,
        plate = "대구70자 $id",
        stopIndex = stopIndex,
    )

    @Test
    fun autoScrollTargetReturnsFirstVehicleStopIndex() {
        val stops = listOf(
            stop(0, passed = true),
            stop(1, passed = true),
            stop(2, passed = true),
            stop(3, passed = false, vehicleIds = listOf("v1")),
            stop(4, passed = false),
            stop(5, passed = false, vehicleIds = listOf("v2")),
        )
        val vehicles = listOf(
            vehicle("v1", stopIndex = 3),
            vehicle("v2", stopIndex = 5),
        )

        assertEquals(3, autoScrollTarget(stops, vehicles))
    }

    @Test
    fun autoScrollTargetMatchesVehicleStopIndexWhenStopVehicleIdsEmpty() {
        val stops = (0..5).map { stop(it, passed = it < 2) }
        val vehicles = listOf(vehicle("v1", stopIndex = 4))

        assertEquals(4, autoScrollTarget(stops, vehicles))
    }

    @Test
    fun autoScrollTargetMatchesStopVehicleIdsWhenVehicleStopIndexIsNull() {
        val stops = listOf(
            stop(0, passed = true),
            stop(1, passed = false),
            stop(2, passed = false, vehicleIds = listOf("v1")),
            stop(3, passed = false),
        )
        val vehicles = listOf(vehicle("v1", stopIndex = null))

        assertEquals(2, autoScrollTarget(stops, vehicles))
    }

    @Test
    fun autoScrollTargetFallsBackToFirstNonPassedStopWhenNoVehicles() {
        val stops = listOf(
            stop(0, passed = true),
            stop(1, passed = true),
            stop(2, passed = false),
            stop(3, passed = false),
        )

        assertEquals(2, autoScrollTarget(stops, emptyList()))
    }

    @Test
    fun autoScrollTargetReturnsZeroWhenAllStopsPassedAndNoVehicles() {
        val stops = listOf(
            stop(0, passed = true),
            stop(1, passed = true),
            stop(2, passed = true),
        )

        assertEquals(0, autoScrollTarget(stops, emptyList()))
    }

    @Test
    fun autoScrollTargetReturnsZeroWhenStopsEmpty() {
        assertEquals(0, autoScrollTarget(emptyList(), listOf(vehicle("v1", stopIndex = 2))))
    }

    @Test
    fun autoScrollTargetMapsNonZeroBasedStopIndexToListPosition() {
        val stops = listOf(
            stop(index = 10, bsId = "a"),
            stop(index = 11, bsId = "b"),
            stop(index = 12, bsId = "c"),
        )
        val vehicles = listOf(vehicle("v1", stopIndex = 11))

        assertEquals(1, autoScrollTarget(stops, vehicles))
    }

    @Test
    fun autoScrollTargetIgnoresOutOfRangeVehicleStopIndex() {
        val stops = listOf(
            stop(0, passed = true),
            stop(1, passed = false),
            stop(2, passed = false),
        )
        val vehicles = listOf(vehicle("v1", stopIndex = 99))

        assertEquals(1, autoScrollTarget(stops, vehicles))
    }

    @Test
    fun groupVehiclesByStopIndexIsStableForEqualInputs() {
        val v1 = vehicle("v1", stopIndex = 3)
        val v2 = vehicle("v2", stopIndex = 3)
        val v3 = vehicle("v3", stopIndex = 8)
        val vNull = vehicle("v4", stopIndex = null)

        val first = groupVehiclesByStopIndex(listOf(v1, v2, v3, vNull))
        val second = groupVehiclesByStopIndex(listOf(v1.copy(), v2.copy(), v3.copy(), vNull.copy()))

        assertEquals(first, second)
        assertEquals(listOf(v1, v2), first[3])
        assertEquals(listOf(v3), first[8])
        assertNull(first[0])
        assertEquals(setOf(3, 8), first.keys)
    }

    @Test
    fun groupVehiclesByStopIndexKeepsUnchangedRowListsEqualOnVehicleTick() {
        val unchanged = vehicle("v1", stopIndex = 3, lat = 35.8510, lng = 128.6085)
        val movingBefore = vehicle("v2", stopIndex = 8, lat = 35.8701, lng = 128.5978)
        val movingAfter = movingBefore.copy(lat = 35.8705, lng = 128.5980)

        val before = groupVehiclesByStopIndex(listOf(unchanged, movingBefore))
        val after = groupVehiclesByStopIndex(listOf(unchanged.copy(), movingAfter))

        assertEquals(before[3], after[3])
        assertEquals(before[5].orEmpty(), after[5].orEmpty())
        assertNotEquals(before[8], after[8])
    }

    @Test
    fun groupVehiclesByStopIndexEmptyReturnsEmptyMap() {
        assertTrue(groupVehiclesByStopIndex(emptyList()).isEmpty())
    }

    @Test
    fun selectedBranchKeyChangesAcrossSelections() {
        val allSelected = listOf(
            BranchChip(null, "전체", selected = true),
            BranchChip("0", "기점→종점", selected = false),
            BranchChip("1", "종점→기점", selected = false),
        )
        val forwardSelected = allSelected.map { it.copy(selected = it.routeTCd == "0") }
        val reverseSelected = allSelected.map { it.copy(selected = it.routeTCd == "1") }

        val keyAll = selectedBranchKey(allSelected)
        val keyForward = selectedBranchKey(forwardSelected)
        val keyReverse = selectedBranchKey(reverseSelected)

        assertNull(selectedBranchKey(emptyList()))
        assertNotEquals(keyAll, keyForward)
        assertNotEquals(keyForward, keyReverse)
        assertNotEquals(keyAll, keyReverse)
    }

    @Test
    fun routeMapCenterUsesFirstVehicleElseMiddleStopElseNull() {
        val stops = listOf(
            stop(0, lat = 35.85, lng = 128.58),
            stop(1, lat = 35.86, lng = 128.59),
            stop(2, lat = 35.87, lng = 128.60),
        )
        val vehicles = listOf(
            vehicle("v1", stopIndex = 0, lat = 35.855, lng = 128.585),
            vehicle("v2", stopIndex = 2, lat = 35.872, lng = 128.602),
        )

        assertEquals(LatLngD(35.855, 128.585), routeMapCenter(stops, vehicles))
        assertEquals(LatLngD(35.86, 128.59), routeMapCenter(stops, emptyList()))
        assertNull(routeMapCenter(emptyList(), emptyList()))
    }

    @Test
    fun routeStopsToSummariesMapsFieldsAndDeduplicatesByBsId() {
        val stops = listOf(
            stop(0, bsId = "7001001", name = "반월당역", lat = 35.866, lng = 128.593),
            stop(1, bsId = "7001002", name = "중앙로역", lat = 35.871, lng = 128.601),
            stop(2, bsId = "7001001", name = "반월당역", lat = 35.866, lng = 128.593),
        )

        assertEquals(
            listOf(
                StopSummary("7001001", "반월당역", 35.866, 128.593, null, null),
                StopSummary("7001002", "중앙로역", 35.871, 128.601, null, null),
            ),
            routeStopsToSummaries(stops),
        )
    }

    @Test
    fun stopMapDataReturnsSingleStopWhenValidAndEmptyWhenZeroCoords() {
        val loaded = StopUiState(
            loading = false,
            bsId = "7001002",
            name = "중앙로역",
            lat = 35.8714,
            lng = 128.6014,
            arrivals = emptyList(),
            favorited = false,
        )
        val (center, stops) = stopMapData(loaded)
        assertEquals(LatLngD(35.8714, 128.6014), center)
        assertEquals(
            listOf(StopSummary("7001002", "중앙로역", 35.8714, 128.6014, null, null)),
            stops,
        )

        val loading = StopUiState(
            loading = true,
            bsId = "7001002",
            name = "",
            lat = 0.0,
            lng = 0.0,
            arrivals = emptyList(),
            favorited = false,
        )
        val (emptyCenter, emptyStops) = stopMapData(loading)
        assertNull(emptyCenter)
        assertTrue(emptyStops.isEmpty())
    }
}
