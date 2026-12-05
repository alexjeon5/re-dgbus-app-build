package net.hanggok.dgbus.stores

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.store.SearchKind
import net.hanggok.dgbus.store.SearchStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The mock engine answers on a real thread, outside the virtual clock: advance virtual time
 * (debounce) and give real time to the engine until [done] holds.
 */
private suspend fun TestScope.settle(done: () -> Boolean) {
    repeat(300) {
        advanceUntilIdle()
        if (done()) return
        withContext(Dispatchers.Default) { delay(10) }
    }
}

class SearchStoreTest {
    private val routes = """{"routes":[{"routeId":"R7","routeNo":"급행1","routeTCd":"7","stNm":"A","edNm":"B"},
        {"routeId":"R1","routeNo":"401","routeTCd":"3","stNm":"C","edNm":"C"}]}"""
    private val stops = """{"ready":true,"stops":[{"bsId":"7001","bsNm":"Alpha","lat":35,"lng":128,"wincId":"","routes":"401,급행1"}]}"""

    @Test
    fun debouncesAndSearchesBothInParallel() = runTest {
        val a = mockApi { req -> if (req.url.encodedPath == "/api/routes") json(routes) else json(stops) }
        val store = SearchStore(a.api, backgroundScope)
        store.query("4")
        advanceTimeBy(100)
        store.query("40")
        advanceTimeBy(100)
        store.query("401")
        assertTrue(store.state.value.searching)
        advanceTimeBy(149)
        runCurrent()
        assertTrue(a.requests.isEmpty())
        advanceTimeBy(2)
        runCurrent()
        settle { !store.state.value.searching }
        assertEquals(setOf("/api/routes", "/api/stops/search"), a.requests.map { it.url.encodedPath }.toSet())
        assertEquals(setOf("401"), a.requests.map { it.url.parameters["q"] }.toSet())

        val s = store.state.value
        assertEquals("401", s.query)
        assertEquals(false, s.searching)
        assertNull(s.error)
        assertEquals(listOf("R7", "R1"), s.routes.map { it.id })
        assertEquals(listOf(true, false), s.routes.map { it.express })
        assertEquals("A ↔ B", s.routes[0].subtitle)
        assertEquals(SearchKind.Route, s.routes[0].kind)
        assertEquals("Alpha", s.stops.single().title)
        assertEquals("401,급행1", s.stops.single().subtitle)
        assertEquals(SearchKind.Stop, s.stops.single().kind)
    }

    @Test
    fun blankQueryClearsAndCancelsPending() = runTest {
        val a = mockApi { req -> if (req.url.encodedPath == "/api/routes") json(routes) else json(stops) }
        val store = SearchStore(a.api, backgroundScope)
        store.query("401")
        settle { !store.state.value.searching }
        assertEquals(2, store.state.value.routes.size)
        store.query("   ")
        assertEquals("", store.state.value.query)
        assertTrue(store.state.value.routes.isEmpty())
        store.query("55")
        store.query("")
        advanceUntilIdle()
        assertEquals(2, a.requests.size) // only the first search went out
        assertTrue(store.state.value.routes.isEmpty())
    }

    @Test
    fun oneFailureKeepsTheOtherResult() = runTest {
        val a = mockApi { req ->
            if (req.url.encodedPath == "/api/routes") respond("""{"error":"down"}""", HttpStatusCode.BadGateway) else json(stops)
        }
        val store = SearchStore(a.api, backgroundScope)
        store.query("alpha")
        settle { !store.state.value.searching }
        val s = store.state.value
        assertNotNull(s.error)
        assertTrue(s.routes.isEmpty())
        assertEquals(1, s.stops.size)
        assertEquals(false, s.searching)
    }
}
