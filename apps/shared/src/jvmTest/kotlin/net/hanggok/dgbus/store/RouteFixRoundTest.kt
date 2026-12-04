package net.hanggok.dgbus.store

import com.russhwolf.settings.MapSettings
import io.ktor.http.HttpStatusCode
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import net.hanggok.dgbus.model.Chunk
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.model.Vehicle
import net.hanggok.dgbus.stores.FakeLiveFeed
import net.hanggok.dgbus.stores.awaitEngine
import net.hanggok.dgbus.stores.json
import net.hanggok.dgbus.stores.mockApi
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class RouteFixRoundTest {
    private fun stopsJson(vararg names: String) =
        names.mapIndexed { i, n -> """{"bsId":"$n","bsNm":"$n","seq":${i + 1},"lat":${35.8 + i * 0.01},"lng":128.6}""" }
            .joinToString(",", "[", "]")

    private fun twoBranchApi(onStop: () -> Unit = {}) = mockApi { req ->
        val path = req.url.encodedPath
        when {
            // the back direction is listed first on purpose: the direction set must come out sorted
            path == "/api/routes/ra/info" -> json("""{"routeId":"ra","stops":{"1":${stopsJson("t1", "t2")},"0":${stopsJson("s1", "s2", "a1", "s3", "s4")}},
                "lines":{"0":[[[35.8,128.6],[35.9,128.6]],[[35.81,128.6],[35.91,128.6]]],"1":[[[35.9,128.6],[35.8,128.6]]]}}""")
            path == "/api/routes/rb/info" -> json("""{"routeId":"rb","stops":{"0":${stopsJson("s1", "s2", "b1", "s3", "s4")}},
                "lines":{"0":[[[35.8,128.6],[35.9,128.6]],[[35.82,128.6],[35.92,128.6]]]}}""")
            path == "/api/routes" -> json("""{"routes":[{"routeId":"ra","routeNo":"101","routeNm":"101(가방면)","routeTCd":"4"},{"routeId":"rb","routeNo":"101","routeNm":"101(나방면)","routeTCd":"4"}]}""")
            path == "/api/routes/trips" -> json("""{"trips":{"ra":4,"rb":4},"service":[],"today":{"service":true}}""")
            path.startsWith("/api/stops/") -> { onStop(); json("""{"bsId":"x","routes":[],"arrivals":[]}""") }
            else -> respond("{}", HttpStatusCode.NotFound)
        }
    }

    private fun frame(vararg vehicles: String): JsonObject = Json.parseToJsonElement(
        """{"routeId":"ra,rb","updatedAt":1796000001.5,"mode":"precise","message":"","vehicles":[${vehicles.joinToString(",")}],"branches":{"ra":{"mode":"precise","message":""},"rb":{"mode":"precise","message":""}}}""",
    ).jsonObject

    private fun bus(id: String, routeId: String, dir: String, seq: Int, extra: String = "") =
        """{"id":"$id","vhcNo2":"${id.takeLast(4)}","co":"dg","routeId":"$routeId","routeNo":"101","moveDir":"$dir","seq":$seq,"stopPos":[35.8,128.6]$extra}"""

    /** A precise fix whose speed and time only come in the chunk. */
    private fun preciseBus(id: String, routeId: String, dir: String, seq: Int) =
        """{"id":"$id","vhcNo2":"${id.takeLast(4)}","co":"dg","routeId":"$routeId","routeNo":"101","moveDir":"$dir","seq":$seq,
            "chunks":[{"posNo":1,"dstBsSeq":$seq,"gpsTm":"000000","speed":12.0,"v":[[35.8,128.6]]}]}"""

    private fun at(epochMs: Long) = object : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(epochMs)
    }

    // ---- #1: direction set without the JVM-only sorted set ----

    @Test
    fun directionTabsComeOutSortedWhateverTheListingOrder() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("ra,rb", feed, twoBranchApi().api, backgroundScope, routeNoHint = "101")
        store.start()
        awaitEngine { store.state.value.stops.isNotEmpty() }
        runCurrent()
        val s = store.state.value
        assertEquals(listOf("0", "1"), s.dirTabs.map { it.dir })
        assertEquals("0", s.dir)
        assertFalse(s.circular)
    }

    // ---- #5: derive must not overwrite concurrent input changes ----

    @Test
    fun derivingNeverLosesAnInputChangedMeanwhile() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("ra,rb", feed, twoBranchApi().api, backgroundScope, routeNoHint = "101")
        store.start()
        awaitEngine { store.state.value.stops.isNotEmpty() }
        runCurrent()
        feed.opened.single().push(frame(bus("va-1111", "ra", "0", 2), bus("vb-2222", "rb", "1", 1)))
        runCurrent()
        withContext(Dispatchers.Default) {
            repeat(300) { round ->
                // follow() makes every derive change the follow sync; updateMe/toggleFork change other inputs at the same time
                val key = "0|2"
                val jobs = listOf(
                    launch { repeat(5) { store.follow(if ((round + it) % 2 == 0) "vb-2222" else null) } },
                    launch { store.updateMe(35.8001, 128.6) },
                    launch { store.toggleFork(key) },
                )
                jobs.forEach { it.join() }
                // the position set during the round must have survived every derive
                assertNotNull(store.state.value.nearPin, "round $round")
                store.toggleFork(key) // back to the start of the next round
                store.follow(null)
                store.updateMe(null, null)
            }
        }
    }

    // ---- #10: one branch listed = its stops and lines only ----

    @Test
    fun stopsAndLinesFollowTheListedBranch() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("ra,rb", feed, twoBranchApi().api, backgroundScope, routeNoHint = "101")
        store.start()
        awaitEngine { store.state.value.stops.isNotEmpty() && store.state.value.typeLabel == "지선" }
        runCurrent()
        val all = store.state.value
        // all branches: stops of both, shared ones once; a line shared by both once
        assertEquals(listOf("s1", "s2", "a1", "s3", "s4", "b1"), all.stops.getValue("0").map { it.name })
        assertEquals(listOf("t1", "t2"), all.stops.getValue("1").map { it.name })
        assertEquals(3, all.lines.getValue("0").size)

        store.setBranch("rb")
        val rb = store.state.value
        assertEquals(listOf("s1", "s2", "b1", "s3", "s4"), rb.stops.getValue("0").map { it.name })
        assertEquals(setOf("0"), rb.stops.keys)
        assertEquals(2, rb.lines.getValue("0").size)
        assertEquals(setOf("0"), rb.lines.keys)

        store.setBranch("ra")
        val ra = store.state.value
        assertEquals(listOf("s1", "s2", "a1", "s3", "s4"), ra.stops.getValue("0").map { it.name })
        assertEquals(listOf("t1", "t2"), ra.stops.getValue("1").map { it.name })
        assertEquals(2, ra.lines.getValue("0").size)
        assertEquals(setOf("0", "1"), ra.lines.keys)

        store.setBranch(null)
        assertEquals(6, store.state.value.stops.getValue("0").size)
        assertEquals(3, store.state.value.lines.getValue("0").size)
    }

    // ---- #13 ----

    @Test
    fun standardBusTextOnlyWithTheDetailedTypeLayer() {
        assertEquals("", Fmt.vehTypeLabel(false))
        assertEquals("", Fmt.vehTypeLabel(false, detailed = false))
        assertEquals("일반", Fmt.vehTypeLabel(false, detailed = true))
        assertEquals("저상", Fmt.vehTypeLabel(true))
        assertEquals("", Fmt.vehTypeLabel(null, detailed = true))
    }

    // ---- #26: the info toggles reach the texts ----

    @Test
    fun aroundMetaHonoursThePlateNextStopAndSpeedToggles() {
        val v = testVehicleUi(plate = "1234", speedKmh = 30.0).copy(dstBsNm = "Alpha")
        assertEquals(listOf("1234", "다음 Alpha", "30km/h"), aroundMeta(v, MapLayers()))
        assertEquals(listOf("다음 Alpha", "30km/h"), aroundMeta(v, MapLayers(showVno = false)))
        assertEquals(listOf("1234", "30km/h"), aroundMeta(v, MapLayers(showNextStop = false)))
        assertEquals(listOf("1234", "다음 Alpha"), aroundMeta(v, MapLayers(showSpeed = false)))
    }

    @Test
    fun busMetaAndStatusHideSpeedAndAgeByTheToggles() {
        val now = 54_005_000L // 00:00:05 KST
        val v = testVehicleUi(gpsTm = "000000", speedKmh = 12.0)
        assertEquals(listOf("실시간", "12km/h", "5초 전"), busMeta(v, "", null, now))
        assertEquals(listOf("실시간", "12km/h"), busMeta(v, "", null, now, MapLayers(showLiveTime = false)))
        assertEquals(listOf("실시간", "5초 전"), busMeta(v, "", null, now, MapLayers(showSpeed = false, showLiveTime = true)))
        assertEquals("실시간 · 5초 전 · 12km/h", vehicleStatus(v, now).first)
        assertEquals("실시간 · 12km/h", vehicleStatus(v, now, MapLayers(showLiveTime = false)).first)
        assertEquals("실시간 · 5초 전", vehicleStatus(v, now, MapLayers(showSpeed = false, showLiveTime = true)).first)
        assertEquals("실시간", vehicleStatus(v, now, MapLayers(showSpeed = false, showLiveTime = false)).first)
    }

    @Test
    fun routeStoreRefreshesOnLayerChangesUntilStopped() = runTest {
        val settings = SettingsStore(MapSettings())
        val feed = FakeLiveFeed()
        val store = RouteStore(
            "ra,rb", feed, twoBranchApi().api, backgroundScope, routeNoHint = "101", settings = settings, clock = at(54_005_000L),
        )
        store.start()
        awaitEngine { store.state.value.stops.isNotEmpty() }
        runCurrent()
        feed.opened.single().push(frame(preciseBus("va-1111", "ra", "0", 2)))
        runCurrent()
        store.follow("va-1111")
        val speedOnly = store.state.value.follow!!.status
        assertEquals("실시간 · 12km/h", speedOnly) // showLiveTime is off by default
        val bus = store.state.value.rows.filterIsInstance<RouteListRowUi.Bus>().single()
        assertTrue("12km/h" in bus.meta)
        assertFalse(bus.meta.any { it.endsWith("초 전") })

        settings.setLayer(LayerKey.ShowLiveTime, true)
        runCurrent()
        assertEquals("실시간 · 5초 전 · 12km/h", store.state.value.follow!!.status)
        settings.setLayer(LayerKey.ShowSpeed, false)
        runCurrent()
        assertEquals("실시간 · 5초 전", store.state.value.follow!!.status)

        store.stop()
        settings.setLayer(LayerKey.ShowLiveTime, false)
        runCurrent()
        assertEquals("실시간 · 5초 전", store.state.value.follow!!.status) // no longer watching
    }

    // ---- #25: the near-arrivals fetch is cancelled by stop() ----

    @Test
    fun stopCancelsTheNearArrivalsFetchAndTheNextStartAsksAgain() = runTest {
        val gate = CountDownLatch(1)
        val asked = AtomicInteger()
        val api = twoBranchApi { asked.incrementAndGet(); gate.await(5, TimeUnit.SECONDS) }
        val feed = FakeLiveFeed()
        val store = RouteStore("ra,rb", feed, api.api, backgroundScope, routeNoHint = "101")
        store.start()
        awaitEngine { store.state.value.stops.isNotEmpty() }
        runCurrent()
        feed.opened.single().push(frame(bus("va-1111", "ra", "0", 2)))
        runCurrent()
        store.updateMe(35.8001, 128.6)
        awaitEngine { asked.get() == 1 }
        assertEquals(1, asked.get())
        store.stop()
        gate.countDown()
        runCurrent()
        store.start()
        runCurrent()
        store.updateMe(35.8001, 128.6)
        awaitEngine { asked.get() == 2 }
        assertEquals(2, asked.get()) // the pending entry of the cancelled fetch was dropped, not kept for 20 s
    }

    // ---- #28: speed and fix time that only come in the chunks ----

    @Test
    fun vehicleUiFallsBackToTheNewestChunkForSpeedAndTime() {
        val v = Vehicle(
            id = "x", vhcNo2 = "1234", co = "dg", routeId = "r",
            chunks = listOf(
                Chunk(posNo = 1, gpsTm = "090000", speed = 10.0, v = listOf(LatLng(35.0, 128.0))),
                Chunk(posNo = 2, gpsTm = "090005", speed = 25.5, v = listOf(LatLng(35.1, 128.1))),
                Chunk(posNo = 3, v = listOf(LatLng(35.2, 128.2))),
            ),
        )
        val ui = v.toUi()
        assertEquals("090005", ui.gpsTm)
        assertEquals(25.5, ui.speedKmh)
        // the top-level values win when present
        val top = v.copy(gpsTm = "100000", speed = 0.0).toUi()
        assertEquals("100000", top.gpsTm)
        assertEquals(0.0, top.speedKmh)
        assertNull(Vehicle(id = "y").toUi().gpsTm)
    }
}
