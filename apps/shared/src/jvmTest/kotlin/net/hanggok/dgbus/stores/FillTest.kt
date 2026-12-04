package net.hanggok.dgbus.stores

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.store.RouteStore
import net.hanggok.dgbus.store.SearchKind
import net.hanggok.dgbus.store.SearchStore
import net.hanggok.dgbus.store.SeqKind
import net.hanggok.dgbus.model.CatalogEntry
import net.hanggok.dgbus.store.nearestStops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FillTest {
    private val info = """{"routeId":"3000326000","stops":{"0":[{"bsId":"7001","bsNm":"Alpha","seq":1,"lat":35.1,"lng":128.1},
        {"bsId":"7002","bsNm":"Beta","seq":2,"lat":35.2,"lng":128.2},{"bsId":"7003","bsNm":"Gamma","seq":3,"lat":35.3,"lng":128.3}],
        "1":[{"bsId":"7003","bsNm":"Gamma","seq":1,"lat":35.3,"lng":128.3}]},"lines":{}}"""

    private val snap = """{"routeId":"3000326000","updatedAt":1.0,"mode":"precise","message":"","vehicles":[
        {"id":"a","routeId":"3000326000","routeNo":"401","moveDir":"0","co":"dg","stopPos":[35.1,128.1],"seq":1},
        {"id":"b","routeId":"3000326000","routeNo":"401","moveDir":"0","co":"dg","chunks":[{"posNo":1,"dstBsSeq":2,"v":[[35.15,128.15]]}]},
        {"id":"c","routeId":"3000326000","routeNo":"401","moveDir":"1","co":"dg","stopPos":[35.3,128.3],"seq":1}],
        "branches":{"3000326000":{"mode":"precise","message":""}}}"""

    private fun api() = mockApi { r ->
        if (r.url.encodedPath == "/api/routes") {
            json("""{"routes":[{"routeId":"3000326000","routeNo":"401","routeNm":"401(덕곡방면(서촌로경유-상행))","routeTCd":"3"},{"routeId":"9","routeNo":"401","routeTCd":"G"}]}""")
        } else json(info)
    }

    @Test
    fun vehiclesSitOnTheirStopPerDirectionAndPassedFollowsTheFollowedBus() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("3000326000", feed, api().api, backgroundScope, routeNoHint = "401")
        store.start()
        awaitEngine { store.state.value.stops.isNotEmpty() && store.state.value.branches.isEmpty() }
        feed.opened.single().push(Json.parseToJsonElement(snap).jsonObject)
        awaitEngine { store.state.value.branches.singleOrNull()?.routeTCd == "3" }
        val s = store.state.value
        val dir0 = s.stops.getValue("0")
        assertEquals(listOf("a"), dir0[0].hereIds)
        assertTrue(dir0[0].vehicleHere)
        assertEquals(listOf("b"), dir0[1].nextIds)
        assertTrue(dir0[1].vehicleNext && !dir0[1].vehicleHere)
        assertTrue(dir0[2].hereIds.isEmpty() && dir0[2].nextIds.isEmpty())
        assertEquals(listOf("c"), s.stops.getValue("1")[0].hereIds)
        val byId = s.vehicles.associateBy { it.id }
        assertEquals(SeqKind.At, byId.getValue("a").seqKind)
        assertEquals(SeqKind.Next, byId.getValue("b").seqKind)
        assertEquals("7002", byId.getValue("b").stopBsId)
        assertEquals("401", s.routeNo)
        assertEquals(Region.Daegu, s.region)
        assertEquals("덕곡방면(서촌로경유-상행)", s.branches.single().label)
        assertTrue(dir0.none { it.passed })

        store.follow("b")
        val after = store.state.value
        assertEquals("b", after.followedId)
        assertEquals(listOf(true, false, false), after.stops.getValue("0").map { it.passed })
        assertFalse(after.stops.getValue("1")[0].passed)
        store.follow(null)
        assertTrue(store.state.value.stops.getValue("0").none { it.passed })
    }

    @Test
    fun nearestStopsKeepsOnlyThe300mRingNearestFirst() {
        val catalog = listOf(
            CatalogEntry("far", "Far", 35.8800, 128.6000),
            CatalogEntry("b", "B", 35.8714, 128.6014),
            CatalogEntry("a", "A", 35.87055, 128.6014),
        )
        val near = nearestStops(catalog, 35.8700, 128.6014)
        assertEquals(listOf("a", "b"), near.map { it.bsId })
        assertTrue(near[0].distM in 55..65, "got ${near[0].distM}")
        assertEquals(net.hanggok.dgbus.store.Fmt.fmtDist(near[0].distM.toDouble()), near[0].distText)
    }

    @Test
    fun searchHitsCarryCoordinatesAndRouteRegion() = runTest {
        val a = mockApi { r ->
            if (r.url.encodedPath == "/api/routes") json("""{"routes":[{"routeId":"1","routeNo":"5","routeTCd":"G"},{"routeId":"2","routeNo":"9","routeTCd":"3"},{"routeId":"3","routeNo":"7","routeTCd":"C"}]}""")
            else json("""{"ready":true,"stops":[{"bsId":"7001","bsNm":"Alpha","lat":35.1,"lng":128.1,"routes":"401"}]}""")
        }
        val store = SearchStore(a.api, backgroundScope)
        store.query("x")
        awaitEngine { store.state.value.let { !it.searching && it.routes.isNotEmpty() } }
        val s = store.state.value
        assertEquals(listOf(Region.Gyeongsan, Region.Daegu, Region.Unknown), s.routes.map { it.region })
        val stop = s.stops.single()
        assertEquals(SearchKind.Stop, stop.kind)
        assertEquals(35.1, stop.lat)
        assertEquals(128.1, stop.lng)
        assertNull(s.routes[0].lat)
    }
}
