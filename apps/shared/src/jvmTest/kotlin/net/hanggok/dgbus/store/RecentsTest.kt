package net.hanggok.dgbus.store

import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals

class RecentsTest {
    private fun stop(n: Int) = RecentItem.Stop("b$n", "S$n")

    @Test
    fun sixNewestFirstDeduped() {
        val s = RecentStore()
        for (i in 1..8) s.push(stop(i))
        assertEquals((8 downTo 3).map { stop(it) }, s.items.value)
        s.push(stop(5))
        assertEquals(listOf(5, 8, 7, 6, 4, 3).map { stop(it) }, s.items.value)
        s.push(RecentItem.Route("401", "R1", "3"))
        s.push(RecentItem.Route("401", "R2", "3"))
        assertEquals(RecentItem.Route("401", "R2", "3"), s.items.value[0])
        assertEquals(1, s.items.value.count { it is RecentItem.Route })
        assertEquals(6, s.items.value.size)
    }

    @Test
    fun persistsAsWebShape() {
        val prefs = MapSettings()
        val a = RecentStore(prefs)
        a.push(stop(1))
        a.push(RecentItem.Route("401", "R1", "3"))
        assertEquals(true, prefs.getString("recentSearch", "").startsWith("""{"v":1,"items":["""))
        assertEquals(listOf(RecentItem.Route("401", "R1", "3"), stop(1)), RecentStore(prefs).items.value)
        a.remove(stop(1))
        assertEquals(listOf(RecentItem.Route("401", "R1", "3")), RecentStore(prefs).items.value)
        a.clear()
        assertEquals(emptyList(), RecentStore(prefs).items.value)
    }

    @Test
    fun corruptOrBlankIgnored() {
        assertEquals(emptyList(), RecentStore(MapSettings("recentSearch" to "nope")).items.value)
        val s = RecentStore()
        s.push(RecentItem.Stop("", "x"))
        s.push(RecentItem.Route("", "r", null))
        assertEquals(emptyList(), s.items.value)
    }
}
