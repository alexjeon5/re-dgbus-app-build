package net.hanggok.dgbus.live

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import net.hanggok.dgbus.Dgbus
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.platform.PlatformDeps
import kotlin.test.Test

/** Manual smoke test against the real test server; runs only with -Dlive=1. */
class LiveSmokeTest {
    @Test
    fun liveStores() = runBlocking {
        if (!java.io.File("/repo/LIVE_SMOKE").exists()) return@runBlocking
        val d = Dgbus(DgbusConfig(), PlatformDeps())
        val home = d.homeStore(); home.start(); home.onMapMoved(35.8920, 128.5960, 800.0)
        val route = d.routeStore("3000349000"); route.start()
        val stop = d.stopStore("7021015100"); stop.start()
        val search = d.searchStore(); search.query("349")
        delay(8000)
        for (i in 0 until 5) { try { route.updateMe(35.8924 + i * 0.0003, 128.5960); stop.toString() } catch (t: Throwable) { println("UPDATEME-THROW: " + t.stackTraceToString().take(3000)) }; delay(500) }
        try { route.updateMe(null, null) } catch (t: Throwable) { println("UPDATEME-NULL-THROW: " + t.stackTraceToString().take(2000)) }
        delay(2000)
        println("HOME: " + home.state.value.toString().take(1500))
        println("ROUTE: " + route.state.value.toString().take(3000))
        println("STOP: " + stop.state.value.toString().take(2500))
        println("SEARCH: " + search.state.value.toString().take(1500))
        println("CONN: " + d.connection.value)
        home.stop(); route.stop(); stop.stop()
    }
}
