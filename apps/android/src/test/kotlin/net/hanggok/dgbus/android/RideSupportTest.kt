package net.hanggok.dgbus.android

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.ride.RIDE_VIBRATE_TIMINGS
import net.hanggok.dgbus.android.ride.needsNotificationPermission
import net.hanggok.dgbus.android.ride.rideAlertSub
import net.hanggok.dgbus.android.ride.rideConfirmLabel
import net.hanggok.dgbus.android.ride.rideLeftText
import net.hanggok.dgbus.android.ride.ridePickStops
import net.hanggok.dgbus.android.ride.rideRecentChips
import net.hanggok.dgbus.android.ride.rideTrackIndices
import net.hanggok.dgbus.android.ride.shouldNotifyRide
import net.hanggok.dgbus.android.screens.ride.rideBusLine
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RidePhase
import net.hanggok.dgbus.store.RideUiState
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.StopRef
import net.hanggok.dgbus.store.VehicleUi
import net.hanggok.dgbus.android.ride.RideProgress
import net.hanggok.dgbus.android.ride.rideProgress
import net.hanggok.dgbus.android.ride.rideAlertFires
import net.hanggok.dgbus.android.ride.rideSessionEnded
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideSupportTest {
    private fun stops(n: Int) = (0 until n).map { RouteStopUi("bs$it", "정류장$it", it, 35.0 + it * 0.001, 128.0) }

    private fun ride(
        phase: RidePhase = RidePhase.Riding,
        next: Int = 3,
        target: Int? = 8,
        n: Int = 12,
        alerted: Boolean = false,
        vibrate: Boolean = false,
        recents: List<StopRef> = emptyList(),
    ): RideUiState {
        val st = stops(n)
        return RideUiState(
            phase = phase, vehicleId = "v", routeNo = "급행1", stops = st, nextIndex = next,
            targetBsId = target?.let { st[it].bsId }, targetName = target?.let { st[it].name },
            alerted = alerted, vibrate = vibrate, recents = recents, vehicleLabel = "1234",
        )
    }

    private fun bus(speed: Double?, basis: PositionBasis = PositionBasis.Precise) = VehicleUi(
        id = "v", plate = "1234", routeId = "r", routeNo = "n", routeTCd = null, dirLabel = null, region = Region.Daegu,
        express = false, lowFloor = null, model = null, modelYear = null, lat = 1.0, lng = 1.0, heading = null,
        basis = basis, speedKmh = speed, distM = null, approaching = null, inRadius = null,
    )

    @Test
    fun vibrationPatternIsTheWebOne() {
        assertArrayEquals(longArrayOf(0, 200, 100, 200), RIDE_VIBRATE_TIMINGS)
    }

    @Test
    fun pickListStartsAtTheNextStop() {
        val s = ride(phase = RidePhase.Pick, next = 4, target = null, n = 7)
        assertEquals(listOf(4, 5, 6), ridePickStops(s).map { it.first })
    }

    @Test
    fun recentChipsKeepOnlyStopsNotYetPassed() {
        val s = ride(phase = RidePhase.Pick, next = 4, target = null, n = 8, recents = listOf(StopRef("bs2", "a"), StopRef("bs6", "b"), StopRef("zz", "c")))
        assertEquals(listOf("bs6"), rideRecentChips(s).map { it.bsId })
    }

    @Test
    fun confirmLabelNamesTheChosenStop() {
        assertEquals("내릴 정류장을 골라 주세요", rideConfirmLabel(ride(phase = RidePhase.Pick, target = null)))
        assertEquals("정류장8에서 내리기", rideConfirmLabel(ride(phase = RidePhase.Pick, target = 8)))
    }

    @Test
    fun leftTextSaysNextStopAtOne() {
        assertEquals("", rideLeftText(null))
        assertEquals("다음 정류장", rideLeftText(1))
        assertEquals("다음 정류장", rideLeftText(0))
        assertEquals("5정거장", rideLeftText(5))
    }

    @Test
    fun trackShowsAtMostFiveDotsEndingAtTheTarget() {
        assertEquals(listOf(4, 5, 6, 7, 8), rideTrackIndices(ride(next = 3, target = 8)))
        assertEquals(listOf(2, 3, 4), rideTrackIndices(ride(next = 3, target = 4)))
        assertEquals(listOf(3), rideTrackIndices(ride(next = 4, target = 3)))
        assertTrue(rideTrackIndices(ride(target = null)).isEmpty())
    }

    @Test
    fun backgroundNotificationOnlyWhenAlertedVibratingAndNotInForeground() {
        val alert = ride(alerted = true, vibrate = true)
        assertTrue(shouldNotifyRide(alert, foreground = false))
        assertFalse(shouldNotifyRide(alert, foreground = true))
        assertFalse(shouldNotifyRide(ride(alerted = true, vibrate = false), foreground = false))
        assertFalse(shouldNotifyRide(alert.copy(phase = RidePhase.Pick), foreground = false))
        assertEquals("정류장8", rideAlertSub(alert))
        assertNull(rideAlertSub(ride(target = null)))
    }

    @Test
    fun notificationPermissionAsksOnlyFromAndroid13() {
        assertTrue(needsNotificationPermission(33, granted = false))
        assertFalse(needsNotificationPermission(33, granted = true))
        assertFalse(needsNotificationPermission(32, granted = false))
    }

    @Test
    fun busLineJoinsPlateAndSpeedForPreciseFixesOnly() {
        val s = ride()
        assertEquals("1234 · 31km/h", rideBusLine(s, bus(31.4)))
        assertEquals("1234 · 정차 중", rideBusLine(s, bus(0.0)))
        assertEquals("1234", rideBusLine(s, bus(20.0, PositionBasis.StopLevel)))
        assertEquals("1234", rideBusLine(s, null))
    }

    @Test
    fun progressNotificationNamesTheTargetAndTheDistance() {
        val s = ride(next = 3, target = 8).copy(stopsLeft = 6, nextStopName = "정류장3")
        assertEquals(RideProgress("정류장8에서 내리기", "6정거장 · 다음 정류장3"), rideProgress(s))
        assertEquals("다음 정류장 · 다음 정류장7", rideProgress(s.copy(stopsLeft = 1, nextStopName = "정류장7")).text)
        assertEquals("6정거장", rideProgress(s.copy(nextStopName = null)).text)
    }

    @Test
    fun progressNotificationWhilePickingAsksForAStop() {
        val p = rideProgress(ride(phase = RidePhase.Pick, target = null))
        assertEquals(RideProgress("급행1 탑승 중", "내릴 정류장을 골라 주세요"), p)
    }

    @Test
    fun alertFiresOncePerTarget() {
        val quiet = ride(vibrate = false)
        val alert = ride(alerted = true, vibrate = true)
        assertTrue(rideAlertFires(null, alert))
        assertTrue(rideAlertFires(quiet, alert))
        assertFalse(rideAlertFires(alert, alert.copy(nextIndex = 8)))
        assertTrue(rideAlertFires(alert, ride(target = 10, alerted = true, vibrate = true)))
        assertFalse(rideAlertFires(quiet, alert.copy(phase = RidePhase.Pick)))
        assertFalse(rideAlertFires(null, quiet))
    }

    @Test
    fun theSessionEndsWhenTheRideIsOverOrOnlyPrompted() {
        assertFalse(rideSessionEnded(ride(phase = RidePhase.Pick)))
        assertFalse(rideSessionEnded(ride(phase = RidePhase.Riding)))
        assertTrue(rideSessionEnded(ride(phase = RidePhase.Idle)))
        assertTrue(rideSessionEnded(ride(phase = RidePhase.Prompt)))
    }
}
