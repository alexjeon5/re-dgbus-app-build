package net.hanggok.dgbus.stores

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.store.StopStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StopStoreTest {
    private val searchBody = """{"ready":true,"stops":[
        {"bsId":"70010","bsNm":"Other","lat":35,"lng":128,"wincId":"","routes":"1"},
        {"bsId":"7001","bsNm":"Alpha","lat":35,"lng":128,"wincId":"","routes":"401,급행1"}]}"""

    private val stopBody = Json.parseToJsonElement(
        """{"bsId":"7001","routes":[
            {"routeId":"R1","routeNo":"401","routeTCd":"3","moveDir":"0","seq":4},
            {"routeId":"R2","routeNo":"급행1","routeTCd":"7","moveDir":"0","seq":9},
            {"routeId":"R3","routeNo":"55","routeTCd":"3","moveDir":"0","seq":2}],
          "arrivals":[
            {"routeId":"R1","routeNo":"401","moveDir":"0","lowFloor":true,"arrState":"4분","arrTime":240,"bsGap":3,"bsNm":"Gamma"},
            {"routeId":"R2","routeNo":"급행1","moveDir":"0","arrState":"전","arrTime":30,"bsGap":1},
            {"routeId":"R3","routeNo":"55","moveDir":"0","arrState":"기점출발예정","arrTime":2400,"bsGap":0,"bsNm":"14:34 기점출발예정","src":"yc","estimated":true},
            {"routeId":"R1","routeNo":"401","moveDir":"0","arrState":"운행종료","bsNm":"운행종료"}],
          "arrivalError":"","updatedAt":1796000000.5}""",
    ).jsonObject

    private fun api() = mockApi { json(searchBody) }

    @Test
    fun arrivalsAreFormattedLikeTheWeb() = runTest {
        val feed = FakeLiveFeed()
        val a = api()
        val store = StopStore("7001", feed, a.api, backgroundScope)
        store.start()
        runCurrent()
        assertEquals(LiveTarget.Stop("7001"), feed.opened.single().target)
        feed.opened.single().push(stopBody)
        awaitEngine { store.state.value.name == "Alpha" && store.state.value.loaded }
        val s = store.state.value
        assertTrue(s.loaded)
        assertNull(s.arrivalError)
        assertEquals("Alpha", s.name) // exact bsId match, not the prefix hit
        val (normal, soon, pre, ended) = s.arrivals

        assertEquals("4분", normal.etaText)
        assertEquals("3정거장 전", normal.stopsLeftText)
        assertEquals(4, normal.minutes)
        assertEquals(true, normal.lowFloor)
        assertFalse(normal.express)
        assertFalse(normal.estimated)

        assertEquals("곧 도착", soon.etaText)
        assertTrue(soon.express) // routeTCd 7 of the passing route, not the number shape
        assertEquals(Region.Unknown, soon.region)

        assertEquals("14:34 출발", pre.etaText)
        assertEquals("기점 출발 전", pre.stopsLeftText)
        assertTrue(pre.preDeparture)
        assertTrue(pre.estimated)
        assertEquals(Region.Yeongcheon, pre.region)

        assertEquals("운행종료", ended.etaText)
        assertTrue(ended.serviceEnded)
        assertEquals("", ended.stopsLeftText)
    }

    @Test
    fun arrivalErrorIsSurfaced() = runTest {
        val feed = FakeLiveFeed()
        val store = StopStore("7001", feed, api().api, backgroundScope, name = "Seeded")
        store.start()
        runCurrent()
        feed.opened.single().push(
            Json.parseToJsonElement("""{"bsId":"7001","routes":[],"arrivals":[],"arrivalError":"upstream down"}""").jsonObject,
        )
        runCurrent()
        assertEquals("upstream down", store.state.value.arrivalError)
        assertEquals("Seeded", store.state.value.name)
        assertTrue(store.state.value.arrivals.isEmpty())
    }

    @Test
    fun stopClosesAndRestartReopens() = runTest {
        val feed = FakeLiveFeed()
        val store = StopStore("7001", feed, api().api, backgroundScope)
        store.start()
        store.start()
        runCurrent()
        assertEquals(1, feed.opened.size)
        store.stop()
        store.stop()
        assertTrue(feed.opened[0].closed)
        store.start()
        runCurrent()
        assertEquals(2, feed.opened.size)
        assertFalse(feed.opened[1].closed)
    }

    @Test
    fun nameFallsBackToTheCatalogWhenTheSearchMissesTheStop() = runTest {
        val feed = FakeLiveFeed()
        val a = mockApi { req ->
            if (req.url.encodedPath.endsWith("/catalog")) json("""[["7000","Other",35,128],["7001","Alpha",35.1,128.1]]""")
            else json("""{"ready":true,"stops":[{"bsId":"70010","bsNm":"Prefix hit","lat":35,"lng":128,"wincId":"","routes":""}]}""")
        }
        val store = StopStore("7001", feed, a.api, backgroundScope)
        store.start()
        awaitEngine { store.state.value.name != null }
        assertEquals("Alpha", store.state.value.name)
        assertTrue(a.requests.any { it.url.encodedPath.endsWith("/api/stops/catalog") })
    }
}
