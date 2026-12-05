package net.hanggok.dgbus.stores

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import net.hanggok.dgbus.ConnectionState
import net.hanggok.dgbus.Dgbus
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.auth.AuthManager
import net.hanggok.dgbus.platform.PlatformDeps
import net.hanggok.dgbus.platform.SecureStore
import net.hanggok.dgbus.store.FavoritesStore
import net.hanggok.dgbus.store.HomeSource
import net.hanggok.dgbus.store.HomeStore
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.RouteStore
import net.hanggok.dgbus.store.SettingsStore
import net.hanggok.dgbus.store.StopStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A payload the stores cannot decode: `vehicles` is not a list. */
private val malformed = JsonObject(mapOf("mode" to JsonPrimitive("precise"), "vehicles" to JsonPrimitive("oops")))

/** What the hub emits for a refused subscription or a dropped socket. */
private fun hubError(message: String) = JsonObject(
    mapOf("mode" to JsonPrimitive("error"), "message" to JsonPrimitive(message), "vehicles" to JsonArray(emptyList())),
)

class StoreRobustnessTest {
    private val stopBody: JsonObject = Json.parseToJsonElement(
        """{"bsId":"7001","routes":[{"routeId":"R1","routeNo":"401","routeTCd":"3"}],
          "arrivals":[{"routeId":"R1","routeNo":"401","moveDir":"0","arrState":"4분","arrTime":240,"bsGap":3}],
          "arrivalError":"","updatedAt":1796000000.5}""",
    ).jsonObject

    // --- #1 a payload that does not decode must not end the collection ---

    @Test
    fun homeKeepsCollectingAfterAMalformedPayload() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.onLocation(35.87, 128.60)
        store.start()
        runCurrent()
        val sub = feed.opened.single()
        sub.push(exampleData("snap_nearby"))
        runCurrent()
        val good = store.state.value
        assertEquals(1, good.vehicles.size)

        sub.push(malformed)
        runCurrent()
        assertEquals(good, store.state.value) // the last view stays

