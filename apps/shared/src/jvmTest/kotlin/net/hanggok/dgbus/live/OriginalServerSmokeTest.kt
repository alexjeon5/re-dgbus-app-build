package net.hanggok.dgbus.live

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import net.hanggok.dgbus.Dgbus
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.platform.PlatformDeps
import kotlin.test.Test

/** Manual smoke test of the original (v1 only) server on loopback; runs only when /repo/LIVE_SMOKE exists. */
class OriginalServerSmokeTest {
    @Test
    fun storesWorkByPolling() = runBlocking {
        if (!java.io.File("/repo/LIVE_SMOKE").exists()) return@runBlocking
        val d = Dgbus(DgbusConfig(baseUrl = "http://127.0.0.1:8787", liveSocket = false), PlatformDeps())
        val home = d.homeStore(); home.start(); home.onMapMoved(35.8920, 128.5960, 800.0)
        val route = d.routeStore("3000349000"); route.start()
        val stop = d.stopStore("7021015100"); stop.start()
        val search = d.searchStore(); search.query("349")
        delay(12000)
        println("O-CONN: " + d.connection.value + " AUTH " + d.auth.state.value)
        println("O-HOME: " + home.state.value.toString().take(700))
        println("O-ROUTE: " + route.state.value.toString().take(700))
        println("O-STOP: " + stop.state.value.toString().take(700))
        println("O-SEARCH: " + search.state.value.toString().take(400))
        println("O-ERR: " + net.hanggok.dgbus.store.lastSwiftSafeError)
        d.close()
    }
}
