package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.nav.Dest
import net.hanggok.dgbus.android.nav.NavState
import net.hanggok.dgbus.android.screens.route.REFOLLOW_MS
import net.hanggok.dgbus.android.screens.route.refollowOffered
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraFocusTest {
    // ---- focus zoom: in only ----

    @Test
    fun focusZoomOnlyZoomsIn() {
        assertEquals(16.0, focusZoom(13.0, 16.0, keepZoom = false), 0.0)
        assertEquals(18.5, focusZoom(18.5, 16.0, keepZoom = false), 0.0)
        assertEquals(17.0, focusZoom(14.0, FocusZooms.CATALOG_STOP, keepZoom = false), 0.0)
    }

    @Test
    fun keepZoomKeepsTheCurrentZoomEvenWhenFarOut() {
        assertEquals(12.0, focusZoom(12.0, 16.0, keepZoom = true), 0.0)
        assertEquals(19.0, focusZoom(19.0, 16.0, keepZoom = true), 0.0)
    }

    @Test
    fun startZoomByPositionSource() {
        assertEquals(15.0, startZoomOf("gps"), 0.0)
        assertEquals(13.0, startZoomOf("ip"), 0.0)
        assertEquals(13.0, startZoomOf(null), 0.0)
        // The IP start never zooms the default 13 out and a GPS start zooms in to 15.
        assertEquals(13.0, focusZoom(13.0, startZoomOf("ip"), false), 0.0)
        assertEquals(15.0, focusZoom(13.0, startZoomOf("gps"), false), 0.0)
    }

    @Test
    fun sceneFocusStoresTheZoomRule() {
        val scene = MapScene()
        scene.focus(35.0, 128.0)
        assertEquals(16.0, scene.centerMinZoom, 0.0)
        assertFalse(scene.centerKeepZoom)
        assertNull(scene.centerAnimMs)
        scene.focus(35.1, 128.1, minZoom = FocusZooms.CATALOG_STOP)
        assertEquals(17.0, scene.centerMinZoom, 0.0)
        scene.focus(35.2, 128.2, keepZoom = true, animMs = ME_PAN_MS)
        assertTrue(scene.centerKeepZoom)
        assertEquals(500L, scene.centerAnimMs)
        assertEquals(3, scene.recenterRequest)
        assertEquals(LatLngD(35.2, 128.2), scene.center)
    }

    // ---- follow start: jump when the followed bus changes or the released camera resumes ----

    @Test
    fun followStartKicksForNoneToBusAndForAnotherBus() {
        val none = FollowKey(null, false)
        assertTrue(followKickWanted(none, FollowKey("a", true)))
        assertTrue(followKickWanted(null, FollowKey("a", true)))
        assertTrue(followKickWanted(FollowKey("a", true), FollowKey("b", true)))
    }

    @Test
    fun refollowChipKicksButDragReleaseAndSteadyFollowDoNot() {
        assertTrue(followKickWanted(FollowKey("a", false), FollowKey("a", true)))
        assertFalse(followKickWanted(FollowKey("a", true), FollowKey("a", false)))
        assertFalse(followKickWanted(FollowKey("a", true), FollowKey("a", true)))
        assertFalse(followKickWanted(FollowKey("a", true), FollowKey(null, false)))
        // A highlighted bus whose camera is not following (home selection) never kicks.
        assertFalse(followKickWanted(FollowKey(null, false), FollowKey("a", false)))
    }

    @Test
    fun kickRunsAtOnceForAParkedBusAndWaitsWhenThePositionIsMissing() {
        val kick = FollowKick("a", keepZoom = false, createdMs = 1_000)
        assertEquals(KickStep.Run, followKickStep(kick, "a", posKnown = true, nowMs = 1_000))
        assertEquals(KickStep.Wait, followKickStep(kick, "a", posKnown = false, nowMs = 5_000))
        assertEquals(KickStep.Run, followKickStep(kick, "a", posKnown = true, nowMs = 5_000))
    }

    @Test
    fun kickIsDroppedAfterTenSecondsOrWhenTheFollowMovedOn() {
        val kick = FollowKick("a", keepZoom = true, createdMs = 0)
        assertEquals(KickStep.Wait, followKickStep(kick, "a", false, FOLLOW_KICK_WAIT_MS))
        assertEquals(KickStep.None, followKickStep(kick, "a", false, FOLLOW_KICK_WAIT_MS + 1))
        assertEquals(KickStep.None, followKickStep(kick, "a", true, FOLLOW_KICK_WAIT_MS + 1))
        assertEquals(KickStep.None, followKickStep(kick, "b", true, 100))
        assertEquals(KickStep.None, followKickStep(kick, null, true, 100))
        assertEquals(KickStep.None, followKickStep(null, "a", true, 100))
    }

    // ---- drag releases, pinch does not ----

    @Test
    fun aPanBeyondTheThresholdReleases() {
        assertTrue(shouldReleaseFollow(multiTouch = false, zoomDelta = 0.0, movedDp = 40.0))
        assertTrue(shouldReleaseFollow(multiTouch = false, zoomDelta = 0.005, movedDp = DRAG_RELEASE_DP))
    }

    @Test
    fun jitterBelowTheThresholdDoesNotRelease() {
        assertFalse(shouldReleaseFollow(multiTouch = false, zoomDelta = 0.0, movedDp = 2.0))
    }

    @Test
    fun aPinchNeverReleases() {
        assertFalse(shouldReleaseFollow(multiTouch = true, zoomDelta = 0.0, movedDp = 80.0))
        assertFalse(shouldReleaseFollow(multiTouch = false, zoomDelta = 0.4, movedDp = 80.0))
        assertFalse(shouldReleaseFollow(multiTouch = false, zoomDelta = -0.4, movedDp = 80.0))
    }

    // ---- resume chip: 30 s ----

    @Test
    fun refollowChipExpiresAfterThirtySeconds() {
        assertEquals(30_000L, REFOLLOW_MS)
        assertTrue(refollowOffered("a", cameraFollowing = false, releasedAtMs = 0, nowMs = REFOLLOW_MS))
        assertFalse(refollowOffered("a", cameraFollowing = false, releasedAtMs = 0, nowMs = REFOLLOW_MS + 1))
        assertFalse(refollowOffered("a", cameraFollowing = true, releasedAtMs = null, nowMs = 1))
    }

    // ---- route opened from a bus ----

    @Test
    fun followVehicleIdIsNotPartOfTheSavedDestination() {
        val d = Dest.Route("r1", "401", followVehicleId = "v9")
        assertEquals("route-no:r1:401", d.encode())
        assertEquals(Dest.Route("r1", "401"), Dest.decode(d.encode()))
        assertEquals(Dest.Route("r1"), Dest.Route("r1", null, null))
        assertEquals(NavState(listOf(Dest.Route("r1", "401"))).encode(), NavState(listOf(d)).encode())
    }
}
