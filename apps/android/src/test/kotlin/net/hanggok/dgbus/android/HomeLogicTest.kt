package net.hanggok.dgbus.android

import android.Manifest
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.store.HomeUiState
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.NearbyStopUi
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.SearchHit
import net.hanggok.dgbus.store.SearchKind
import net.hanggok.dgbus.store.StopUiState
import net.hanggok.dgbus.store.VehicleUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLogicTest {

    private fun bus(
        id: String,
        distM: Int?,
        inRadius: Boolean? = true,
        lat: Double? = 35.8,
        lng: Double? = 128.6,
        basis: PositionBasis = PositionBasis.Precise,
        dir: String? = "상행",
    ) = VehicleUi(
        id = id, plate = "1234", routeId = "r-$id", routeNo = "401", routeTCd = null,
        dirLabel = dir, region = Region.Daegu, express = false, lowFloor = null,
        model = null, modelYear = null, lat = lat, lng = lng, heading = null,
        basis = basis, speedKmh = null, distM = distM, approaching = null, inRadius = inRadius,
    )

    @Test
    fun groupNearbyBusesPutsOutsideRadiusAfterInsideAndSortsByDistance() {
        val sorted = groupNearbyBuses(
            listOf(
                bus("a", 900, inRadius = false),
                bus("b", 500),
                bus("c", null),
                bus("d", 100),
                bus("e", 300, inRadius = null),
            ),
        )
        assertEquals(listOf("d", "e", "b", "c", "a"), sorted.map { it.id })
    }

    @Test
    fun busDistanceTextFormatsMetersAndKilometers() {
        assertEquals("", busDistanceText(null))
        assertEquals("320m", busDistanceText(320))
        assertEquals("999m", busDistanceText(999))
        assertEquals("1.2km", busDistanceText(1234))
    }

    @Test
    fun busRowTextJoinsDirectionAndDistance() {
        assertEquals("상행 · 320m", busRowText(bus("a", 320)))
        assertEquals("320m", busRowText(bus("a", 320, dir = null)))
        assertEquals("상행", busRowText(bus("a", null)))
        assertEquals("", busRowText(bus("a", null, dir = " ")))
    }

    @Test
    fun toMapBusesDropsUnpositionedAndMarksStopLevel() {
        val out = toMapBuses(
            listOf(
                bus("a", 1),
                bus("b", 2, lat = null),
                bus("c", 3, basis = PositionBasis.StopLevel),
            ),
        )
        assertEquals(listOf("a", "c"), out.map { it.id })
        assertFalse(out[0].stopLevel)
        assertTrue(out[1].stopLevel)
        assertEquals("r-a", out[0].routeId)
    }

    @Test
    fun homeStatusTextCoversZoomErrorStarting() {
        assertEquals("주변 버스는 지도 확대 후 표시", homeStatusText(true, LiveMode.Precise, ""))
        assertEquals("끊김", homeStatusText(false, LiveMode.Error, "끊김"))
        assertEquals("버스 정보를 불러오지 못했어요", homeStatusText(false, LiveMode.Error, ""))
        assertEquals("준비 중", homeStatusText(false, LiveMode.Starting, "준비 중"))
        assertNull(homeStatusText(false, LiveMode.Starting, ""))
        assertNull(homeStatusText(false, LiveMode.Precise, "x"))
    }

    @Test
    fun settleSheetSnapsToNearestAnchorWhenSlow() {
        assertEquals(SheetState.Collapsed, settleSheet(0.0f, 0f, SheetState.Peek))
        assertEquals(SheetState.Collapsed, settleSheet(0.24f, 100f, SheetState.Peek))
        assertEquals(SheetState.Peek, settleSheet(0.25f, 0f, SheetState.Collapsed))
        assertEquals(SheetState.Peek, settleSheet(0.50f, -150f, SheetState.Peek))
        assertEquals(SheetState.Peek, settleSheet(0.74f, -350f, SheetState.Peek))
        assertEquals(SheetState.Expanded, settleSheet(0.75f, 0f, SheetState.Peek))
        assertEquals(SheetState.Expanded, settleSheet(1.0f, 200f, SheetState.Expanded))
    }

    @Test
    fun settleSheetClampsOutOfRangeFraction() {
        assertEquals(SheetState.Collapsed, settleSheet(-0.4f, 0f, SheetState.Peek))
        assertEquals(SheetState.Expanded, settleSheet(1.6f, 0f, SheetState.Peek))
    }

    @Test
    fun settleSheetFlingsUpOnNegativeVelocity() {
        assertEquals(SheetState.Peek, settleSheet(0.10f, -600f, SheetState.Collapsed))
        assertEquals(SheetState.Expanded, settleSheet(0.55f, -600f, SheetState.Collapsed))
        assertEquals(SheetState.Expanded, settleSheet(0.45f, -500f, SheetState.Peek))
        assertEquals(SheetState.Expanded, settleSheet(0.80f, -500f, SheetState.Expanded))
        assertEquals(SheetState.Peek, settleSheet(0.15f, -500f, SheetState.Expanded))
    }

    @Test
    fun settleSheetFlingsDownOnPositiveVelocity() {
        assertEquals(SheetState.Peek, settleSheet(0.90f, 600f, SheetState.Expanded))
        assertEquals(SheetState.Collapsed, settleSheet(0.45f, 600f, SheetState.Expanded))
        assertEquals(SheetState.Collapsed, settleSheet(0.55f, 500f, SheetState.Peek))
        assertEquals(SheetState.Collapsed, settleSheet(0.20f, 500f, SheetState.Collapsed))
        assertEquals(SheetState.Peek, settleSheet(0.85f, 500f, SheetState.Collapsed))
    }

    @Test
    fun sheetHeightToFractionMapsAnchorsPiecewiseLinearly() {
        val collapsed = 160f
        val peek = 320f
        val expanded = 600f

        assertEquals(0.0f, sheetHeightToFraction(collapsed, collapsed, peek, expanded), 1e-4f)
        assertEquals(0.25f, sheetHeightToFraction(240f, collapsed, peek, expanded), 1e-4f)
        assertEquals(0.5f, sheetHeightToFraction(peek, collapsed, peek, expanded), 1e-4f)
        assertEquals(0.75f, sheetHeightToFraction(460f, collapsed, peek, expanded), 1e-4f)
        assertEquals(1.0f, sheetHeightToFraction(expanded, collapsed, peek, expanded), 1e-4f)
        assertEquals(0.0f, sheetHeightToFraction(50f, collapsed, peek, expanded), 1e-4f)
        assertEquals(1.0f, sheetHeightToFraction(900f, collapsed, peek, expanded), 1e-4f)
        assertEquals(0.0f, sheetHeightToFraction(200f, 200f, 200f, 200f), 1e-4f)
    }

    @Test
    fun shouldForwardCameraIdleIgnoresInitialAndProgrammaticCallbacks() {
        assertFalse(shouldForwardCameraIdle(firstIdleConsumed = false, programmatic = false))
        assertFalse(shouldForwardCameraIdle(firstIdleConsumed = false, programmatic = true))
        assertFalse(shouldForwardCameraIdle(firstIdleConsumed = true, programmatic = true))
        assertTrue(shouldForwardCameraIdle(firstIdleConsumed = true, programmatic = false))
    }

    @Test
    fun isLocationPermissionGrantedAcceptsFineOrCoarse() {
        assertTrue(
            isLocationPermissionGranted(
                mapOf(
                    Manifest.permission.ACCESS_FINE_LOCATION to true,
                    Manifest.permission.ACCESS_COARSE_LOCATION to false,
                ),
            ),
        )
        assertTrue(
            isLocationPermissionGranted(
                mapOf(
                    Manifest.permission.ACCESS_FINE_LOCATION to false,
                    Manifest.permission.ACCESS_COARSE_LOCATION to true,
                ),
            ),
        )
        assertTrue(
            isLocationPermissionGranted(
                mapOf(
                    Manifest.permission.ACCESS_FINE_LOCATION to true,
                    Manifest.permission.ACCESS_COARSE_LOCATION to true,
                ),
            ),
        )
        assertFalse(
            isLocationPermissionGranted(
                mapOf(
                    Manifest.permission.ACCESS_FINE_LOCATION to false,
                    Manifest.permission.ACCESS_COARSE_LOCATION to false,
                ),
            ),
        )
        assertFalse(isLocationPermissionGranted(emptyMap()))
    }

    @Test
    fun stopMapPointRequiresBothCoordinatesAndFallsBackToBsId() {
        assertNull(stopMapPoint(StopUiState(bsId = "7001", name = "반월당", lat = null, lng = null)))
        assertNull(stopMapPoint(StopUiState(bsId = "7001", name = "반월당", lat = 35.86, lng = null)))
        assertNull(stopMapPoint(StopUiState(bsId = "7001", name = "반월당", lat = null, lng = 128.59)))

        val named = stopMapPoint(StopUiState(bsId = "7001", name = "반월당", lat = 35.86, lng = 128.59))
        assertEquals(
            LatLngD(35.86, 128.59) to MapStop("7001", "반월당", 35.86, 128.59),
            named,
        )

        val unnamed = stopMapPoint(StopUiState(bsId = "7001", name = " ", lat = 35.86, lng = 128.59))
        assertEquals(
            LatLngD(35.86, 128.59) to MapStop("7001", "7001", 35.86, 128.59),
            unnamed,
        )
    }

    @Test
    fun searchHitHelpersExtractRouteNoAndStopCenter() {
        val routeHit = SearchHit(
            kind = SearchKind.Route,
            id = "3000401000",
            title = "401",
            subtitle = "갓바위 ↔ 범물동",
            routeTCd = "3",
            express = false,
            region = Region.Daegu,
        )
        assertEquals("401", routeNoFromHit(routeHit))
        assertNull(routeNoFromHit(routeHit.copy(title = "  ")))

        val stopWithPos = SearchHit(
            kind = SearchKind.Stop,
            id = "7001001",
            title = "반월당",
            subtitle = "401, 급행1",
            routeTCd = null,
            express = false,
            region = Region.Unknown,
            lat = 35.864,
            lng = 128.593,
        )
        assertEquals(LatLngD(35.864, 128.593), stopCenterFromHit(stopWithPos))
        assertNull(stopCenterFromHit(stopWithPos.copy(lat = null)))
        assertNull(stopCenterFromHit(stopWithPos.copy(lng = null)))
    }

    @Test
    fun homeUiStateCarriesNearbyStops() {
        val stop = NearbyStopUi(
            bsId = "7001001",
            name = "반월당",
            lat = 35.864,
            lng = 128.593,
            distM = 120,
            distText = "120m",
        )
        val state = HomeUiState(nearbyStops = listOf(stop))
        assertEquals(listOf(stop), state.nearbyStops)
    }
}
