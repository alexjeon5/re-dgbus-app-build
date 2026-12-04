package net.hanggok.dgbus.stores

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.map.VisibleArea
import net.hanggok.dgbus.store.HomeStore
import net.hanggok.dgbus.store.MapLayers
import net.hanggok.dgbus.store.StopStore
import net.hanggok.dgbus.store.RouteStore
import net.hanggok.dgbus.store.nearestStops
import net.hanggok.dgbus.model.CatalogEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeStopFixRoundTest {
    private fun TestScope.activeJobs() = backgroundScope.coroutineContext[Job]!!.children.count { it.isActive }

    @Test
    fun stopCancelsTheLayerWatcherAndStartRestartsIt() = runTest {
        val layers = MutableStateFlow(MapLayers())
        val store = HomeStore(FakeLiveFeed(), backgroundScope, layersSource = layers)
        store.onMapMoved(35.87, 128.60, 800.0)
        store.start()
        runCurrent()
        assertTrue(activeJobs() > 0)
        store.stop()
        runCurrent()
        assertEquals(0, activeJobs(), "no job of a stopped store stays on the shared scope")

        layers.value = MapLayers(nearby = false)
        runCurrent()
        assertFalse(store.state.value.aroundMessage.contains("꺼져"), "a stopped store ignores layer toggles")

        store.start()
        runCurrent()
        assertTrue(store.state.value.aroundMessage.contains("꺼져"), "start() watches the layers again")
        store.close()
        runCurrent()
        assertEquals(0, activeJobs())
    }

    @Test
    fun aCameraCallbackWithoutPanOrFollowDoesNotPauseMeMode() = runTest {
        val store = HomeStore(FakeLiveFeed(), backgroundScope)
        store.setMe(35.87, 128.60, 10.0)
        store.setVisibleArea(VisibleArea(35.95, 128.70, 500.0), userPanned = false, following = false)
        assertFalse(store.state.value.paused)
        store.setVisibleArea(VisibleArea(35.95, 128.70, 500.0), userPanned = true, following = false)
        assertTrue(store.state.value.paused)
        store.setVisibleArea(VisibleArea(35.87, 128.60, 500.0), userPanned = false, following = true)
        assertTrue(store.state.value.paused, "following keeps it paused")
        store.setVisibleArea(VisibleArea(35.87, 128.60, 500.0), userPanned = false, following = false)
        assertFalse(store.state.value.paused)
    }

    @Test
    fun nearStopDistancesUseTheRoundedWebText() {
        val list = nearestStops(listOf(CatalogEntry("a", "A", 35.8711, 128.6000)), 35.87, 128.60)
        assertEquals("120m", list.single().distText)
        assertEquals(122, list.single().distM)
    }

    @Test
    fun stopCancelsTheRouteContextCollector() = runTest {
        val api = mockApi { json("{}") }
        val route = RouteStore("3000326000", FakeLiveFeed(), api.api, backgroundScope)
        val store = StopStore("7001", FakeLiveFeed(), api.api, backgroundScope)
        store.setRouteContext(route)
        runCurrent()
        assertTrue(activeJobs() > 0)
        store.stop()
        runCurrent()
        assertEquals(0, activeJobs(), "the route collector and timetable jobs end with stop()")
    }
}
