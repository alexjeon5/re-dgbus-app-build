package net.hanggok.dgbus.stores

import io.ktor.http.HttpStatusCode
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.RouteSpec
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RouteStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteStoreTest {
    private val infoBody = """{"routeId":"3000326000","stops":{"0":[{"bsId":"7001","bsNm":"Alpha","seq":1,"lat":35.1,"lng":128.1},
        {"bsId":"7002","bsNm":"Beta","seq":2,"lat":35.2,"lng":128.2}],"1":[]},"lines":{}}"""

    private fun api() = mockApi { json(infoBody) }

    @Test
    fun groupedSnapshotKeepsBranchesAndVehicles() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("3000326000,3000326001", feed, api().api, backgroundScope)
        store.start()
        runCurrent()
        val sub = feed.opened.single()
        assertEquals(
            LiveTarget.Routes(listOf(RouteSpec("3000326000"), RouteSpec("3000326001"))),
            sub.target,
        )
        sub.push(exampleData("snap_routes").let { d ->
            // the example is the whole `data` object; wrap it like the hub's view
            d
        })
        runCurrent()
        val s = store.state.value
        assertEquals(LiveMode.Precise, s.mode)
        assertEquals(listOf("3000326000" to LiveMode.Precise, "3000326001" to LiveMode.Starting), s.branches.map { it.routeId to it.mode })
        assertEquals("준비 중", s.branches[1].message)
        val v = s.vehicles.single()
        assertEquals(Region.Daegu, v.region)
        assertTrue(v.express) // routeNo 급행1 and no routeTCd on the item
        assertEquals(true, v.lowFloor)
        assertEquals(PositionBasis.Precise, v.basis)
        assertEquals(35.8702, v.lat)
        assertEquals(128.5915, v.lng)
    }

    @Test
    fun routeTCdHintMarksExpressAndStopLevelIsNotPrecise() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("3000326000", feed, api().api, backgroundScope)
        store.start()
        runCurrent()
        store.selectBranch("1")
        val data = exampleData("snap_routes")
        val stopLevel = withVehicles(data) {
            (it - "chunks" - "routeNo").with("routeNo", "401") + ("stopPos" to JsonArray(listOf(
                kotlinx.serialization.json.JsonPrimitive(35.5), kotlinx.serialization.json.JsonPrimitive(128.5),
            )))
        }
        feed.opened.single().push(stopLevel)
        runCurrent()
        val v = store.state.value.vehicles.single()
        assertTrue(v.express) // from the selected routeTCd 1, not from the number
        assertEquals("1", v.routeTCd)
        assertEquals(PositionBasis.StopLevel, v.basis)
        assertEquals(35.5, v.lat)
    }

    @Test
    fun startingModeIsMapped() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("3000326000", feed, api().api, backgroundScope)
        store.start()
        runCurrent()
        feed.opened.single().push(exampleData("snap_routes_starting"))
        runCurrent()
        assertEquals(LiveMode.Starting, store.state.value.mode)
        assertEquals("준비 중", store.state.value.message)
        assertTrue(store.state.value.vehicles.isEmpty())
    }

    @Test
    fun selectBranchReplacesTheTarget() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("3000326000", feed, api().api, backgroundScope)
        store.start()
        runCurrent()
        val sub = feed.opened.single()
        store.selectBranch("D")
        store.selectBranch("D") // same value: nothing to send
        store.selectBranch(null)
        assertEquals(
            listOf<LiveTarget>(
                LiveTarget.Routes(listOf(RouteSpec("3000326000", "D"))),
                LiveTarget.Routes(listOf(RouteSpec("3000326000", null))),
            ),
            sub.replaced,
        )
        assertNull(store.state.value.routeTCd)
    }

    @Test
    fun routeInfoLoadsOnceAndErrorsDoNotCrash() = runTest {
        val ok = api()
        val feed = FakeLiveFeed()
        val store = RouteStore("3000326000", feed, ok.api, backgroundScope)
        store.start()
        awaitEngine { store.state.value.stops.isNotEmpty() }
        assertEquals(listOf("Alpha", "Beta"), store.state.value.stops.getValue("0").map { it.name })
        assertNull(store.state.value.infoError)
        store.stop()
        store.start()
        withContext(Dispatchers.Default) { delay(200) } // give a (wrong) second request time to show up
        assertEquals(1, ok.requests.size) // not fetched again

        val bad = mockApi { respond("""{"error":"boom"}""", HttpStatusCode.InternalServerError) }
        val failing = RouteStore("3000326000", feed, bad.api, backgroundScope)
        failing.start()
        awaitEngine { failing.state.value.infoError != null }
        assertNotNull(failing.state.value.infoError)
        assertTrue(failing.state.value.stops.isEmpty())
        // live data still flows
        feed.opened.last().push(exampleData("snap_routes_starting"))
        runCurrent()
        assertEquals(LiveMode.Starting, failing.state.value.mode)
        // a later start() retries the failed request
        failing.stop()
        failing.start()
        awaitEngine { bad.requests.size >= 2 }
        assertEquals(2, bad.requests.size)
    }

    @Test
    fun stopClosesTheSubscription() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("3000326000", feed, api().api, backgroundScope)
        store.start()
        store.start()
        runCurrent()
        assertEquals(1, feed.opened.size)
        store.stop()
        store.stop()
        assertTrue(feed.opened.single().closed)
        store.start()
        runCurrent()
        assertEquals(2, feed.opened.size)
    }
}
