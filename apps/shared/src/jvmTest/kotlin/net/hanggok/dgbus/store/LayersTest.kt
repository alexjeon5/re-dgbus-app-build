package net.hanggok.dgbus.store

import com.russhwolf.settings.MapSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LayersTest {
    @Test
    fun defaultsEqualTheWebList() {
        val l = SettingsStore(MapSettings()).layers.value
        assertEquals(MapLayers(), l)
        assertTrue(l.stops && l.nearby && l.tail && l.detect && l.rideAlert && l.cluster && l.expressHi && l.approachSort)
        assertTrue(l.showVno && l.showSpeed && l.showNextBus && l.showNextStop)
        assertEquals(false, l.names || l.followMe || l.strip || l.stopHi || l.vehType || l.showStopNo || l.showLiveTime || l.showAway)
    }

    @Test
    fun roundTripWithWebKeyNames() {
        val prefs = MapSettings()
        val a = SettingsStore(prefs)
        a.setLayer(LayerKey.FollowMe, true)
        a.setLayer(LayerKey.Stops, false)
        a.setLayer(LayerKey.ShowAway, true)
        val saved = Json.parseToJsonElement(prefs.getString("layers", "")).jsonObject
        assertEquals(LayerKey.entries.size, saved.size)
        assertEquals(true, saved.getValue("followMe").jsonPrimitive.boolean)
        assertEquals(false, saved.getValue("stops").jsonPrimitive.boolean)
        val b = SettingsStore(prefs).layers.value
        assertEquals(MapLayers(stops = false, followMe = true, showAway = true), b)
    }

    @Test
    fun everyKeyReadsAndWritesItsOwnField() {
        for (k in LayerKey.entries) {
            val on = MapLayers().get(k)
            val l = MapLayers().with(k, !on)
            assertEquals(!on, l.get(k), k.name)
            assertEquals(LayerKey.entries.filter { it != k }.map { MapLayers().get(it) }, LayerKey.entries.filter { it != k }.map { l.get(it) }, k.name)
        }
    }

    @Test
    fun unknownKeysIgnoredMissingKeysDefault() {
        val prefs = MapSettings("layers" to """{"names":true,"bogus":true,"stops":"yes","tail":false}""")
        assertEquals(MapLayers(names = true, tail = false), SettingsStore(prefs).layers.value)
    }

    @Test
    fun corruptFallsBackToDefaults() {
        assertEquals(MapLayers(), SettingsStore(MapSettings("layers" to "{oops")).layers.value)
        assertEquals(MapLayers(), SettingsStore(MapSettings("layers" to "[1,2]")).layers.value)
    }
}
