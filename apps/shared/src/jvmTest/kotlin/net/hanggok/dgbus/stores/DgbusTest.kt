package net.hanggok.dgbus.stores

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.ConnectionState
import net.hanggok.dgbus.Dgbus
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.auth.AuthManager
import net.hanggok.dgbus.auth.AuthState
import net.hanggok.dgbus.platform.PlatformDeps
import net.hanggok.dgbus.platform.SecureStore
import net.hanggok.dgbus.store.FavoritesStore
import net.hanggok.dgbus.store.SettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DgbusTest {
    private val config = DgbusConfig(baseUrl = "https://example.test")

    @Test
    fun productionWiringBuildsWithoutNetwork() {
        val dgbus = Dgbus(DgbusConfig(), PlatformDeps())
        assertIs<AuthState.NotRequired>(dgbus.auth.state.value) // open test host
        assertEquals(ConnectionState.Connecting, dgbus.connection.value) // nothing subscribed yet
        assertTrue(dgbus.favorites.items.value.isEmpty())
        dgbus.homeStore()
        dgbus.routeStore("3000326000")
        dgbus.stopStore("7001")
        dgbus.searchStore()
    }

    @Test
    fun storesShareTheFeedAndConnection() = runTest {
        val feed = FakeLiveFeed()
        val prefs = MapSettings()
        val dgbus = Dgbus(
            AuthManager(config, SecureStore(PlatformDeps())),
            feed,
            mockApi { json("""{"routes":[],"ready":true,"stops":[]}""") }.api,
            FavoritesStore(prefs),
            SettingsStore(prefs),
            backgroundScope,
        )
        assertEquals(ConnectionState.Live, dgbus.connection.value)
        dgbus.homeStore().apply { onLocation(35.0, 128.0); start() }
        dgbus.stopStore("7001").start()
        runCurrent()
        assertEquals(2, feed.opened.size)
    }
}
