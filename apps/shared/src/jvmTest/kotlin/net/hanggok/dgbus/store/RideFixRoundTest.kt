package net.hanggok.dgbus.store

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.stores.FakeLiveFeed
import net.hanggok.dgbus.stores.json
import net.hanggok.dgbus.stores.mockApi
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RideFixRoundTest {
    private val lat0 = 35.8
    private val lng = 128.6
    private val stops = (1..6).map { RouteStopUi("S$it", "정류장$it", it, lat0 + it * 0.003, lng) }
    private var busSeq = 1
    private var busKind = SeqKind.At
    private var clock = 1_000_000L
    private val route = MutableStateFlow(RouteUiState(routeId = "r", routeNo = "401", stops = mapOf("0" to stops)))
    private val layers = MutableStateFlow(MapLayers())
    private val nc = NoticeCenter { clock }

    private fun bus(gpsTm: String? = null) = VehicleUi(
        id = "b1", plate = "1234", routeId = "r", routeNo = "401", routeTCd = null, dirLabel = null, region = Region.Daegu,
        express = false, lowFloor = null, model = null, modelYear = null, lat = lat0 + busSeq * 0.003, lng = lng, heading = null,
        basis = PositionBasis.Precise, speedKmh = 0.0, distM = null, approaching = null, inRadius = null,
        moveDir = "0", seq = busSeq, seqKind = busKind, gpsTm = gpsTm,
    )

    private fun setBus() {
        route.value = route.value.copy(vehicles = listOf(bus()))
    }

    private fun ctl(prefs: MapSettings = MapSettings()) = RideController(route, prefs, layers, nc, { _, _ -> true })

    @Test
    fun startBeginsPickWithoutPrompt() {
        setBus()
        val c = ctl()
        c.start("b1")
        val st = c.state.value
        assertEquals(RidePhase.Pick, st.phase)
        assertEquals("b1", st.vehicleId)
        assertEquals("401", st.routeNo)
        assertEquals(6, st.stops.size)
        assertTrue(nc.riding)
    }

    @Test
    fun startWithoutRouteInfoToastsAndStaysIdle() {
        val c = ctl()
        c.start("b1")
        assertEquals(RidePhase.Idle, c.state.value.phase)
        assertEquals(NoticeKind.Toast, nc.current.value?.kind)
    }

    @Test
    fun startAndEndAreMirroredToRouteStore() = runTest {
        setBus()
        val store = net.hanggok.dgbus.store.RouteStore("r", FakeLiveFeed(), mockApi { json("{}") }.api, backgroundScope)
        val c = RideController(route, null, layers, nc, { _, _ -> true }, route = store)
        assertNull(store.rideVehicle.value)
        c.start("b1")
        assertEquals("b1", store.rideVehicle.value)
        c.end()
        assertNull(store.rideVehicle.value)
    }

    @Test
    fun confirmChecksTheAlertAtOnce() {
        busSeq = 3
        setBus()
        val c = ctl()
        c.start("b1")
        c.pick("S4") // the bus is at stop 3: S4 is the next stop
        c.confirm()
        val st = c.state.value
        assertEquals(RidePhase.Riding, st.phase)
        assertTrue(st.alerted)
        assertEquals("한 정거장 전에 화면 위 알림과 진동으로 알려드려요", st.note)
        assertEquals(NoticeKind.Alert, nc.current.value?.kind)
    }

    @Test
    fun confirmFarTargetDoesNotAlert() {
        setBus()
        val c = ctl()
        c.start("b1")
        c.pick("S5")
        c.confirm()
        assertFalse(c.state.value.alerted)
        assertTrue(c.state.value.note.isNotEmpty())
    }

    @Test
    fun busWithOldFixIsStillFreshUntilLost() {
        // KST 09:00:00 at epoch 0: a fix 20 s old is delayed, not lost
        assertTrue(defaultFresh(bus("085940"), 0L))
        assertFalse(defaultFresh(bus("085920"), 0L))
    }

    @Test
    fun pickChipsOnlyListStopsAhead() {
        val prefs = MapSettings("rideRecent" to """[{"bsId":"S2","bsNm":"x"},{"bsId":"S5","bsNm":"y"},{"bsId":"Z9","bsNm":"z"}]""")
        busSeq = 3
        setBus()
        val c = ctl(prefs)
        assertEquals(3, c.state.value.recents.size)
        c.start("b1")
        assertEquals(listOf(StopRef("S5", "정류장5")), c.state.value.recents)
        c.pick("S5")
        c.confirm()
        assertEquals(listOf("S5", "S2", "Z9"), c.state.value.recents.map { it.bsId })
    }

    @Test
    fun vibrateIsOneShotButTheNoticeKeepsTheMark() {
        busSeq = 3
        setBus()
        val c = ctl()
        c.start("b1")
        c.pick("S4")
        c.confirm()
        assertTrue(c.state.value.vibrate)
        c.tick(clock + 1000)
        assertFalse(c.state.value.vibrate)
        assertTrue(c.state.value.alerted)
        assertTrue(nc.current.value!!.sub!!.endsWith(" · 진동 ✓"))
    }

    @Test
    fun turningTheAlertOffClearsIt() {
        busSeq = 3
        setBus()
        val c = ctl()
        c.start("b1")
        c.pick("S4")
        c.confirm()
        assertEquals(NoticeKind.Alert, nc.current.value?.kind)
        layers.value = MapLayers(rideAlert = false)
        c.tick(clock + 1000)
        assertTrue(nc.current.value?.kind != NoticeKind.Alert)
    }

    @Test
    fun concurrentFixesTicksAndActionsKeepTheStateConsistent() {
        setBus()
        val c = ctl()
        val failures = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val workers = (0 until 6).map { w ->
            thread {
                try {
                    repeat(1500) { i ->
                        val t = clock + i * 100L
                        when ((i + w) % 6) {
                            0 -> c.onFix(lat0 + 0.003, lng, 5.0, t)
                            1 -> c.tick(t)
                            2 -> c.start("b1")
                            3 -> c.pick("S5")
                            4 -> c.confirm()
                            else -> c.end()
                        }
                        c.state.value
                    }
                } catch (e: Throwable) {
                    failures += e
                }
            }
        }
        workers.forEach { it.join() }
        assertTrue(failures.isEmpty(), failures.firstOrNull()?.toString())
        c.end()
        assertEquals(RidePhase.Idle, c.state.value.phase)
        assertFalse(nc.riding)
    }
}
