package net.hanggok.dgbus.store

import com.russhwolf.settings.MapSettings
import net.hanggok.dgbus.Region
import kotlin.test.Test
import kotlin.test.assertEquals

class StoresTest {
    private fun route(id: String, region: Region = Region.Daegu) =
        Favorite(id, FavoriteKind.Route, "title $id", "sub", region)

    private fun FavoritesStore.ids() = items.value.map { it.id }

    @Test
    fun favoritesPersistAcrossInstances() {
        val settings = MapSettings()
        val a = FavoritesStore(settings)
        a.add(route("r1"))
        a.add(Favorite("s1", FavoriteKind.Stop, "정류장", region = Region.Yeongcheon))
        val b = FavoritesStore(settings)
        assertEquals(listOf("r1", "s1"), b.ids())
        assertEquals(Region.Yeongcheon, b.items.value[1].region)
        assertEquals(null, b.items.value[1].subtitle)
    }

    @Test
    fun addDedupesById() {
        val store = FavoritesStore(MapSettings())
        store.add(route("r1"))
        store.add(route("r2"))
        store.add(route("r1").copy(title = "renamed"))
        assertEquals(listOf("r1", "r2"), store.ids())
        assertEquals("renamed", store.items.value[0].title)
    }

    @Test
    fun removeAndMove() {
        val settings = MapSettings()
        val store = FavoritesStore(settings)
        listOf("a", "b", "c", "d").forEach { store.add(route(it)) }
        store.move(0, 2)
        assertEquals(listOf("b", "c", "a", "d"), store.ids())
        store.move(3, 0)
        assertEquals(listOf("d", "b", "c", "a"), store.ids())
        store.move(1, 9)
        store.move(-1, 0)
        assertEquals(listOf("d", "b", "c", "a"), store.ids())
        store.remove("b")
        store.remove("missing")
        assertEquals(listOf("d", "c", "a"), store.ids())
        assertEquals(listOf("d", "c", "a"), FavoritesStore(settings).ids())
    }

    @Test
    fun corruptFavoritesStartEmpty() {
        val settings = MapSettings("favorites" to "{not json")
        assertEquals(emptyList(), FavoritesStore(settings).items.value)
    }

    @Test
    fun themeDefaultsToSystemAndPersists() {
        val settings = MapSettings()
        val store = SettingsStore(settings)
        assertEquals(ThemePref.System, store.theme.value)
        store.setTheme(ThemePref.Dark)
        assertEquals(ThemePref.Dark, store.theme.value)
        assertEquals(ThemePref.Dark, SettingsStore(settings).theme.value)
    }

    @Test
    fun unknownStoredThemeFallsBackToSystem() {
        assertEquals(ThemePref.System, SettingsStore(MapSettings("theme" to "Sepia")).theme.value)
    }

    @Test
    fun anEntryThatDoesNotDecodeIsSkippedAndTheRestStays() {
        val raw = """[{"id":"r1","kind":"Route","title":"401"},
            {"id":"x","kind":"Train","title":"unknown kind"},
            {"id":"s1","kind":"Stop","title":"정류장","region":"Yeongcheon"},
            {"kind":"Stop","title":"no id"}]"""
        val settings = MapSettings("favorites" to raw)
        val store = FavoritesStore(settings)
        assertEquals(listOf("r1", "s1"), store.ids())
        store.add(route("r2"))
        assertEquals(listOf("r1", "s1", "r2"), FavoritesStore(settings).ids())
    }

    @Test
    fun concurrentChangesLeaveTheStoredCopyEqualToMemory() {
        repeat(30) {
            val settings = MapSettings()
            val store = FavoritesStore(settings)
            val threads = List(8) { t ->
                Thread { repeat(25) { n -> store.add(route("t$t-$n")) } }
            }
            threads.forEach { it.start() }
            threads.forEach { it.join() }
            assertEquals(200, store.items.value.size)
            assertEquals(store.items.value, FavoritesStore(settings).items.value)
        }
    }
}
