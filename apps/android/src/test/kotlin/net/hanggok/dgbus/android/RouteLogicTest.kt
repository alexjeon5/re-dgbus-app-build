package net.hanggok.dgbus.android

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.location.Fix
import net.hanggok.dgbus.android.screens.route.REFOLLOW_MS
import net.hanggok.dgbus.android.screens.route.RideMode
import net.hanggok.dgbus.android.screens.route.SNAP_HALF
import net.hanggok.dgbus.android.screens.route.SNAP_INFO
import net.hanggok.dgbus.android.screens.route.activeDir
import net.hanggok.dgbus.android.screens.route.activeStops
import net.hanggok.dgbus.android.screens.route.autoScrollIndex
import net.hanggok.dgbus.android.screens.route.branchChips
import net.hanggok.dgbus.android.screens.route.buildRouteScene
import net.hanggok.dgbus.android.screens.route.desiredSnap
import net.hanggok.dgbus.android.screens.route.favoriteRouteTCd
import net.hanggok.dgbus.android.screens.route.modelText
import net.hanggok.dgbus.android.screens.route.refollowOffered
import net.hanggok.dgbus.android.screens.route.routeBanner
import net.hanggok.dgbus.android.screens.route.routeRowKeys
import net.hanggok.dgbus.android.screens.route.toggleFollowId
import net.hanggok.dgbus.android.screens.route.trackSlots
import net.hanggok.dgbus.store.BranchUi
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.MapLayers
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RouteListRowUi
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.RouteUiState
import net.hanggok.dgbus.store.SeqKind
import net.hanggok.dgbus.store.VehicleUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteLogicTest {
    private fun stop(seq: Int, bsId: String? = "bs-$seq", name: String = "정류장 $seq") =
        RouteStopUi(bsId = bsId, name = name, seq = seq, lat = 35.87 + seq * 0.002, lng = 128.60)

    private fun vehicle(
        id: String,
        moveDir: String? = "0",
        seq: Int? = null,
        seqKind: SeqKind? = null,
        model: String? = null,
        modelYear: Int? = null,
    ) = VehicleUi(
        id = id, plate = "70$id", routeId = "649", routeNo = "649", routeTCd = "3", dirLabel = null,
        region = Region.Daegu, express = false, lowFloor = true, model = model, modelYear = modelYear,
        lat = 35.87, lng = 128.60, heading = null, basis = PositionBasis.Precise, speedKmh = null,
        distM = null, approaching = null, inRadius = null, moveDir = moveDir, seq = seq, seqKind = seqKind,
    )

    private fun stopRow(seq: Int, passed: Boolean = false, nearMe: Boolean = false, bsId: String? = "bs-$seq") =
        RouteListRowUi.Stop(stop(seq, bsId), passed = passed, nearMe = nearMe, rideTarget = false, distText = null)

    private fun busRow(id: String, followed: Boolean = false, passedBehind: Boolean = false) =
        RouteListRowUi.Bus(vehicle(id), followed = followed, passedBehind = passedBehind, meta = emptyList(), toMeText = null)

    private fun branch(routeId: String, routeTCd: String? = null, label: String = "") =
        BranchUi(routeId = routeId, mode = LiveMode.Precise, message = "", routeTCd = routeTCd, label = label)

    private fun scene(state: RouteUiState, followCamera: Boolean = true, me: Fix? = null) = buildRouteScene(
        state = state, layers = MapLayers(), me = me, rideTargetBsId = null, fitRequest = 3,
        followCamera = followCamera, insets = MapInsetsPx.Zero, onVehicleTap = {}, onStopTap = {}, onUserMove = {},
    )

    @Test
    fun toggleFollowClearsWhenTappedAgain() {
        assertNull(toggleFollowId("a", "a"))
        assertEquals("b", toggleFollowId("a", "b"))
        assertEquals("a", toggleFollowId(null, "a"))
    }

    @Test
    fun rowKeysAreUniqueAndKeepStopKeysWhenBusesMove() {
        val before = listOf(stopRow(1), busRow("x"), stopRow(2))
        val after = listOf(busRow("x"), stopRow(1), stopRow(2))
        val kb = routeRowKeys(before)
        val ka = routeRowKeys(after)
        assertEquals(kb.size, kb.toSet().size)
        assertEquals(kb[0], ka[1])
        assertEquals(kb[2], ka[2])
        assertEquals(kb[1], ka[0])
    }

    @Test
    fun repeatedStopsOfForkBranchesGetDistinctKeys() {
        val rows = listOf(stopRow(5), stopRow(5), stopRow(7, bsId = null), stopRow(7, bsId = null))
        val keys = routeRowKeys(rows)
        assertEquals(4, keys.toSet().size)
    }

    @Test
    fun autoScrollPrefersFollowedBusThenNearMeThenFirstBusThenTop() {
        val withFollowed = listOf(stopRow(1), stopRow(2, nearMe = true), stopRow(3), busRow("a", followed = true), stopRow(4))
        assertEquals(2, autoScrollIndex(withFollowed))
        val nearOnly = listOf(stopRow(1), stopRow(2), stopRow(3, nearMe = true), stopRow(4))
        assertEquals(1, autoScrollIndex(nearOnly))
        val busOnly = listOf(stopRow(1), stopRow(2), busRow("a"), stopRow(3))
        assertEquals(1, autoScrollIndex(busOnly))
        assertEquals(0, autoScrollIndex(listOf(stopRow(1), stopRow(2))))
        assertEquals(0, autoScrollIndex(emptyList()))
    }

    @Test
    fun trackSlotsDimTheSegmentsLeavingPassedRows() {
        val rows = listOf(stopRow(1, passed = true), busRow("a", passedBehind = true), stopRow(2), stopRow(3))
        val s = trackSlots(rows)
        assertTrue(s[0].first && !s[0].abovePassed && s[0].belowPassed)
        assertTrue(s[1].abovePassed && s[1].belowPassed)
        assertTrue(s[2].abovePassed && !s[2].belowPassed)
        assertTrue(s[3].last && !s[3].abovePassed)
    }

    @Test
    fun activeDirFallsBackToFirstDirectionWithStops() {
        val base = RouteUiState(routeId = "r", stops = mapOf("1" to listOf(stop(1)), "0" to emptyList()))
        assertEquals("1", activeDir(base))
        assertEquals("0", activeDir(base.copy(dir = "0")))
        assertNull(activeDir(RouteUiState(routeId = "r")))
    }

    @Test
    fun sceneCarriesStoreValuesUnconverted() {
        val v = vehicle("a")
        val state = RouteUiState(
            routeId = "r", routeNo = "840", region = Region.Gyeongsan, express = false,
            vehicles = listOf(v), followedId = "a", dir = "1",
            stops = mapOf("0" to listOf(stop(1)), "1" to listOf(stop(3), stop(2))),
        )
        val l = scene(state, me = Fix(35.8, 128.5, 12.0, 0L))
        assertEquals(listOf(v), l.vehicles)
        assertEquals(listOf(2, 3), l.routeStops.map { it.seq })
        assertEquals("1", l.activeDir)
        assertEquals("840", l.routeNo)
        assertEquals(Region.Gyeongsan, l.region)
        assertTrue(l.routeOpen)
        assertEquals(3, l.fitRouteRequest)
        assertEquals(LatLngD(35.8, 128.5), l.me)
        assertEquals(12.0, l.meAccM!!, 0.0)
        assertTrue(l.followCamera)
        assertEquals(activeStops(state), l.routeStops)
    }

    @Test
    fun followCameraNeedsAFollowedVehicleAndNotAReleasedCamera() {
        val state = RouteUiState(routeId = "r", vehicles = listOf(vehicle("a")))
        assertFalse(scene(state).followCamera)
        assertFalse(scene(state.copy(followedId = "a"), followCamera = false).followCamera)
        assertTrue(scene(state.copy(followedId = "a")).followCamera)
    }

    @Test
    fun refollowChipLivesThirtySecondsAfterTheDrag() {
        assertTrue(refollowOffered("a", false, 1_000L, 1_000L + REFOLLOW_MS))
        assertFalse(refollowOffered("a", false, 1_000L, 1_001L + REFOLLOW_MS))
        assertFalse(refollowOffered("a", true, 1_000L, 2_000L))
        assertFalse(refollowOffered(null, false, 1_000L, 2_000L))
        assertFalse(refollowOffered("a", false, null, 2_000L))
    }

    @Test
    fun branchChipsStartWithAllAndFollowTheSelectedBranch() {
        val b = listOf(branch("1", label = "덕곡방면"), branch("2"), branch("3", label = "상행"))
        val state = RouteUiState(routeId = "1,2,3", routeNo = "649", branches = b)
        val all = branchChips(state)
        assertEquals(listOf("전체 노선", "덕곡방면", "649", "상행"), all.map { it.label })
        assertTrue(all[0].selected)
        val picked = branchChips(state.copy(branchAll = false, listBranchId = "3"))
        assertEquals(listOf(false, false, false, true), picked.map { it.selected })
        assertEquals(listOf(null, "1", "2", "3"), picked.map { it.routeId })
        assertTrue(branchChips(state.copy(branches = b.take(1))).isEmpty())
    }

    @Test
    fun bannerOnlyForDegradedModesWithMessage() {
        assertNull(routeBanner(LiveMode.Precise, "x"))
        assertNull(routeBanner(LiveMode.Error, ""))
        assertEquals("연결 오류", routeBanner(LiveMode.Error, "연결 오류"))
        assertEquals("조회 중", routeBanner(LiveMode.Starting, "조회 중"))
    }

    @Test
    fun sheetJumpsOnlyForRideAndFollow() {
        assertEquals(SNAP_HALF, desiredSnap(RideMode.Pick, false))
        assertEquals(SNAP_INFO, desiredSnap(RideMode.Riding, true))
        assertEquals(SNAP_INFO, desiredSnap(RideMode.None, true))
        assertNull(desiredSnap(RideMode.None, false))
        assertNull(desiredSnap(RideMode.Prompt, false))
    }

    @Test
    fun favouriteTypeComesFromTheSelectedOrFirstKnownBranch() {
        val b = listOf(branch("1"), branch("2", routeTCd = "G"))
        assertEquals("G", favoriteRouteTCd(RouteUiState(routeId = "1,2", branches = b)))
        assertEquals("3", favoriteRouteTCd(RouteUiState(routeId = "1,2", branches = b, routeTCd = "3")))
        assertEquals("", favoriteRouteTCd(RouteUiState(routeId = "1")))
    }

    @Test
    fun modelTextJoinsYearAndModelOrStaysEmpty() {
        assertEquals("24년식 · 일렉시티", modelText(vehicle("a", model = "일렉시티", modelYear = 2024)))
        assertEquals("09년식", modelText(vehicle("a", modelYear = 2009)))
        assertEquals("", modelText(vehicle("a")))
        assertEquals("", modelText(vehicle("a", modelYear = 12)))
    }
}
