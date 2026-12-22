package net.hanggok.dgbus

import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals

class ServerStoreTest {
    @Test
    fun theChoiceIsKeptAndDecidesTheAddress() {
        val prefs = MapSettings()
        val s = ServerStore(prefs, DgbusConfig(appBuild = 5))
        assertEquals(ServerId.Test, s.current.value)
        assertEquals(true, s.config.liveSocket)
        s.select(ServerId.Original)
        assertEquals("https://bus.hanggok.net", s.config.baseUrl)
        assertEquals(false, s.config.liveSocket)
        assertEquals(5, s.config.appBuild)
        assertEquals(ServerId.Original, ServerStore(prefs).current.value)
    }

    @Test
    fun anotherAddressIsUsedAsItIs() {
        val local = DgbusConfig(baseUrl = "http://127.0.0.1:8787", liveSocket = false)
        val s = ServerStore(MapSettings(), local)
        s.select(ServerId.Original)
        assertEquals(local, s.config)
    }
}
