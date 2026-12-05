package net.hanggok.dgbus.store

import com.russhwolf.settings.MapSettings
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.model.LatLng
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FavoritesV2Test {
    private fun ids(s: FavoritesStore) = s.items.value.map { it.id }

    @Test
    fun oldPersistedJsonLoads() {
        val raw = """[{"id":"s1","kind":"Stop","title":"정류장","subtitle":"x","region":"Daegu"},{"id":"r1","kind":"Route","title":"401","region":"Daegu"}]"""
        val s = FavoritesStore(MapSettings("favorites" to raw))
        assertEquals(listOf("s1", "r1"), ids(s))
        assertEquals("", s.items.value[0].alias)
        assertEquals(emptyList(), s.items.value[0].routes)
        assertTrue(s.isStopFav("s1"))
    }

    @Test
    fun toggleStopAndRoute() {
        val prefs = MapSettings()
        val s = FavoritesStore(prefs)
        assertTrue(s.toggleStop("7001", "Alpha", 35.1, 128.1))
        assertTrue(s.isStopFav("7001"))
        assertEquals("7001", s.items.value[0].id)
        assertEquals("7001", s.items.value[0].bsId)
        assertTrue(s.toggleRoute("401", "R1", "3", "0"))
        assertEquals("route:401", s.items.value[1].id)
        assertEquals(Region.Daegu, s.items.value[1].region)
        assertTrue(s.isRouteFav("401"))
        assertEquals(listOf("7001", "route:401"), ids(FavoritesStore(prefs)))
        assertFalse(s.toggleStop("7001", "Alpha", null, null))
        assertFalse(s.toggleRoute("401", "R1", "3", null))
        assertFalse(s.isStopFav("7001"))
        assertFalse(s.isRouteFav("401"))
        assertEquals(emptyList(), s.items.value)
    }

    @Test
    fun updateAliasAndRoutes() {
        val s = FavoritesStore(MapSettings())
        s.toggleStop("7001", "Alpha", 35.0, 128.0)
        s.toggleRoute("401", "R1", "3", null)
        s.update("7001", alias = "1234567890123456", routes = listOf("401", "", "401", "급행1"))
        val f = s.items.value[0]
        assertEquals("123456789012", f.alias)
        assertEquals(listOf("401", "급행1"), f.routes)
        s.update("route:401", alias = "nope")
        assertEquals("", s.items.value[1].alias)
        s.update("7001", alias = "집")
        assertEquals(listOf("401", "급행1"), s.items.value[0].routes)
    }

    @Test
    fun sortIsPersisted() {
        val prefs = MapSettings()
        val s = FavoritesStore(prefs)
        assertEquals(FavSort.Near, s.sort.value)
        s.setSort(FavSort.Custom)
        assertEquals(FavSort.Custom, FavoritesStore(prefs).sort.value)
        assertEquals("custom", prefs.getString("favSort", ""))
    }

    @Test
    fun moveNeverCrossesKinds() {
        val s = FavoritesStore(MapSettings())
        s.toggleStop("s1", "a", null, null)
        s.toggleRoute("1", "R", "3", null)
        s.toggleStop("s2", "b", null, null)
        s.move(0, 1)
        assertEquals(listOf("s1", "route:1", "s2"), ids(s))
        s.move(0, 2)
        assertEquals(listOf("route:1", "s2", "s1"), ids(s))
        s.moveFav("s1", -1)
        assertEquals(listOf("route:1", "s1", "s2"), ids(s))
        s.moveFav("route:1", 1)
        assertEquals(listOf("route:1", "s1", "s2"), ids(s))
        s.moveFav("s2", 1)
        assertEquals(listOf("route:1", "s1", "s2"), ids(s))
        s.toggleRoute("2", "R2", "3", null)
        s.moveFav("route:1", 1)
        assertEquals(listOf("route:2", "s1", "s2", "route:1"), ids(s))
    }

    private fun stop(id: String, lat: Double?, lng: Double?) = Favorite(id, FavoriteKind.Stop, id, bsId = id, lat = lat, lng = lng)

    @Test
    fun sortNearByDistance() {
        val favs = listOf(stop("far", 35.90, 128.60), stop("none", null, null), stop("near", 35.8715, 128.6015), stop("mid", 35.88, 128.60))
        assertEquals(listOf("near", "mid", "far", "none"), sortStopFavs(favs, 35.8714, 128.6014, FavSort.Near).map { it.id })
        assertEquals(favs.map { it.id }, sortStopFavs(favs, 35.8714, 128.6014, FavSort.Custom).map { it.id })
        assertEquals(favs.map { it.id }, sortStopFavs(favs, null, null, FavSort.Near).map { it.id })
        val ties = listOf(stop("a", null, null), stop("b", null, null))
        assertEquals(listOf("a", "b"), sortStopFavs(ties, 35.0, 128.0, FavSort.Near).map { it.id })
    }

    @Test
    fun resortThreshold() {
        val a = LatLng(35.8714, 128.6014)
        assertFalse(shouldResort(a, LatLng(35.8718, 128.6014)))
        assertTrue(shouldResort(a, LatLng(35.8730, 128.6014)))
        assertTrue(shouldResort(null, a))
        assertTrue(shouldResort(a, null))
        assertFalse(shouldResort(null, null))
        assertNull(null)
    }
}
