package net.hanggok.dgbus.store

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.flow.MutableStateFlow
import net.hanggok.dgbus.Region
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RideControllerTest {
    private val lat0 = 35.8
    private val lng = 128.6
    private val perM = 1.0 / 111_195.0

    private val stops = (1..6).map { RouteStopUi("S$it", "정류장$it", it, lat0 + it * 0.003, lng) }
    private var busLat = lat0 + 0.0
    private var busSeq = 1
    private var busKind = SeqKind.At
    private var busPrecise = true
    private val route = MutableStateFlow(RouteUiState(routeId = "r", routeNo = "401", stops = mapOf("0" to stops)))
    private val layers = MutableStateFlow(MapLayers())
    private val now0 = 1_000_000L
    private var clock = now0
    private val nc = NoticeCenter { clock }
    private val settings = MapSettings()
    private var fresh = true

    private fun bus(id: String = "b1", lat: Double = busLat) = VehicleUi(
        id = id, plate = "1234", routeId = "r", routeNo = "401", routeTCd = null, dirLabel = null, region = Region.Daegu,
        express = false, lowFloor = null, model = null, modelYear = null, lat = lat, lng = lng, heading = null,
        basis = if (busPrecise) PositionBasis.Precise else PositionBasis.StopLevel, speedKmh = 0.0, distM = null,
        approaching = null, inRadius = null, moveDir = "0", seq = busSeq, seqKind = busKind,
    )

    private fun setBus(vararg b: VehicleUi) {
        route.value = route.value.copy(vehicles = b.toList())
    }

    private fun ctl() = RideController(route, settings, layers, nc, { _, _ -> fresh })

    /** Bus and rider move together for [sec] seconds, [m] meters in total. */
    private fun ride(c: RideController, sec: Int, m: Double, accM: Double? = 5.0) {
        val startLat = busLat
        for (s in 0..sec step 5) {
            busLat = startLat + m * perM * s / sec
            setBus(bus())
            c.onFix(busLat, lng, accM, clock + s * 1000L)
        }
        clock += sec * 1000L
    }

    private fun startPick(c: RideController) {
        ride(c, 65, 200.0)
        assertEquals(RidePhase.Prompt, c.state.value.phase)
        c.accept()
    }

    @Test
    fun detectionNeedsSixtySecondsAndMovement() {
        val c = ctl()
        ride(c, 55, 200.0)
        assertEquals(RidePhase.Idle, c.state.value.phase)
        ride(c, 10, 20.0)
        assertEquals(RidePhase.Prompt, c.state.value.phase)
        val st = c.state.value
        assertEquals("b1", st.vehicleId)
        assertEquals("401", st.routeNo)
        val n = nc.current.value!!
        assertEquals(NoticeKind.Prompt, n.kind)
        assertEquals("401 · 1234 에 타셨나요?", n.text)
        assertEquals("1분째 이 버스와 같이 움직이고 있어요", n.sub)
        assertEquals(listOf("네, 내릴 곳 고르기", "아니요"), n.actions)
    }

    @Test
    fun standingStillIsNotARide() {
        val c = ctl()
        ride(c, 120, 100.0)
        assertEquals(RidePhase.Idle, c.state.value.phase)
    }

    @Test
    fun distanceGate() {
        val c = ctl()
        setBus(bus())
        // 60 m away with good accuracy: allowance is 30 + 5, no ride
        for (s in 0..120 step 5) {
            busLat = lat0 + s * 2.0 * perM
            setBus(bus())
            c.onFix(busLat + 60 * perM, lng, 5.0, clock + s * 1000L)
        }
        assertEquals(RidePhase.Idle, c.state.value.phase)
    }

    @Test
    fun accuracyWidensAllowanceUpTo30() {
        val c = ctl()
        for (s in 0..120 step 5) {
            busLat = lat0 + s * 2.0 * perM
            setBus(bus())
            c.onFix(busLat + 55 * perM, lng, 80.0, clock + s * 1000L) // 30 + min(30, 80) = 60 >= 55
        }
        assertEquals(RidePhase.Prompt, c.state.value.phase)
    }

    @Test
    fun staleGpsNeverCounts() {
        fresh = false
        val c = ctl()
        ride(c, 120, 300.0)
        assertEquals(RidePhase.Idle, c.state.value.phase)
    }

    @Test
    fun stopLevelVehicleIsIgnored() {
        busPrecise = false
        val c = ctl()
        ride(c, 120, 300.0)
        assertEquals(RidePhase.Idle, c.state.value.phase)
    }

    @Test
    fun shortGapKeepsCandidateLongGapDropsIt() {
        val c = ctl()
        ride(c, 40, 100.0)
        // 5 s out of range, then back (grace is 8 s)
        c.onFix(busLat + 500 * perM, lng, 5.0, clock + 5_000)
        clock += 5_000
        ride(c, 25, 150.0)
        assertEquals(RidePhase.Prompt, c.state.value.phase)

        val d = ctl()
        val t = clock
        for (s in 0..40 step 5) { busLat += 10 * perM; setBus(bus()); d.onFix(busLat, lng, 5.0, t + s * 1000L) }
        d.onFix(busLat + 500 * perM, lng, 5.0, t + 45_000)
        d.onFix(busLat + 500 * perM, lng, 5.0, t + 55_000) // away > 8 s, candidate dropped on the next sighting
        for (s in 60..120 step 5) { busLat += 10 * perM; setBus(bus()); d.onFix(busLat, lng, 5.0, t + s * 1000L) }
        assertEquals(RidePhase.Idle, d.state.value.phase)
    }

    @Test
    fun detectLayerOffDisables() {
        layers.value = MapLayers(detect = false)
        val c = ctl()
        ride(c, 120, 300.0)
        assertEquals(RidePhase.Idle, c.state.value.phase)
    }

    @Test
    fun dismissRemembersVehicle() {
        val c = ctl()
        ride(c, 65, 200.0)
        c.dismiss()
        assertEquals(RidePhase.Idle, c.state.value.phase)
        assertNull(nc.current.value)
        ride(c, 130, 400.0)
        assertEquals(RidePhase.Idle, c.state.value.phase)
    }

    @Test
    fun followedVehicleOnlyWhenSet() {
        route.value = route.value.copy(followedId = "other")
        val c = ctl()
        ride(c, 120, 300.0)
        assertEquals(RidePhase.Idle, c.state.value.phase)
    }

    @Test
    fun pickConfirmRecentsAndPersistence() {
        val c = ctl()
        startPick(c)
        assertEquals(RidePhase.Pick, c.state.value.phase)
        assertEquals(6, c.state.value.stops.size)
        c.pick("S4")
        assertEquals("정류장4", c.state.value.targetName)
        assertEquals(3, c.state.value.stopsLeft)
        c.confirm()
        val st = c.state.value
        assertEquals(RidePhase.Riding, st.phase)
        assertEquals(listOf(StopRef("S4", "정류장4")), st.recents)
        assertEquals("탑승 모드 시작 · 정류장4 전에 알려드려요", nc.current.value?.text)
        // a new controller reads them back
        assertEquals(listOf(StopRef("S4", "정류장4")), ctl().state.value.recents)
    }

    @Test
    fun recentsKeepFiveDeduped() {
        val c = ctl()
        for (id in listOf("S2", "S3", "S4", "S5", "S6", "S2", "S3")) {
            busSeq = 1
            busKind = SeqKind.At
            val k = ctl()
            startPick(k)
            k.pick(id)
            k.confirm()
        }
        val r = ctl().state.value.recents
        assertEquals(5, r.size)
        assertEquals("S3", r[0].bsId)
        assertEquals("S2", r[1].bsId)
        assertEquals(r.map { it.bsId }.toSet().size, r.size)
        assertTrue(c.state.value.recents.isEmpty())
    }

    @Test
    fun passedStopCannotBePicked() {
        val c = ctl()
        busSeq = 3
        busKind = SeqKind.At
        startPick(c)
        assertEquals(3, c.state.value.nextIndex)
        c.pick("S2")
        assertNull(c.state.value.targetBsId)
        c.pick("S3")
        assertNull(c.state.value.targetBsId)
        c.pick("S4")
        assertEquals("S4", c.state.value.targetBsId)
    }

    @Test
    fun alertFiresOnceAtOneStopLeft() {
        val c = ctl()
        startPick(c)
        c.pick("S4")
        c.confirm()
        assertFalse(c.state.value.alerted)
        // bus at stop 2 (index 1): next index 2, target index 3, left 2
        busSeq = 2; busKind = SeqKind.At
        setBus(bus(lat = busLat)); c.tick(clock + 1000)
        assertEquals(2, c.state.value.stopsLeft)
        assertFalse(c.state.value.alerted)
        assertTrue(nc.current.value?.kind != NoticeKind.Alert)
        // bus at stop 3 (index 2): left 1
        busSeq = 3
        setBus(bus(lat = busLat)); c.tick(clock + 2000)
        val st = c.state.value
        assertEquals(1, st.stopsLeft)
        assertTrue(st.alerted)
        assertTrue(st.vibrate)
        val n = nc.current.value!!
        assertEquals(NoticeKind.Alert, n.kind)
        assertEquals("다음 정류장에서 내리세요", n.text)
        assertTrue(n.sub!!.startsWith("정류장4 · 약 "))
        assertTrue(n.sub!!.endsWith(" · 진동 ✓"))
        // clearing the alert and ticking again does not re-fire the haptic flag path
        nc.clear("ride-alert")
        busSeq = 3
        c.state.value.let { assertTrue(it.alerted) }
    }

    @Test
    fun alertOffSetting() {
        layers.value = MapLayers(rideAlert = false)
        val c = ctl()
        startPick(c)
        c.pick("S3")
        c.confirm()
        assertEquals("탑승 모드 시작 · 하차 알림은 꺼져 있어요", nc.current.value?.text)
        busSeq = 2
        setBus(bus()); c.tick(clock + 1000)
        assertFalse(c.state.value.alerted)
    }

    @Test
    fun alertBeforeStopWhenBusRunsTowardIt() {
        val c = ctl()
        startPick(c)
        c.pick("S3")
        c.confirm()
        // heading to stop index 2 (seq 3) = position 1.5, next index 2, target 2, left 1
        busSeq = 3; busKind = SeqKind.Next
        setBus(bus()); c.tick(clock + 1000)
        assertEquals(1, c.state.value.stopsLeft)
        assertTrue(c.state.value.alerted)
    }

    @Test
    fun autoEndOnArrival() {
        val c = ctl()
        startPick(c)
        c.pick("S3")
        c.confirm()
        busSeq = 3; busKind = SeqKind.At
        setBus(bus()); c.tick(clock + 1000)
        assertEquals(RidePhase.Idle, c.state.value.phase)
        assertEquals("정류장3 도착 · 탑승을 종료했어요", nc.current.value?.text)
        assertEquals(NoticeKind.Toast, nc.current.value?.kind)
        assertFalse(nc.riding)
    }

    @Test
    fun autoEndWhenFarFromBusFor30s() {
        val c = ctl()
        startPick(c)
        c.pick("S5")
        c.confirm()
        val t = clock
        val me = busLat + 400 * perM
        c.onFix(me, lng, 5.0, t)
        c.onFix(me, lng, 5.0, t + 20_000)
        c.onFix(me, lng, 5.0, t + 30_000)
        assertEquals(RidePhase.Riding, c.state.value.phase)
        c.onFix(me, lng, 5.0, t + 31_000)
        assertEquals(RidePhase.Idle, c.state.value.phase)
        assertEquals("버스와 멀어져서 탑승을 종료했어요", nc.current.value?.text)
    }

    @Test
    fun comingBackResetsAwayTimer() {
        val c = ctl()
        startPick(c)
        c.pick("S5")
        c.confirm()
        val t = clock
        c.onFix(busLat + 400 * perM, lng, 5.0, t)
        c.onFix(busLat + 400 * perM, lng, 5.0, t + 20_000)
        c.onFix(busLat, lng, 5.0, t + 25_000)
        c.onFix(busLat + 400 * perM, lng, 5.0, t + 40_000)
        c.onFix(busLat + 400 * perM, lng, 5.0, t + 60_000)
        assertEquals(RidePhase.Riding, c.state.value.phase)
    }

    @Test
    fun changeTargetAndEnd() {
        val c = ctl()
        startPick(c)
        assertTrue(nc.riding)
        c.pick("S4")
        c.confirm()
        c.changeTarget()
        assertEquals(RidePhase.Pick, c.state.value.phase)
        c.pick("S5")
        c.confirm()
        assertEquals("S5", c.state.value.targetBsId)
        c.end("탑승을 종료했어요")
        assertEquals(RidePhase.Idle, c.state.value.phase)
        assertEquals("탑승을 종료했어요", nc.current.value?.text)
        assertFalse(nc.riding)
    }

    @Test
    fun cancelInPickPhaseWithoutMessage() {
        val c = ctl()
        startPick(c)
        nc.clear("toast")
        c.end("")
        assertEquals(RidePhase.Idle, c.state.value.phase)
        assertNull(nc.current.value)
    }

    @Test
    fun acceptWithoutStopsToasts() {
        val c = ctl()
        ride(c, 65, 200.0)
        route.value = route.value.copy(stops = emptyMap())
        c.accept()
        assertEquals(RidePhase.Idle, c.state.value.phase)
        assertEquals("노선 정보를 불러온 뒤에 탑승 모드를 쓸 수 있어요", nc.current.value?.text)
    }
}