        sub.push(withVehicles(exampleData("snap_nearby")) { it.with("id", "next") })
        runCurrent()
        assertEquals("next", store.state.value.vehicles.single().id) // still collecting
    }

    @Test
    fun homeShowsAnErrorWhenTheFirstPayloadIsMalformed() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.onLocation(35.87, 128.60)
        store.start()
        runCurrent()
        feed.opened.single().push(malformed)
        runCurrent()
        assertEquals(LiveMode.Error, store.state.value.mode)
        assertTrue(store.state.value.message.isNotBlank())
        feed.opened.single().push(exampleData("snap_nearby"))
        runCurrent()
        assertEquals(LiveMode.Precise, store.state.value.mode)
    }

    @Test
    fun routeKeepsCollectingAfterAMalformedPayload() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("3000326000", feed, mockApi { json("""{"routeId":"3000326000","stops":{},"lines":{}}""") }.api, backgroundScope)
        store.start()
        runCurrent()
        val sub = feed.opened.single()
        sub.push(malformed)
        runCurrent()
        assertEquals(LiveMode.Error, store.state.value.mode) // nothing shown yet
        sub.push(exampleData("snap_routes"))
        runCurrent()
        assertEquals(LiveMode.Precise, store.state.value.mode)
        assertEquals(1, store.state.value.vehicles.size)

        sub.push(malformed)
        runCurrent()
        assertEquals(LiveMode.Precise, store.state.value.mode) // the last view stays
        assertEquals(1, store.state.value.vehicles.size)
    }

    @Test
    fun stopKeepsCollectingAfterAMalformedPayload() = runTest {
        val feed = FakeLiveFeed()
        val store = StopStore("7001", feed, mockApi { json("""{"ready":true,"stops":[]}""") }.api, backgroundScope, name = "Alpha")
        store.start()
        runCurrent()
        val sub = feed.opened.single()
        sub.push(stopBody)
        runCurrent()
        assertEquals(1, store.state.value.arrivals.size)

        sub.push(JsonObject(mapOf("arrivals" to JsonPrimitive("oops")))) // no bsId, arrivals not a list
        runCurrent()
        assertEquals(1, store.state.value.arrivals.size) // the last arrivals stay
        assertNotNull(store.state.value.arrivalError)

        sub.push(stopBody)
        runCurrent()
        assertEquals(null, store.state.value.arrivalError)
        assertEquals(1, store.state.value.arrivals.size)
    }

    // --- hub error objects (refused subscription, dropped socket) ---

    @Test
    fun homeMapsAHubErrorToErrorMode() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.onLocation(10.0, 10.0) // outside the served area
        store.start()
        runCurrent()
        assertEquals(LiveMode.Starting, store.state.value.mode)
        feed.opened.single().push(hubError("bad_target"))
        runCurrent()
        val s = store.state.value
        assertEquals(LiveMode.Error, s.mode)
        assertEquals("bad_target", s.message)
        assertTrue(s.vehicles.isEmpty())
        assertEquals(HomeSource.Nearby, s.source)
    }

    @Test
    fun routeMapsAHubErrorToErrorMode() = runTest {
        val feed = FakeLiveFeed()
        val store = RouteStore("3000326000", feed, mockApi { json("""{"routeId":"3000326000","stops":{},"lines":{}}""") }.api, backgroundScope)
        store.start()
        runCurrent()
        feed.opened.single().push(exampleData("snap_routes"))
        runCurrent()
        feed.opened.single().push(hubError("reconnecting"))
        runCurrent()
        assertEquals(LiveMode.Error, store.state.value.mode)
        assertEquals("reconnecting", store.state.value.message)
        assertTrue(store.state.value.vehicles.isEmpty())
    }

    @Test
    fun stopMapsAHubErrorToAnArrivalErrorAndKeepsTheArrivals() = runTest {
        val feed = FakeLiveFeed()
        val store = StopStore("7001", feed, mockApi { json("""{"ready":true,"stops":[]}""") }.api, backgroundScope, name = "Alpha")
        store.start()
        runCurrent()
        val sub = feed.opened.single()
        sub.push(JsonObject(mapOf("mode" to JsonPrimitive("error"), "message" to JsonPrimitive("capacity"))))
        runCurrent()
        assertEquals("capacity", store.state.value.arrivalError)
        assertTrue(store.state.value.loaded) // an answer arrived, the screen can show the error
        sub.push(stopBody)
        runCurrent()
        assertEquals(null, store.state.value.arrivalError)
        sub.push(JsonObject(mapOf("mode" to JsonPrimitive("error"), "message" to JsonPrimitive("reconnecting"))))
        runCurrent()
        assertEquals("reconnecting", store.state.value.arrivalError)
        assertEquals(1, store.state.value.arrivals.size)
    }

    // --- #15 kind switch ---

    @Test
    fun switchingKindIgnoresViewsOfTheOldSubscription() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.onLocation(35.87, 128.60)
        store.start()
        runCurrent()
        val nearbySub = feed.opened.single()
        nearbySub.push(exampleData("snap_nearby"))
        runCurrent()
        assertEquals(HomeSource.Nearby, store.state.value.source)
        assertEquals(1, store.state.value.vehicles.size)

        store.onMapMoved(35.87, 128.60, 800.0)
        runCurrent()
        assertEquals(HomeSource.Area, store.state.value.source)
        assertTrue(store.state.value.vehicles.isEmpty())
        assertTrue(nearbySub.closed)
        assertEquals(2, feed.opened.size)
        assertEquals(net.hanggok.dgbus.LiveTarget.Area(35.87, 128.60, 800.0), feed.opened[1].target)

        // the hub's 1 s re-delivery of the old view arrives late
        nearbySub.push(exampleData("snap_nearby"))
        runCurrent()
        val s = store.state.value
        assertEquals(HomeSource.Area, s.source)
        assertTrue(s.vehicles.isEmpty())
        assertEquals(LiveMode.Starting, s.mode)

        feed.opened[1].push(exampleData("snap_area"))
        runCurrent()
        assertEquals(1, store.state.value.vehicles.size)
        assertEquals(null, store.state.value.vehicles.single().inRadius)
    }

    @Test
    fun anOldKindViewThatSlipsThroughIsDroppedBySource() = runTest {
        val feed = FakeLiveFeed()
        val store = HomeStore(feed, backgroundScope)
        store.onMapMoved(35.87, 128.60, 800.0)
        store.start()
        runCurrent()
        // a nearby-shaped view (items carry `inRadius`) under the Area source
        feed.opened.single().push(exampleData("snap_nearby"))
        runCurrent()
        assertTrue(store.state.value.vehicles.isEmpty())
        assertEquals(LiveMode.Starting, store.state.value.mode)
    }

    // --- #24 / #25 lifecycle and threads ---

    @Test
    fun storesAreClosable() = runTest {
        val feed = FakeLiveFeed()
        val home = HomeStore(feed, backgroundScope).apply { onLocation(35.0, 128.0); start() }
        val stop = StopStore("7001", feed, mockApi { json("""{"ready":true,"stops":[]}""") }.api, backgroundScope, name = "A").apply { start() }
        runCurrent()
        home.close()
        home.close()
        stop.close()
        stop.close()
        assertTrue(feed.opened.all { it.closed })
    }

    @Test
    fun concurrentStartsOpenOneSubscription() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
        withContext(Dispatchers.Default) {
            repeat(200) {
                val feed = FakeLiveFeed()
                val store = HomeStore(feed, scope)
                store.onLocation(35.0, 128.0)
                val go = CompletableDeferred<Unit>()
                val calls = List(8) { async { go.await(); store.start() } }
                go.complete(Unit)
                calls.awaitAll()
                assertEquals(1, feed.opened.size)
                assertFalse(feed.opened.single().closed)
                store.stop()
                assertTrue(feed.opened.single().closed)
            }
        }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun concurrentStartAndStopEndConsistent() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
        withContext(Dispatchers.Default) {
            repeat(200) {
                val feed = FakeLiveFeed()
                val store = HomeStore(feed, scope)
                store.onLocation(35.0, 128.0)
                val go = CompletableDeferred<Unit>()
                val calls = List(8) { i -> async { go.await(); if (i % 2 == 0) store.start() else store.stop() } }
                go.complete(Unit)
                calls.awaitAll()
                store.stop()
                // whatever interleaving happened, nothing stays open after the last stop
                assertTrue(feed.opened.all { it.closed }, "leaked subscription")
            }
        }
        } finally {
            scope.cancel()
        }
    }

    // --- Dgbus.close ---

    @Test
    fun dgbusCloseClosesTheCloseablesOnceAndEndsTheScope() = runTest {
        val closedCount = intArrayOf(0)
        val scope = CoroutineScope(SupervisorJob())
        val prefs = MapSettings()
        val dgbus = Dgbus(
            AuthManager(DgbusConfig(baseUrl = "https://example.test"), SecureStore(PlatformDeps())),
            FakeLiveFeed(),
            mockApi { json("{}") }.api,
            FavoritesStore(prefs),
            SettingsStore(prefs),
            scope,
            listOf(AutoCloseable { closedCount[0]++ }, AutoCloseable { error("boom") }),
        )
        assertEquals(ConnectionState.Live, dgbus.connection.value)
        dgbus.close()
        dgbus.close()
        assertEquals(1, closedCount[0])
        assertFalse(scope.coroutineContext[Job]!!.isActive)
    }
}
