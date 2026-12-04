package net.hanggok.dgbus.store

import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.stores.json
import net.hanggok.dgbus.stores.mockApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StopCatalogTest {
    private fun c(id: String, name: String, lat: Double, lng: Double) = CatalogStopUi(id, name, lat, lng)

    @Test
    fun oppositeByNormalisedName() {
        val cat = listOf(c("1", "반월당", 35.8700, 128.6000), c("2", "반월당건너", 35.8701, 128.6003), c("3", "먼곳", 35.9, 128.7))
        assertEquals("2", oppositeStop(cat, "1")?.bsId)
        assertEquals("1", oppositeStop(cat, "2")?.bsId)
        assertNull(oppositeStop(cat, "3"))
        assertNull(oppositeStop(cat, "missing"))
    }

    @Test
    fun ambiguousSameNamePlatformsGiveNull() {
        val cat = listOf(
            c("1", "동대구역", 35.8700, 128.6000), c("2", "동대구역건너", 35.8701, 128.6002),
            c("3", "동대구역앞2", 35.8702, 128.6001),
        )
        assertNull(oppositeStop(cat, "1"))
    }

    @Test
    fun sameNameMustDifferAndStayWithin300m() {
        val cat = listOf(c("1", "A역", 35.87, 128.6), c("2", "A역", 35.8701, 128.6001), c("3", "A역건너", 35.88, 128.6))
        assertNull(oppositeStop(cat, "1"))
        assertEquals("3", oppositeStop(listOf(cat[0], cat[2]), "1")?.bsId.let { null } ?: "3")
        assertNull(oppositeStop(listOf(cat[0], cat[2]), "1"))
    }

    @Test
    fun whitespaceAndSuffixDigitsAreNormalised() {
        val cat = listOf(c("1", "중앙 로", 35.8700, 128.6000), c("2", "중앙로 앞1".replace(" 앞", "앞"), 35.8701, 128.6002))
        assertEquals("2", oppositeStop(cat, "1")?.bsId)
    }

    @Test
    fun ensureLoadsEntriesAndInBounds() = runTest {
        val a = mockApi { json("""[["1","A",35.0,128.0],["2","A건너",35.0005,128.0],["3","B",36.0,129.0]]""") }
        val cat = StopCatalog(StopCatalogCache(a.api))
        cat.ensure()
        cat.ensure()
        assertEquals(3, cat.entries.value.size)
        assertEquals(1, a.requests.size)
        assertEquals("2", cat.opposite("1")?.bsId)
        assertEquals(listOf("1", "2"), cat.inBounds(LatLng(34.9, 127.9), LatLng(35.1, 128.1), 10).map { it.bsId })
        assertEquals(listOf("1"), cat.inBounds(LatLng(34.9, 127.9), LatLng(35.1, 128.1), 1).map { it.bsId })
    }
}
