package net.hanggok.dgbus.stores

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.store.HomeSource
import net.hanggok.dgbus.store.HomeStore
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.PositionBasis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
}
