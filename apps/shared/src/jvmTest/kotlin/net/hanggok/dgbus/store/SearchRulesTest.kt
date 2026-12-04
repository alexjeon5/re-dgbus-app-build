package net.hanggok.dgbus.store

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.stores.json
import net.hanggok.dgbus.stores.mockApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private suspend fun TestScope.settle(done: () -> Boolean) {
    repeat(300) {
        advanceUntilIdle()
        if (done()) return
        withContext(Dispatchers.Default) { delay(10) }
    }
}

class SearchRulesTest {
    private fun route(id: String, no: String, nm: String = "", tcd: String = "3", st: String = "A", ed: String = "B") =
        """{"routeId":"$id","routeNo":"$no","routeNm":"$nm","routeTCd":"$tcd","stNm":"$st","edNm":"$ed"}"""

    private fun stop(id: String, nm: String, win: String = "", routes: String = "401") =
        """{"bsId":"$id","bsNm":"$nm","lat":35.1,"lng":128.1,"wincId":"$win","routes":"$routes"}"""

    private fun api(routes: List<String>, stops: List<String>) = mockApi { r ->
        if (r.url.encodedPath == "/api/routes") json("""{"routes":[${routes.joinToString(",")}]}""")
        else json("""{"ready":true,"stops":[${stops.joinToString(",")}]}""")
    }

    @Test
    fun autoKeepsSixRouteNumbersAndEightStops() = runTest {
        val routes = (1..9).flatMap { n -> listOf(route("r$n-a", "$n"), route("r$n-b", "$n")) }
        val stops = (1..12).map { stop("s$it", "S$it") }
        val a = api(routes, stops)
        val store = SearchStore(a.api, backgroundScope)
        store.query("x", auto = true)
        settle { store.state.value.let { !it.searching && it.query == "x" } }
        val s = store.state.value
        assertEquals((1..6).map { "$it" }, s.routes.map { it.title }.distinct())
        assertEquals(12, s.routes.size)
        assertEquals(8, s.stops.size)
        assertEquals(6, groupByRouteNo(s.routes).size)
    }

    @Test
    fun fullQueryKeepsEverything() = runTest {
        val a = api((1..9).map { route("r$it", "$it") }, (1..12).map { stop("s$it", "S$it") })
        val store = SearchStore(a.api, backgroundScope)
        store.query("x")
        settle { !store.state.value.searching }
        assertEquals(9, store.state.value.routes.size)
        assertEquals(12, store.state.value.stops.size)
    }

    @Test
    fun debounceIs150ms() = runTest {
        val a = api(listOf(route("r1", "401")), emptyList())
        val store = SearchStore(a.api, backgroundScope)
        store.query("401", auto = true)
        advanceTimeBy(149)
        runCurrent()
        assertTrue(a.requests.isEmpty())
        advanceTimeBy(2)
        runCurrent()
        settle { !store.state.value.searching }
        assertEquals(2, a.requests.size)
    }

    @Test
    fun exactNumberOpensAllBranches() = runTest {
        val a = api(listOf(route("r1", "401", "401(덕곡방면)"), route("r2", "401", "401(상행)"), route("r3", "4011")), listOf(stop("s1", "Alpha")))
        val store = SearchStore(a.api, backgroundScope)
        val action = store.submitNow("401")
        assertIs<SearchAction.OpenRoute>(action)
        assertEquals(listOf("r1", "r2"), action.branches.map { it.id })
        assertEquals(listOf("덕곡방면", "상행"), action.branches.map { it.branchLabel })
    }

    @Test
    fun singleRouteNumberWithoutStopsOpensRoute() = runTest {
        val a = api(listOf(route("r1", "급행1", tcd = "1"), route("r2", "급행1", tcd = "1")), emptyList())
        val store = SearchStore(a.api, backgroundScope)
        val action = store.submitNow("급행")
        assertIs<SearchAction.OpenRoute>(action)
        assertEquals(2, action.branches.size)
    }

    @Test
    fun singleRouteNumberWithStopsShowsResults() = runTest {
        val a = api(listOf(route("r1", "401")), listOf(stop("s1", "Alpha")))
        assertEquals(SearchAction.Results, SearchStore(a.api, backgroundScope).submitNow("al"))
    }

    @Test
    fun singleStopOnlyOpensStop() = runTest {
        val a = api(emptyList(), listOf(stop("s1", "Alpha", win = "12345", routes = "401, 급행1")))
        val action = SearchStore(a.api, backgroundScope).submitNow("alpha")
        assertIs<SearchAction.OpenStop>(action)
        assertEquals("s1", action.hit.id)
        assertEquals("12345", action.hit.wincId)
        assertEquals("401, 급행1", action.hit.routesText)
    }

    @Test
    fun twoStopsOrNothingShowResults() = runTest {
        val two = api(emptyList(), listOf(stop("s1", "A"), stop("s2", "B")))
        assertEquals(SearchAction.Results, SearchStore(two.api, backgroundScope).submitNow("x"))
        val none = api(emptyList(), emptyList())
        assertEquals(SearchAction.Results, SearchStore(none.api, backgroundScope).submitNow("x"))
    }

    @Test
    fun submitUsesTheShownResult() = runTest {
        val a = api(listOf(route("r1", "401"), route("r2", "401")), emptyList())
        val store = SearchStore(a.api, backgroundScope)
        assertEquals(SearchAction.Results, store.submit("401"))
        settle { store.state.value.let { !it.searching && it.routes.isNotEmpty() } }
        assertIs<SearchAction.OpenRoute>(store.submit("401"))
    }

    @Test
    fun newHitFields() = runTest {
        val a = api(
            listOf(
                route("r1", "급행1", "급행1", "1"), route("r2", "5", tcd = "G", st = "X", ed = "X"),
                route("r3", "6", tcd = "Y"), route("r4", "7", tcd = "C"), route("r5", "8", tcd = "93"),
                """{"routeId":"r6","routeNo":"9","routeTCd":"3","stNm":"P","roundTrip":{"dir":"0","turnSeq":5}}""",
            ),
            emptyList(),
        )
        val store = SearchStore(a.api, backgroundScope)
        store.query("x")
        settle { !store.state.value.searching && store.state.value.routes.isNotEmpty() }
        val r = store.state.value.routes
        assertEquals(listOf("급행", "경산", "영천", "칠곡", "영천", "간선"), r.map { it.typeLabel })
        assertEquals("X 순환", r[1].subtitle)
        assertEquals("A ↔ B", r[0].subtitle)
        assertEquals("P 왕복", r[5].subtitle)
        assertEquals(true, r[5].roundTrip)
        assertEquals("A", r[0].startName)
        assertEquals("B", r[0].endName)
        assertEquals(Region.Gyeongsan, r[1].region)
    }

    @Test
    fun routeTypeFallbacksByNumber() {
        assertEquals("지선", routeTypeLabel("수성1", null))
        assertEquals("직행", routeTypeLabel("직행3", "x"))
        assertEquals("순환", routeTypeLabel("순환1", null))
        assertEquals("간선", routeTypeLabel("401", null))
        assertEquals("", branchLabelOf("401"))
        assertEquals("a(b)", branchLabelOf("x(a(b))"))
    }
}
