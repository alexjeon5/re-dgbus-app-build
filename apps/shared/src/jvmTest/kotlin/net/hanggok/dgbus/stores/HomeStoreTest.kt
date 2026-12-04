package net.hanggok.dgbus.stores

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.hanggok.dgbus.map.VisibleArea
import net.hanggok.dgbus.model.StopArrival
import net.hanggok.dgbus.model.StopInfoResponse
import net.hanggok.dgbus.model.UsageBrief
import net.hanggok.dgbus.store.AroundSource
import net.hanggok.dgbus.store.Favorite
import net.hanggok.dgbus.store.FavoriteKind
import net.hanggok.dgbus.store.FavoritesStore
import net.hanggok.dgbus.store.Freshness
import net.hanggok.dgbus.store.MapLayers
import net.hanggok.dgbus.store.PositionBasis as Basis
import net.hanggok.dgbus.store.Trend
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.store.HomeSource
import net.hanggok.dgbus.store.HomeStore
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.PositionBasis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeStoreTest {
    @Test
    fun nearbySnapshotIsMappedAndTagged() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.onLocation(35.87, 128.60)
        store.start()
        runCurrent()
        val sub = feed.opened.single()
        assertEquals(LiveTarget.Nearby(35.87, 128.60, 100.0), sub.target)

        sub.push(exampleData("snap_nearby"))
        runCurrent()
        val s = store.state.value
        assertEquals(HomeSource.Nearby, s.source)
        assertEquals(LiveMode.Precise, s.mode)
        assertEquals(100, s.radius)
        val v = s.vehicles.single()
        assertEquals(Region.Daegu, v.region)
        assertFalse(v.express)
        assertEquals(false, v.lowFloor)
        assertEquals("5678", v.plate)
        assertEquals(312, v.distM)
        assertEquals(true, v.approaching)
        assertEquals(PositionBasis.Precise, v.basis)
        assertEquals(35.8712, v.lat)
        assertEquals(128.6001, v.lng)
        assertEquals(200.0, v.heading)
    }

    @Test
    fun regionComesFromCoNotFromRouteNumber() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.onMapMoved(35.87, 128.60, 800.0)
        store.start()
        runCurrent()
        for ((co, region) in listOf("gs" to Region.Gyeongsan, "yc" to Region.Yeongcheon, "dg" to Region.Daegu, "" to Region.Unknown)) {
            // route number "401" has the Daegu shape; only `co` decides
            feed.opened.single().push(withVehicles(exampleData("snap_area")) { it.with("co", co) })
            runCurrent()
            assertEquals(region, store.state.value.vehicles.single().region, "co=$co")
        }
    }

    @Test
    fun expressFollowsRouteTCd() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.onMapMoved(35.87, 128.60, 800.0)
        store.start()
        runCurrent()
        for ((code, express) in listOf("1" to true, "7" to true, "D" to false, "3" to false)) {
            feed.opened.single().push(withVehicles(exampleData("snap_area")) { it.with("routeTCd", code) })
            runCurrent()
            assertEquals(express, store.state.value.vehicles.single().express, "routeTCd=$code")
        }
    }

    @Test
    fun vehiclesAreSortedByDistance() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.onMapMoved(35.87, 128.60, 800.0)
        store.start()
        runCurrent()
        val data = exampleData("snap_area")
        val items = data.getValue("vehicles")
        val first = (items as kotlinx.serialization.json.JsonArray)[0] as kotlinx.serialization.json.JsonObject
        fun item(id: String, dist: Int?) = kotlinx.serialization.json.JsonObject(
            first + ("id" to JsonPrimitive(id)) + (if (dist != null) mapOf("distM" to JsonPrimitive(dist)) else emptyMap()) -
                (if (dist == null) setOf("distM") else emptySet()),
        )
        val unsorted = kotlinx.serialization.json.JsonObject(
            data + ("vehicles" to kotlinx.serialization.json.JsonArray(listOf(item("far", 700), item("none", null), item("near", 40)))),
        )
        feed.opened.single().push(unsorted)
        runCurrent()
        assertEquals(listOf("near", "far", "none"), store.state.value.vehicles.map { it.id })
    }

    @Test
    fun zoomModeEmptiesTheList() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        // The server may still answer `zoom` for a radius the client sent.
        store.onMapMoved(35.87, 128.60, 900.0)
        store.start()
        runCurrent()
        val sub = feed.opened.single()
        sub.push(exampleData("snap_area"))
        runCurrent()
        assertEquals(1, store.state.value.vehicles.size)
        sub.push(exampleData("snap_area_zoom"))
        runCurrent()
        val s = store.state.value
        assertTrue(s.zoom)
        assertEquals(LiveMode.Zoom, s.mode)
        assertTrue(s.vehicles.isEmpty())
        assertEquals(HomeSource.Area, s.source)
    }

    @Test
    fun mapMoveReplacesTheOpenSubscriptionOfTheSameKind() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.onLocation(35.0, 128.0)
        store.start()
        runCurrent()
        val nearby = feed.opened.single()
        // Nearby to Area is a kind switch: a fresh subscription, so old views cannot leak into it
        store.onMapMoved(35.1, 128.1, 600.0)
        assertEquals(HomeSource.Area, store.state.value.source)
        assertTrue(nearby.closed)
        assertEquals(2, feed.opened.size)
        val area = feed.opened[1]
        assertEquals(LiveTarget.Area(35.1, 128.1, 600.0), area.target)
        // further moves of the same kind replace in place
        store.onMapMoved(35.2, 128.2, 700.0)
        assertEquals(2, feed.opened.size)
        assertEquals(listOf<LiveTarget>(LiveTarget.Area(35.2, 128.2, 700.0)), area.replaced)
        // a new GPS fix goes back to Nearby on a new subscription
        store.onLocation(35.3, 128.3)
        assertEquals(3, feed.opened.size)
        assertTrue(area.closed)
        assertEquals(LiveTarget.Nearby(35.3, 128.3, 100.0), feed.opened[2].target)
        assertEquals(HomeSource.Nearby, store.state.value.source)
    }

    @Test
    fun startStopIsIdempotentAndRestartable() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.start() // no position yet: nothing to open
        runCurrent()
        assertTrue(feed.opened.isEmpty())
        store.onLocation(35.0, 128.0) // opens now
        runCurrent()
        assertEquals(1, feed.opened.size)
        store.start()
        assertEquals(1, feed.opened.size)

        store.stop()
        store.stop()
        assertTrue(feed.opened[0].closed)

        store.onMapMoved(35.5, 128.5, 500.0) // stopped: remembered, nothing opened
        assertEquals(1, feed.opened.size)
        store.start()
        runCurrent()
        assertEquals(2, feed.opened.size)
        assertEquals(LiveTarget.Area(35.5, 128.5, 500.0), feed.opened[1].target)
    }

    @Test
    fun wideViewIsClampedLikeTheWeb() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.start()
        store.onMapMoved(35.87, 128.60, 1800.0)
        runCurrent()
        assertEquals(LiveTarget.Area(35.87, 128.60, 1000.0), feed.opened.single().target)
        assertFalse(store.state.value.zoom)
    }

    @Test
    fun smallMoveKeepsTheCircle() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.start()
        store.onMapMoved(35.87, 128.60, 800.0)
        runCurrent()
        store.onMapMoved(35.8701, 128.6001, 820.0)
        runCurrent()
        assertTrue(feed.opened.single().replaced.isEmpty())
    }

    @Test
    fun tooWideViewAsksToZoomWithoutSubscribing() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.start()
        store.onMapMoved(35.87, 128.60, 800.0)
        runCurrent()
        store.onMapMoved(35.87, 128.60, 4000.0)
        runCurrent()
        assertTrue(feed.opened.single().closed)
        assertTrue(store.state.value.zoom)
        assertTrue(store.state.value.vehicles.isEmpty())
    }

    // ---- S7: me / map source machine, rows, messages, cards -------------------------------

    private fun north(m: Double) = 35.0 + m / 111_194.93

    private fun bus(id: String, lat: Double, lng: Double = 128.0, speed: Int = 18, extra: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap()): JsonObject {
        val first = exampleData("snap_area").getValue("vehicles").let { (it as JsonArray)[0] as JsonObject }
        val chunk = JsonObject(
            mapOf(
                "posNo" to JsonPrimitive(1),
                "speed" to JsonPrimitive(speed),
                "v" to JsonArray(listOf(JsonArray(listOf(JsonPrimitive(lat), JsonPrimitive(lng))))),
            ),
        )
        return JsonObject(
            (first - "distM") + mapOf("id" to JsonPrimitive(id), "chunks" to JsonArray(listOf(chunk)), "speed" to JsonPrimitive(speed)) + extra,
        )
    }

    private fun snap(vararg items: JsonObject, mode: String = "precise", message: String = "", refreshing: Boolean? = null): JsonObject {
        val data = exampleData("snap_area")
        return JsonObject(
            data + mapOf("vehicles" to JsonArray(items.toList()), "mode" to JsonPrimitive(mode), "message" to JsonPrimitive(message)) +
                (if (refreshing != null) mapOf("refreshing" to kotlinx.serialization.json.JsonPrimitive(refreshing)) else emptyMap()),
        )
    }

    private val live: (net.hanggok.dgbus.store.VehicleUi, Long) -> Freshness =
        { v, _ -> if (v.basis == Basis.StopLevel) Freshness.StopLevel else Freshness.Live }

    @Test
    fun meModeQueriesAreaWithTheVisibleCircle() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.start()
        store.setVisibleArea(VisibleArea(35.001, 128.001, 500.0))
        runCurrent()
        assertEquals(AroundSource.Map, store.state.value.aroundSource)
        assertEquals("이 지역", store.state.value.title)
        assertEquals(LiveTarget.Area(35.001, 128.001, 500.0), feed.opened.single().target)

        store.setMe(35.0, 128.0, 12.0)
        runCurrent()
        val s = store.state.value
        assertEquals(AroundSource.Me, s.aroundSource)
        assertEquals("내 주변", s.title)
        assertEquals("찾는 중", s.aroundMessage)
        assertEquals(HomeSource.Area, s.source)
        // me mode is an Area query too: the subscription is the same one
        assertEquals(1, feed.opened.size)
        assertTrue(feed.opened.single().replaced.isEmpty())

        store.clearMe()
        assertEquals(AroundSource.Map, store.state.value.aroundSource)
        assertEquals(1, feed.opened.size)
    }

    @Test
    fun panAwayPausesAndResumesWithHysteresis() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.start()
        store.setMe(35.0, 128.0, null)
        store.setVisibleArea(VisibleArea(35.0, 128.0, 500.0))
        runCurrent()
        assertFalse(store.state.value.paused)
        // 400 m away is inside the radius: still me mode
        store.setVisibleArea(VisibleArea(north(400.0), 128.0, 500.0))
        assertFalse(store.state.value.paused)
        assertEquals(AroundSource.Me, store.state.value.aroundSource)
        // 700 m away > radius: paused, map mode
        store.setVisibleArea(VisibleArea(north(700.0), 128.0, 500.0))
        assertTrue(store.state.value.paused)
        assertEquals(AroundSource.Map, store.state.value.aroundSource)
        // 400 m: inside the radius but beyond min(300, 0.6 * 500): stays paused
        store.setVisibleArea(VisibleArea(north(400.0), 128.0, 500.0))
        assertTrue(store.state.value.paused)
        // 250 m <= 300: resumes
        store.setVisibleArea(VisibleArea(north(250.0), 128.0, 500.0))
        assertFalse(store.state.value.paused)
        assertEquals(AroundSource.Me, store.state.value.aroundSource)

        // 0.6 * radius wins for a small view: radius 200 resumes only within 120 m
        store.setVisibleArea(VisibleArea(north(300.0), 128.0, 200.0))
        assertTrue(store.state.value.paused)
        store.setVisibleArea(VisibleArea(north(150.0), 128.0, 200.0))
        assertTrue(store.state.value.paused)
        store.setVisibleArea(VisibleArea(north(100.0), 128.0, 200.0))
        assertFalse(store.state.value.paused)

        // back to me after a pan away
        store.setVisibleArea(VisibleArea(north(900.0), 128.0, 500.0))
        assertTrue(store.state.value.paused)
        store.backToMe()
        assertFalse(store.state.value.paused)
        assertEquals(AroundSource.Me, store.state.value.aroundSource)
    }

    @Test
    fun clampedViewShowsTheMiddleMessage() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.start()
        store.setVisibleArea(VisibleArea(35.87, 128.60, 1800.0))
        runCurrent()
        val s = store.state.value
        assertTrue(s.clamped)
        assertEquals(1.0, s.clampedRadiusKm)
        assertEquals("찾는 중 · 가운데 1.0km 안의 버스", s.aroundMessage)
        feed.opened.single().push(snap(bus("a", north(10.0))))
        runCurrent()
        assertEquals("가운데 1.0km 안의 버스", store.state.value.aroundMessage)
        store.setVisibleArea(VisibleArea(35.87, 128.60, 800.0))
        assertFalse(store.state.value.clamped)
        assertNull(store.state.value.clampedRadiusKm)
        // me mode never shows the middle message
        store.setMe(35.87, 128.60, null)
        store.setVisibleArea(VisibleArea(35.87, 128.60, 1800.0))
        assertEquals(AroundSource.Me, store.state.value.aroundSource)
        assertFalse(store.state.value.clamped)
    }

    @Test
    fun zoomOutNoticeWithoutSubscribing() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.setMe(35.0, 128.0, null)
        store.start()
        store.setVisibleArea(VisibleArea(35.0, 128.0, 500.0))
        runCurrent()
        store.setVisibleArea(VisibleArea(35.0, 128.0, 4000.0))
        runCurrent()
        assertTrue(feed.opened.single().closed)
        assertEquals("주변 버스는 지도 확대 후 표시", store.state.value.aroundMessage)
        assertTrue(store.state.value.rows.isEmpty())
        // zooming back in opens a new subscription
        store.setVisibleArea(VisibleArea(35.0, 128.0, 500.0))
        runCurrent()
        assertEquals(2, feed.opened.size)
        assertFalse(store.state.value.zoom)
    }

    @Test
    fun nearbyLayerOffClearsTheBusesAndNeverSubscribes() = runTest {
        val feed = FakeLiveFeed()
        val layers = MutableStateFlow(MapLayers())
        val store = HomeStore(feed, backgroundScope, layersSource = layers, freshnessOf = live)
        store.start()
        store.setVisibleArea(VisibleArea(35.0, 128.0, 500.0))
        runCurrent()
        feed.opened.single().push(snap(bus("a", north(50.0))))
        runCurrent()
        assertEquals(1, store.state.value.vehicles.size)

        layers.value = MapLayers(nearby = false)
        runCurrent()
        val s = store.state.value
        assertTrue(s.vehicles.isEmpty())
        assertTrue(s.rows.isEmpty())
        assertEquals("주변 버스 표시가 꺼져 있어요", s.aroundMessage)
        assertTrue(feed.opened.single().closed)
        store.setVisibleArea(VisibleArea(35.1, 128.0, 500.0))
        runCurrent()
        assertEquals(1, feed.opened.size)

        layers.value = MapLayers(nearby = true)
        runCurrent()
        assertEquals(2, feed.opened.size)
        assertEquals("찾는 중", store.state.value.aroundMessage)
    }

    @Test
    fun rowsCarryTrendTextsSortAndHideAwayBuses() = runTest {
        val feed = FakeLiveFeed()
        val layers = MutableStateFlow(MapLayers())
        val store = HomeStore(feed, backgroundScope, nowMs = { testScheduler.currentTime }, layersSource = layers, freshnessOf = live)
        store.setMe(35.0, 128.0, null)
        store.setVisibleArea(VisibleArea(35.0, 128.0, 500.0))
        store.start()
        runCurrent()
        val sub = feed.opened.single()
        // t=0: first sample of every bus, no trend yet
        sub.push(snap(bus("a", north(100.0)), bus("b", north(50.0)), bus("c", north(75.0))))
        runCurrent()
        assertEquals(listOf("b", "c", "a"), store.state.value.rows.map { it.vehicle.id })
        assertEquals("내 주변", store.state.value.title)
        assertEquals("3대", store.extras.value.countText)
        // t=5 s: a closer, b farther
        advanceTimeBy(5000)
        sub.push(snap(bus("a", north(80.0)), bus("b", north(70.0)), bus("c", north(75.0))))
        runCurrent()
        // b is away (hidden by default), a toward comes first, c neutral
        val rows = store.state.value.rows
        assertEquals(listOf("a", "c"), rows.map { it.vehicle.id })
        assertEquals(listOf(Trend.Toward, null), rows.map { it.trend })
        assertEquals("다가오는 중", rows[0].stateText)
        assertEquals("80m", rows[0].distText)
        assertEquals("", rows[1].stateText)
        assertEquals("하행", rows[0].title)
        assertEquals(listOf("5678", "18km/h"), rows[0].meta)
        assertEquals("3대", store.extras.value.countText)
        assertEquals("", store.extras.value.awayNote)

        layers.value = MapLayers(showAway = true)
        runCurrent()
        val all = store.state.value.rows
        assertEquals(listOf("a", "c", "b"), all.map { it.vehicle.id })
        assertEquals("멀어지는 중", all[2].stateText)

        // sorting off keeps the server/distance order but still classifies
        layers.value = MapLayers(showAway = true, approachSort = false)
        runCurrent()
        assertEquals(listOf("b", "c", "a"), store.state.value.rows.map { it.vehicle.id })
        assertEquals(Trend.Away, store.state.value.rows[0].trend)
    }

    @Test
    fun allAwayBusesAreHiddenWithANote() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope, nowMs = { testScheduler.currentTime }, layersSource = MutableStateFlow(MapLayers()), freshnessOf = live)
        store.setVisibleArea(VisibleArea(35.0, 128.0, 500.0))
        store.start()
        runCurrent()
        val sub = feed.opened.single()
        sub.push(snap(bus("a", north(50.0)), bus("b", north(100.0))))
        runCurrent()
        advanceTimeBy(5000)
        sub.push(snap(bus("a", north(70.0)), bus("b", north(120.0))))
        runCurrent()
        assertTrue(store.state.value.rows.isEmpty())
        assertEquals("멀어지는 버스 2대 숨김", store.extras.value.awayNote)
        assertEquals("", store.extras.value.emptyText)
        assertEquals("2대", store.extras.value.countText)
    }

    @Test
    fun lostAndStoppedStateTexts() = runTest {
        val feed = FakeLiveFeed()
        val lost = MutableStateFlow(setOf("b"))
        val store = HomeStore(
            feed, backgroundScope, nowMs = { testScheduler.currentTime },
            freshnessOf = { v, _ -> if (v.id in lost.value) Freshness.Lost else Freshness.Live },
        )
        store.setMe(35.0, 128.0, null)
        store.setVisibleArea(VisibleArea(35.0, 128.0, 500.0))
        store.start()
        runCurrent()
        feed.opened.single().push(snap(bus("a", north(50.0), speed = 0), bus("b", north(60.0))))
        runCurrent()
        val rows = store.state.value.rows.associateBy { it.vehicle.id }
        assertEquals("정차", rows.getValue("a").stateText)
        assertEquals("위치 확인 중", rows.getValue("b").stateText)
        assertNull(rows.getValue("b").trend)
    }

    @Test
    fun mapModeUsesTheCenterTextAndMessages() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope, freshnessOf = live)
        store.setVisibleArea(VisibleArea(35.0, 128.0, 500.0))
        store.start()
        runCurrent()
        val sub = feed.opened.single()
        sub.push(snap(bus("a", north(50.0), extra = mapOf("distM" to JsonPrimitive(312)))))
        runCurrent()
        val row = store.state.value.rows.single()
        // no own position: the distance from the map center is shown and labelled
        assertEquals("310m", row.distText)
        assertEquals("지도 중심에서", row.stateText)

        sub.push(snap(mode = "starting"))
        runCurrent()
        assertEquals("다시 찾는 중", store.state.value.aroundMessage)
        assertEquals("", store.extras.value.emptyText)
        sub.push(snap(bus("a", north(50.0)), mode = "partial", message = "x"))
        runCurrent()
        assertEquals("일부만 표시", store.state.value.aroundMessage)
        sub.push(snap())
        runCurrent()
        assertEquals("", store.state.value.aroundMessage)
        assertEquals("운행 버스 없음", store.extras.value.emptyText)
        sub.push(snap(mode = "starting", message = "서버 안내"))
        runCurrent()
        assertEquals("서버 안내", store.state.value.aroundMessage)
    }

    @Test
    fun meModeFailureAndWarmUpLabels() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope, freshnessOf = live)
        store.setMe(35.0, 128.0, null)
        store.setVisibleArea(VisibleArea(35.0, 128.0, 500.0))
        store.start()
        runCurrent()
        val sub = feed.opened.single()
        sub.push(snap(mode = "starting"))
        runCurrent()
        assertEquals("찾는 중", store.state.value.aroundMessage)
        sub.push(snap(mode = "error"))
        runCurrent()
        assertEquals("주변 버스 조회 실패", store.state.value.aroundMessage)
        sub.push(snap(bus("a", north(10.0))))
        runCurrent()
        assertEquals("", store.state.value.aroundMessage)
        sub.push(snap(bus("a", north(10.0)), refreshing = true))
        runCurrent()
        assertEquals("다시 찾는 중", store.state.value.aroundMessage)
    }

    // ---- favourite cards ---------------------------------------------------------------

    private fun arrival(routeNo: String, sec: Int, vhc: String) =
        StopArrival(routeId = "r$routeNo", routeNo = routeNo, moveDir = "0", vhcNo2 = vhc, arrTime = sec, arrState = "${sec / 60}분", bsGap = 2)

    private fun favorites(vararg stops: Triple<String, String, List<String>>): FavoritesStore {
        val f = FavoritesStore(MapSettings())
        for ((bsId, title, routes) in stops) f.add(Favorite("stop:$bsId", FavoriteKind.Stop, title, bsId = bsId, routes = routes))
        return f
    }

    @Test
    fun cardsPollEvery30sThenStopAfter180sIdle() = runTest {
        val feed = FakeLiveFeed()
        val calls = mutableListOf<Pair<String, Long>>()
        val fav = favorites(Triple("B1", "반월당", listOf("401")))
        val store = HomeStore(
            feed, backgroundScope, favorites = fav, nowMs = { testScheduler.currentTime },
            fetchStop = { id ->
                calls += id to testScheduler.currentTime
                StopInfoResponse(bsId = id, arrivals = listOf(arrival("401", 120, "1"), arrival("503", 60, "2")))
            },
        )
        store.start()
        runCurrent()
        assertEquals(listOf("B1" to 0L), calls)
        val card = store.state.value.favoriteCards.single()
        assertEquals("반월당", card.title)
        assertEquals("401", card.subtitle)
        assertEquals(listOf("401"), card.arrivals.map { it.routeLabel })
        assertFalse(card.loading)
        assertNull(card.error)

        advanceTimeBy(29_999)
        assertEquals(1, calls.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, calls.size)
        advanceTimeBy(300_000)
        runCurrent()
        // 0, 30, 60, 90, 120, 150 s, then idle at 180 s
        assertEquals(listOf(0L, 30_000L, 60_000L, 90_000L, 120_000L, 150_000L), calls.map { it.second })

        store.refreshCards(false)
        runCurrent()
        assertEquals(7, calls.size)
        store.refreshCards(false)
        runCurrent()
        assertEquals(7, calls.size, "recent request is not repeated without force")
        store.refreshCards(true)
        runCurrent()
        assertEquals(8, calls.size)
    }

    @Test
    fun budgetWarnSlowsCardsTo90s() = runTest {
        val feed = FakeLiveFeed()
        val calls = mutableListOf<Long>()
        val fav = favorites(Triple("B1", "반월당", emptyList()))
        val store = HomeStore(
            feed, backgroundScope, favorites = fav, nowMs = { testScheduler.currentTime },
            fetchStop = { id ->
                calls += testScheduler.currentTime
                StopInfoResponse(bsId = id, usage = UsageBrief(level = "warn"))
            },
        )
        store.start()
        runCurrent()
        assertTrue(store.state.value.budgetWarn)
        assertEquals("전체 노선", store.state.value.favoriteCards.single().subtitle)
        advanceTimeBy(89_999)
        assertEquals(listOf(0L), calls)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(0L, 90_000L), calls)
    }

    @Test
    fun cardErrorsKeepOldArrivalsAndAliasWins() = runTest {
        val feed = FakeLiveFeed()
        var fail = false
        val f = FavoritesStore(MapSettings())
        f.add(Favorite("stop:B1", FavoriteKind.Stop, "반월당", bsId = "B1", alias = "집앞"))
        val store = HomeStore(
            feed, backgroundScope, favorites = f, nowMs = { testScheduler.currentTime },
            fetchStop = { id -> if (fail) error("down") else StopInfoResponse(bsId = id, arrivals = listOf(arrival("401", 120, "1"))) },
        )
        store.start()
        runCurrent()
        assertEquals("집앞", store.state.value.favoriteCards.single().title)
        fail = true
        store.refreshCards(true)
        runCurrent()
        val card = store.state.value.favoriteCards.single()
        assertEquals("도착 정보 불러오기 실패 · 다시 누르기", card.error)
        assertEquals(1, card.arrivals.size)
    }

    @Test
    fun nearChipsSelectionAndItsCard() = runTest {
        val feed = FakeLiveFeed()
        val a = mockApi { json("""[["S1","가까운",35.0001,128.0],["S2","조금 먼",35.001,128.0],["S3","멀리",36.0,128.0]]""") }
        val calls = mutableListOf<String>()
        val store = HomeStore(
            feed, backgroundScope, api = a.api, catalog = net.hanggok.dgbus.store.StopCatalogCache(a.api),
            nowMs = { testScheduler.currentTime },
            fetchStop = { id ->
                calls += id
                StopInfoResponse(bsId = id, arrivals = (1..8).map { arrival("40$it", it * 60, "v$it") })
            },
        )
        store.start()
        store.setMe(35.0, 128.0, null)
        awaitEngine { store.state.value.nearChips.isNotEmpty() }
        store.refreshCards(false) // opening the home screen counts as interaction and ends the idle pause
        advanceTimeBy(1)
        runCurrent()
        val s = store.state.value
        assertEquals(listOf("S1", "S2"), s.nearChips.map { it.bsId })
        assertEquals(s.nearbyStops, s.nearChips)
        assertEquals("S1", s.selectedNearBsId)
        assertEquals("S1", store.extras.value.nearCard?.bsId)
        assertEquals(5, store.extras.value.nearCard?.arrivals?.size)
        assertTrue(calls.isNotEmpty() && calls.all { it == "S1" }, "only the selected stop is polled")

        store.selectNearStop("S2")
        runCurrent()
        assertEquals("S2", store.state.value.selectedNearBsId)
        assertEquals("S2", store.extras.value.nearCard?.bsId)
        assertEquals("S2", calls.last())
        assertEquals(setOf("S1", "S2"), calls.toSet())
        store.selectNearStop("S3")
        assertEquals("S2", store.state.value.selectedNearBsId, "a stop that is not a chip is ignored")
    }
}
