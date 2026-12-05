package net.hanggok.dgbus.android

import android.Manifest
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.ArrivalUi
import net.hanggok.dgbus.store.AroundSource
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.store.FavSort
import net.hanggok.dgbus.store.Favorite
import net.hanggok.dgbus.store.FavoriteKind
import net.hanggok.dgbus.store.HomeUiState
import net.hanggok.dgbus.store.NearbyStopUi
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RecentItem
import net.hanggok.dgbus.store.StopCardUi
import net.hanggok.dgbus.store.VehicleUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLogicTest {

    private fun stopFav(id: String, lat: Double? = null, lng: Double? = null, routes: List<String> = emptyList(), alias: String = "") =
        Favorite(id = id, kind = FavoriteKind.Stop, title = "정류장$id", bsId = id, lat = lat, lng = lng, routes = routes, alias = alias)

    private fun routeFav(no: String, routeId: String? = null) =
        Favorite(id = "route:$no", kind = FavoriteKind.Route, title = no, routeNo = no, routeId = routeId)

    private fun arrival(no: String) = ArrivalUi(
        routeId = "r-$no", routeLabel = no, direction = null, region = Region.Unknown, express = false, lowFloor = null,
        etaText = "3분", stopsLeftText = "", minutes = 3, stopsLeft = null, estimated = false, serviceEnded = false, preDeparture = false,
    )

    private fun card(favId: String, arrivals: List<ArrivalUi> = emptyList(), loading: Boolean = false, error: String? = null) =
        StopCardUi(favId, favId, "카드$favId", "전체 노선", arrivals, loading, error)

    private fun bus(id: String) = VehicleUi(
        id = id, plate = "1234", routeId = "r-$id", routeNo = "401", routeTCd = null,
        dirLabel = "상행", region = Region.Daegu, express = false, lowFloor = null,
        model = null, modelYear = null, lat = 35.8, lng = 128.6, heading = null,
        basis = PositionBasis.Precise, speedKmh = null, distM = 100, approaching = null, inRadius = true,
    )

    // ---- locate button and back chip ----

    @Test
    fun locateUiFollowsRequestFixAndTracking() {
        assertEquals(HomeLocateUi.Off, homeLocateUi(requested = false, located = false, tracking = false))
        assertEquals(HomeLocateUi.Off, homeLocateUi(requested = false, located = true, tracking = true))
        assertEquals(HomeLocateUi.Busy, homeLocateUi(requested = true, located = false, tracking = false))
        assertEquals(HomeLocateUi.On, homeLocateUi(requested = true, located = true, tracking = false))
        assertEquals(HomeLocateUi.Tracking, homeLocateUi(requested = true, located = true, tracking = true))
    }

    @Test
    fun trackingNeedsFollowLayerFixMeSourceAndNoPause() {
        assertTrue(homeIsTrackingMe(true, true, AroundSource.Me, false))
        assertFalse(homeIsTrackingMe(false, true, AroundSource.Me, false))
        assertFalse(homeIsTrackingMe(true, false, AroundSource.Me, false))
        assertFalse(homeIsTrackingMe(true, true, AroundSource.Map, false))
        assertFalse(homeIsTrackingMe(true, true, AroundSource.Me, true))
        assertFalse(homeIsTrackingMe(true, true, AroundSource.Me, false, routeOpen = true))
    }

    @Test
    fun backChipTextMatchesWeb() {
        assertEquals("내 위치 따라가기", homeBackChipText(followMe = true, located = true, source = AroundSource.Me, trackPaused = true))
        assertNull(homeBackChipText(followMe = false, located = true, source = AroundSource.Me, trackPaused = true))
        assertEquals("내 주변으로", homeBackChipText(followMe = false, located = true, source = AroundSource.Map, trackPaused = false))
        assertEquals("내 주변으로", homeBackChipText(followMe = true, located = true, source = AroundSource.Map, trackPaused = true))
        assertNull(homeBackChipText(followMe = true, located = false, source = AroundSource.Map, trackPaused = false))
        assertNull(homeBackChipText(followMe = true, located = true, source = AroundSource.Me, trackPaused = false))
        assertNull(homeBackChipText(followMe = false, located = true, source = AroundSource.None, trackPaused = false))
    }

    @Test
    fun awayFromMeUsesPauseFlagsAndSixtyMeters() {
        assertTrue(homeIsAwayFromMe(35.87, 128.60, 35.87, 128.60, trackPaused = true, storePaused = false))
        assertTrue(homeIsAwayFromMe(35.87, 128.60, 35.87, 128.60, trackPaused = false, storePaused = true))
        assertFalse(homeIsAwayFromMe(35.87, 128.60, 35.87, 128.60, trackPaused = false, storePaused = false))
        // 0.001 deg of latitude is about 111 m.
        assertTrue(homeIsAwayFromMe(35.871, 128.60, 35.870, 128.60, trackPaused = false, storePaused = false))
        // 0.0004 deg is about 44 m.
        assertFalse(homeIsAwayFromMe(35.8704, 128.60, 35.870, 128.60, trackPaused = false, storePaused = false))
        assertFalse(homeIsAwayFromMe(null, null, 35.87, 128.60, trackPaused = false, storePaused = false))
    }

    @Test
    fun locateFailureTextsKeepTheWebWording() {
        assertEquals("위치 권한이 꺼져 있어요. 앱 설정에서 허용해 주세요", homeLocateFailureText(HomeLocateFailure.Denied))
        assertEquals("위치 확인 시간이 초과됐어요. 잠시 뒤 다시 눌러 주세요", homeLocateFailureText(HomeLocateFailure.Timeout))
        assertEquals("현재 위치를 확인할 수 없어요", homeLocateFailureText(HomeLocateFailure.Unavailable))
    }

    @Test
    fun hubFixIsFreshWhenNotOlderThanThirtySecondsBeforeTheRequest() {
        assertFalse(homeIsFreshFix(null, 100_000))
        assertTrue(homeIsFreshFix(100_000, 100_000))
        assertTrue(homeIsFreshFix(70_000, 100_000))
        assertFalse(homeIsFreshFix(69_999, 100_000))
    }

    @Test
    fun fixIsForwardedOnFirstFixAndAfterAMove() {
        assertTrue(homeShouldForwardFix(null, 35.87, 128.60))
        assertFalse(homeShouldForwardFix(LatLng(35.87, 128.60), 35.87, 128.60))
        assertTrue(homeShouldForwardFix(LatLng(35.87, 128.60), 35.8705, 128.60))
    }

    @Test
    fun isLocationPermissionGrantedAcceptsFineOrCoarse() {
        assertTrue(isLocationPermissionGranted(mapOf(Manifest.permission.ACCESS_FINE_LOCATION to true, Manifest.permission.ACCESS_COARSE_LOCATION to false)))
        assertTrue(isLocationPermissionGranted(mapOf(Manifest.permission.ACCESS_FINE_LOCATION to false, Manifest.permission.ACCESS_COARSE_LOCATION to true)))
        assertFalse(isLocationPermissionGranted(mapOf(Manifest.permission.ACCESS_FINE_LOCATION to false, Manifest.permission.ACCESS_COARSE_LOCATION to false)))
        assertFalse(isLocationPermissionGranted(emptyMap()))
    }

    // ---- favourites ----

    @Test
    fun sortAnchorKeepsThePreviousPositionUntilAHundredMetersMove() {
        val a = LatLng(35.8700, 128.6000)
        val start = LatLng(35.8, 128.5)
        assertEquals(start, homeSortAnchor(null, null, null, start))
        assertEquals(a, homeSortAnchor(null, a.lat, a.lng, start))
        // 0.0005 deg is about 55 m: keep.
        assertEquals(a, homeSortAnchor(a, 35.8705, 128.6000, start))
        // 0.002 deg is about 220 m: move.
        assertEquals(LatLng(35.872, 128.6), homeSortAnchor(a, 35.872, 128.6, start))
        assertNull(homeSortAnchor(null, null, null, null))
    }

    @Test
    fun orderedStopCardsSortsByDistanceOrKeepsTheManualOrder() {
        val far = stopFav("far", 35.90, 128.60)
        val near = stopFav("near", 35.8701, 128.6001)
        val none = stopFav("none")
        val route = routeFav("401")
        val favs = listOf(far, route, none, near)
        val cards = listOf(card("near"), card("far"))
        val anchor = LatLng(35.87, 128.60)

        val nearOrder = homeOrderedStopCards(cards, favs, FavSort.Near, anchor)
        assertEquals(listOf("near", "far", "none"), nearOrder.map { it.first.id })

        val custom = homeOrderedStopCards(cards, favs, FavSort.Custom, anchor)
        assertEquals(listOf("far", "none", "near"), custom.map { it.first.id })

        // No position: the stored order stays.
        assertEquals(listOf("far", "none", "near"), homeOrderedStopCards(cards, favs, FavSort.Near, null).map { it.first.id })
    }

    @Test
    fun missingCardBecomesALoadingPlaceholder() {
        val placeholder = homeOrderedStopCards(emptyList(), listOf(stopFav("a", alias = "집", routes = listOf("401", "급행1"))), FavSort.Custom, null).single().second
        assertTrue(placeholder.loading)
        assertEquals("집", placeholder.title)
        assertEquals("401 · 급행1", placeholder.subtitle)
        assertEquals("a", placeholder.bsId)
        assertEquals("불러오는 중…", homeCardNote(placeholder))
    }

    @Test
    fun cardNoteCoversLoadingErrorEmptyAndRows() {
        assertNull(homeCardNote(card("a", listOf(arrival("401")))))
        assertEquals("도착 정보 불러오기 실패", homeCardNote(card("a", error = "도착 정보 불러오기 실패")))
        assertEquals("불러오는 중…", homeCardNote(card("a", loading = true)))
        assertEquals("도착 정보 없음", homeCardNote(card("a")))
        assertTrue(homeCardRetryable(card("a", error = "도착 정보 불러오기 실패 · 다시 누르기")))
        assertFalse(homeCardRetryable(card("a", error = "도착 정보 불러오기 실패")))
        assertFalse(homeCardRetryable(card("a")))
    }

    @Test
    fun routeOptionsMergeServedRoutesWithTheFilterNumerically() {
        val fav = stopFav("a", routes = listOf("급행1", "9"))
        val c = card("a", listOf(arrival("401"), arrival("9"), arrival("101"), arrival("401")))
        assertEquals(listOf("9", "101", "401", "급행1"), homeRouteOptions(c, fav))
    }

    @Test
    fun toggledRoutesAddsOnceAndRemoves() {
        assertEquals(listOf("401", "9"), homeToggledRoutes(listOf("401"), "9", true))
        assertEquals(listOf("401"), homeToggledRoutes(listOf("401"), "401", true))
        assertEquals(listOf("401"), homeToggledRoutes(listOf("401", "9"), "9", false))
        assertEquals(emptyList<String>(), homeToggledRoutes(emptyList(), "9", false))
    }

    @Test
    fun aliasIsClampedToTwelveCharacters() {
        assertEquals("가나다라마바사아자차카타", homeClampAlias("가나다라마바사아자차카타파하"))
        assertEquals("집", homeClampAlias("집"))
    }

    @Test
    fun moveButtonsShowForRoutesAlwaysAndStopsOnlyInManualSort() {
        assertTrue(homeShowMoveButtons(FavoriteKind.Route, FavSort.Near))
        assertTrue(homeShowMoveButtons(FavoriteKind.Stop, FavSort.Custom))
        assertFalse(homeShowMoveButtons(FavoriteKind.Stop, FavSort.Near))
    }

    @Test
    fun peerPositionCountsOnlyTheSameKind() {
        val favs = listOf(stopFav("a"), routeFav("401"), stopFav("b"), routeFav("9"))
        assertEquals(0 to 2, homePeerPosition(favs, "a"))
        assertEquals(1 to 2, homePeerPosition(favs, "b"))
        assertEquals(1 to 2, homePeerPosition(favs, "route:9"))
        assertNull(homePeerPosition(favs, "zzz"))
    }

    @Test
    fun starStopsUseOwnCoordinatesThenTheCatalog() {
        val catalog = listOf(CatalogStopUi("b", "카탈로그 b", 35.5, 128.5))
        val stars = homeStarStops(
            listOf(stopFav("a", 35.1, 128.1, alias = "별칭"), stopFav("b"), stopFav("c"), routeFav("401")),
            catalog,
        )
        assertEquals(listOf("a", "b"), stars.map { it.bsId })
        assertEquals("별칭", stars[0].name)
        assertEquals(35.5, stars[1].lat, 0.0)
        assertEquals("정류장b", stars[1].name)
        assertTrue(homeStarStops(listOf(stopFav("x")), emptyList()).isEmpty())
    }

    @Test
    fun routeFavouriteIdPrefersTheStoredRouteId() {
        assertEquals("R1", homeFavoriteRouteId(routeFav("401", routeId = "R1")))
        // Number-keyed favourite without a route id: looked up by number.
        assertNull(homeFavoriteRouteId(routeFav("401")))
        // Phase 1 favourite: the id carries the route id.
        val old = Favorite(id = "route:3000401000", kind = FavoriteKind.Route, title = "401")
        assertEquals("3000401000", homeFavoriteRouteId(old))
        assertEquals("401", homeFavoriteRouteNo(old))
        assertEquals("401", homeFavoriteRouteNo(routeFav("401")))
    }

    // ---- recents, notes, misc ----

    @Test
    fun recentLabelsAndKeys() {
        val stop = RecentItem.Stop("7001", "반월당")
        val route = RecentItem.Route("401", "R1", "3")
        assertEquals("반월당", homeRecentLabel(stop))
        assertEquals("401번", homeRecentLabel(route))
        assertEquals("s:7001", homeRecentKey(stop))
        assertEquals("r:401", homeRecentKey(route))
    }

    @Test
    fun nearNoteDependsOnTheFix() {
        assertEquals("가까운 정류장 확인 중", homeNearNote(true))
        assertEquals("내 위치를 켜서 주변 정류장 확인", homeNearNote(false))
    }

    @Test
    fun pillsOnlyForSeveralBuses() {
        assertFalse(homeUsePills(emptyList()))
        assertFalse(homeUsePills(listOf(bus("a"))))
        assertTrue(homeUsePills(listOf(bus("a"), bus("b"))))
    }

    @Test
    fun selectedAroundIdClampsThePage() {
        assertNull(homeSelectedAroundId(emptyList(), 0))
        assertEquals("a", homeSelectedAroundId(listOf("a", "b"), 0))
        assertEquals("b", homeSelectedAroundId(listOf("a", "b"), 1))
        assertEquals("b", homeSelectedAroundId(listOf("a", "b"), 5))
        assertEquals("a", homeSelectedAroundId(listOf("a", "b"), -1))
    }

    @Test
    fun homeUiStateCarriesNearbyStops() {
        val stop = NearbyStopUi(bsId = "7001001", name = "반월당", lat = 35.864, lng = 128.593, distM = 120, distText = "120m")
        val state = HomeUiState(nearbyStops = listOf(stop))
        assertEquals(listOf(stop), state.nearbyStops)
    }

    @Test
    fun moveTargetStaysAmongTheSameKind() {
        val favs = listOf(stopFav("a"), routeFav("401"), stopFav("b"), routeFav("9"), stopFav("c"))
        // a stop moves past the route between two stops, onto the neighbouring stop's index
        assertEquals(0 to 2, homeMoveTarget(favs, "a", 1))
        assertEquals(2 to 0, homeMoveTarget(favs, "b", -1))
        assertEquals(2 to 4, homeMoveTarget(favs, "b", 1))
        assertEquals(3 to 1, homeMoveTarget(favs, "route:9", -1))
        assertNull(homeMoveTarget(favs, "a", -1))
        assertNull(homeMoveTarget(favs, "c", 1))
        assertNull(homeMoveTarget(favs, "route:9", 1))
        assertNull(homeMoveTarget(favs, "zzz", 1))
        assertNull(homeMoveTarget(favs, "a", 0))
    }

    @Test
    fun movingByTheTargetKeepsTheOtherKindsInPlace() {
        val favs = listOf(stopFav("a"), routeFav("401"), stopFav("b"))
        val (from, to) = homeMoveTarget(favs, "a", 1)!!
        val moved = favs.toMutableList().also { it.add(to, it.removeAt(from)) }
        assertEquals(listOf("route:401", "b", "a"), moved.map { it.id })
        // the stops swapped, the route kept its place among them only relative to the swap
        assertEquals(listOf("b", "a"), moved.filter { it.kind == FavoriteKind.Stop }.map { it.id })
    }

    @Test
    fun dragSwapsOnlyPastHalfOfTheNeighbour() {
        // 200 px neighbours: nothing up to 100 px, then one place and the offset keeps what is left
        assertEquals(HomeDragStep(0, 90f), homeDragStep(90f, 200, 200))
        assertEquals(HomeDragStep(1, -90f), homeDragStep(110f, 200, 200))
        assertEquals(HomeDragStep(0, -100f), homeDragStep(-100f, 200, 200))
        assertEquals(HomeDragStep(-1, 90f), homeDragStep(-110f, 200, 200))
    }

    @Test
    fun dragAtTheEndsOrWithoutKnownSizesDoesNotSwap() {
        assertEquals(HomeDragStep(0, 500f), homeDragStep(500f, 200, null))
        assertEquals(HomeDragStep(0, -500f), homeDragStep(-500f, null, 200))
        assertEquals(HomeDragStep(0, 300f), homeDragStep(300f, 200, 0))
        assertEquals(HomeDragStep(0, 0f), homeDragStep(0f, 200, 200))
    }

    @Test
    fun autoScrollIsZeroClearOfTheEdges() {
        // viewport 0..1000, 100 px edge zones: a 200 px row between 100 and 700 does not scroll
        assertEquals(0f, homeDragAutoScroll(100f, 200, 0, 1000, 100f, 20f))
        assertEquals(0f, homeDragAutoScroll(700f, 200, 0, 1000, 100f, 20f))
    }

    @Test
    fun autoScrollGrowsTowardsTheStartAndTheEnd() {
        assertEquals(-10f, homeDragAutoScroll(50f, 200, 0, 1000, 100f, 20f))
        assertEquals(10f, homeDragAutoScroll(750f, 200, 0, 1000, 100f, 20f))
    }

    @Test
    fun autoScrollIsClampedPastTheViewport() {
        assertEquals(-20f, homeDragAutoScroll(0f, 200, 0, 1000, 100f, 20f))
        assertEquals(-20f, homeDragAutoScroll(-300f, 200, 0, 1000, 100f, 20f))
        assertEquals(20f, homeDragAutoScroll(900f, 200, 0, 1000, 100f, 20f))
        assertEquals(20f, homeDragAutoScroll(1400f, 200, 0, 1000, 100f, 20f))
    }

    @Test
    fun autoScrollWithoutAnEdgeZoneOrStepStaysStill() {
        assertEquals(0f, homeDragAutoScroll(-50f, 200, 0, 1000, 0f, 20f))
        assertEquals(0f, homeDragAutoScroll(900f, 200, 0, 1000, 100f, 0f))
    }

    @Test
    fun autoScrollInAViewportWithTheRowFillingBothZonesCancelsOut() {
        assertEquals(0f, homeDragAutoScroll(0f, 300, 0, 300, 100f, 20f))
    }
}
