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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.RouteSpec
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RouteListRowUi
import net.hanggok.dgbus.store.RouteStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    // ---- list, header and follow (PARITY S3/S8) ----

    private fun stopsJson(vararg names: String) =
        names.mapIndexed { i, n -> """{"bsId":"$n","bsNm":"$n","seq":${i + 1},"lat":${35.8 + i * 0.01},"lng":128.6}""" }
            .joinToString(",", "[", "]")

    private fun twoBranchApi() = mockApi { req ->
        val path = req.url.encodedPath
        when {
            path == "/api/routes/ra/info" -> json("""{"routeId":"ra","stops":{"0":${stopsJson("s1", "s2", "a1", "s3", "s4")},"1":${stopsJson("t1", "t2")}},
                "lines":{"0":[[[35.8,128.6],[35.9,128.6]]],"1":[[[35.9,128.6],[35.8,128.6]]]}}""")
            path == "/api/routes/rb/info" -> json("""{"routeId":"rb","stops":{"0":${stopsJson("s1", "s2", "b1", "s3", "s4")},"1":${stopsJson("t1", "t2")}},
                "lines":{"0":[[[35.8,128.6],[35.9,128.6]]]}}""")
            path == "/api/routes" -> json("""{"routes":[{"routeId":"ra","routeNo":"101","routeNm":"101(가방면)","routeTCd":"4"},{"routeId":"rb","routeNo":"101","routeNm":"101(나방면)","routeTCd":"4"}]}""")
            path == "/api/routes/trips" -> json("""{"trips":{"ra":4,"rb":4},"service":[{"title":"가방면","first":"05:30","firstFrom":"기점","last":"22:10","lastFrom":"종점"},
                {"title":"나방면","first":"06:00","last":"23:20"}],"today":{"service":true}}""")
            path.startsWith("/api/stops/") -> json("""{"bsId":"x","routes":[],"arrivals":[]}""")
            else -> respond("{}", HttpStatusCode.NotFound)
        }
    }

    private fun frame(vararg vehicles: String): JsonObject = Json.parseToJsonElement(
        """{"routeId":"ra,rb","updatedAt":1796000001.5,"mode":"stop","message":"","vehicles":[${vehicles.joinToString(",")}],"branches":{"ra":{"mode":"stop","message":""},"rb":{"mode":"stop","message":""}}}""",
    ).jsonObject

    private fun bus(id: String, routeId: String, dir: String, seq: Int, no: String = id.takeLast(4)) =
        """{"id":"$id","vhcNo2":"$no","co":"dg","routeId":"$routeId","routeNo":"101","moveDir":"$dir","seq":$seq,"stopPos":[35.8,128.6]}"""

    @Test
    fun headerTabsAndAutoDirection() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("ra,rb", feed, twoBranchApi().api, backgroundScope, routeNoHint = "101")
        store.start()
        awaitEngine { store.state.value.stops.isNotEmpty() && store.state.value.typeLabel == "지선" && store.state.value.serviceLine.isNotEmpty() }
        runCurrent()
        val before = store.state.value
        assertEquals("s1 ↔ s4", before.subtitle)
        assertEquals("지선", before.typeLabel)
        assertEquals(false, before.circular)
        assertEquals("0", before.dir)
        assertEquals(listOf("s4 방면", "t2 방면"), before.dirTabs.map { it.title })
        assertEquals("첫차 05:30 (기점) · 막차 23:20", before.serviceLine)
        assertEquals("", before.closedLine)
        assertEquals(1, before.lines.getValue("0").size) // the same line of both branches once
        assertEquals(setOf("0", "1"), before.lines.keys)

        // only the back direction runs: the list opens on it
        feed.opened.single().push(frame(bus("vbus1111", "ra", "1", 1)))
        runCurrent()
        val s = store.state.value
        assertEquals("1", s.dir)
        assertEquals("정류장 단위 위치", s.statusText)
        assertTrue(s.statusStale)
        assertEquals(listOf(0, 1), s.dirTabs.map { it.count })
        assertEquals(listOf("t1", "t2"), s.rows.filterIsInstance<RouteListRowUi.Stop>().map { it.stop.name })
        assertEquals(1, s.rows.filterIsInstance<RouteListRowUi.Bus>().size)

        store.setDir("0")
        assertEquals("0", store.state.value.dir)
        val fork = store.state.value.rows.filterIsInstance<RouteListRowUi.ForkHead>().single()
        assertEquals("0|2", fork.key)
        assertFalse(fork.open)
        store.toggleFork(fork.key)
        assertTrue(store.state.value.rows.filterIsInstance<RouteListRowUi.ForkHead>().single().open)
        store.toggleFork(fork.key)
        assertFalse(store.state.value.rows.filterIsInstance<RouteListRowUi.ForkHead>().single().open)
    }

    @Test
    fun followSwitchesDirectionAndBranchAndRideIsRecorded() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("ra,rb", feed, twoBranchApi().api, backgroundScope, routeNoHint = "101")
        store.start()
        awaitEngine { store.state.value.stops.isNotEmpty() && store.state.value.typeLabel == "지선" }
        runCurrent()
        feed.opened.single().push(frame(bus("va-1111", "ra", "0", 2), bus("vb-2222", "rb", "1", 1)))
        runCurrent()
        store.setBranch("ra")
        assertFalse(store.state.value.branchAll)
        assertEquals("ra", store.state.value.listBranchId)
        assertEquals("가방면", store.state.value.branches.first { it.routeId == "ra" }.label)

        store.follow("vb-2222")
        val s = store.state.value
        assertEquals("1", s.dir)
        assertEquals("rb", s.listBranchId)
        assertFalse(s.branchAll)
        assertEquals("2222 따라가는 중", s.follow!!.title)
        assertEquals("정류장 단위 위치", s.follow!!.status)
        assertTrue(s.follow!!.canRide)
        assertEquals("t2 방면 · 나방면", s.follow!!.detail)

        store.setBranch(null)
        assertTrue(store.state.value.branchAll)
        assertNull(store.state.value.listBranchId)

        assertNull(store.rideVehicle.value)
        store.startRide("vb-2222")
        assertEquals("vb-2222", store.rideVehicle.value)
        assertEquals("탑승 중 · 2222", store.state.value.follow!!.title)
        assertFalse(store.state.value.follow!!.canRide)
        store.follow(null)
        assertEquals("탑승 중 · 2222", store.state.value.follow!!.title) // the ride keeps the bar
    }

    @Test
    fun nearMeRowAndPinNeedMyPosition() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("ra,rb", feed, twoBranchApi().api, backgroundScope, routeNoHint = "101")
        store.start()
        awaitEngine { store.state.value.stops.isNotEmpty() }
        runCurrent()
        feed.opened.single().push(frame(bus("va-1111", "ra", "0", 2)))
        runCurrent()
        assertNull(store.state.value.nearPin)
        store.updateMe(35.8001, 128.6)
        val s = store.state.value
        assertNotNull(s.nearPin)
        assertEquals("s1", s.nearPin!!.stopName)
        assertTrue(s.nearPin!!.label.startsWith("내 근처 "))
        assertEquals(1, s.rows.filterIsInstance<RouteListRowUi.Stop>().count { it.nearMe })
        store.updateMe(null, null)
        assertNull(store.state.value.nearPin)
        assertEquals(0, store.state.value.rows.filterIsInstance<RouteListRowUi.Stop>().count { it.nearMe })
    }

    @Test
    fun failedInfoSaysSoAndKeepsLiveWorking() = runTest {
        val bad = mockApi { respond("""{"error":"boom"}""", HttpStatusCode.InternalServerError) }
        val feed = FakeLiveFeed()
        val store = RouteStore("ra", feed, bad.api, backgroundScope)
        store.start()
        awaitEngine { store.state.value.infoError != null }
        assertTrue(store.state.value.infoError!!.startsWith("노선 정보 조회 실패: "))
        assertTrue(store.state.value.rows.isEmpty())
    }
}
