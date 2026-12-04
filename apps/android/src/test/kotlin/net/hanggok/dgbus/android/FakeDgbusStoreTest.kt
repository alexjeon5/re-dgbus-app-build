package net.hanggok.dgbus.android

import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.AuthState
import net.hanggok.dgbus.ConnectionState
import net.hanggok.dgbus.Dgbus
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.PlatformDeps
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.ThemePref
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeDgbusStoreTest {
    private fun createDgbus(): Dgbus = Dgbus(
        config = DgbusConfig(),
        platform = PlatformDeps(null),
    )

    @Test
    fun route649HasAtLeast15StopsAndVehicles() {
        val dgbus = createDgbus()
        val routeStore = dgbus.routeStore("649")
        val state = routeStore.state.value

        assertEquals("649", state.routeNo)
        assertEquals(Region.Daegu, state.region)
        assertTrue("Expected >= 15 stops, got ${state.stops.size}", state.stops.size >= 15)
        assertTrue("Expected >= 3 vehicles, got ${state.vehicles.size}", state.vehicles.size >= 3)
        assertTrue("Expected branch chips", state.branches.size >= 2)

        routeStore.selectBranch("1")
        assertTrue(routeStore.state.value.branches.any { it.routeTCd == "1" && it.selected })
    }

    @Test
    fun homeStoreEmitsNearbyStopsAndMultiRegionBuses() {
        val dgbus = createDgbus()
        val home = dgbus.homeStore().state.value

        assertTrue("Expected >= 6 nearby stops", home.nearbyStops.size >= 6)
        assertTrue("Expected >= 12 buses", home.buses.size >= 12)
        assertEquals(
            setOf(Region.Daegu, Region.Gyeongsan, Region.Yeongcheon),
            home.buses.map { it.region }.toSet(),
        )
        assertTrue("Expected at least one express bus", home.buses.any { it.express })
    }

    @Test
    fun stopFavoritesSearchSettingsAndAuthWork() = runTest {
        val dgbus = createDgbus()

        assertEquals(ConnectionState.Live, dgbus.connection.value)
        assertEquals(AuthState.NotRequired, dgbus.auth.state.value)
        assertEquals("https://test.hanggok.net/login", dgbus.auth.loginUrl())

        val favorites = dgbus.favorites.items.value
        assertTrue("Expected >= 2 seeded favorites", favorites.size >= 2)
        val firstFavStopId = favorites.first().bsId!!
        val stopState = dgbus.stopStore(firstFavStopId).state.value
        assertTrue("Expected arrival rows for favorite stop", stopState.arrivals.isNotEmpty())
        assertTrue("Expected seeded favorite stop to be marked favorited", stopState.favorited)

        val search = dgbus.searchStore()
        search.query("649")
        assertTrue(search.state.value.hits.any { it.routeId == "649" })

        assertEquals(ThemePref.System, dgbus.settings.theme.value)
        dgbus.settings.setTheme(ThemePref.Dark)
        assertEquals(ThemePref.Dark, dgbus.settings.theme.value)

        val loginResult = dgbus.auth.completeLogin("dgbus://auth?token=test")
        assertTrue(loginResult.isSuccess)
        assertTrue(dgbus.auth.state.value is AuthState.Authenticated)

        dgbus.auth.logout()
        assertEquals(AuthState.NeedsLogin, dgbus.auth.state.value)
    }
}
