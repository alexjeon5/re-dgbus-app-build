package net.hanggok.dgbus.android

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.screens.search.RouteOpen
import net.hanggok.dgbus.android.screens.search.SearchRow
import net.hanggok.dgbus.android.screens.search.SubmitTarget
import net.hanggok.dgbus.android.screens.search.primaryBranch
import net.hanggok.dgbus.android.screens.search.recentRows
import net.hanggok.dgbus.android.screens.search.routeOpenOf
import net.hanggok.dgbus.android.screens.search.routeSub
import net.hanggok.dgbus.android.screens.search.searchRows
import net.hanggok.dgbus.android.screens.search.stopSub
import net.hanggok.dgbus.android.screens.search.submitTarget
import net.hanggok.dgbus.store.RecentItem
import net.hanggok.dgbus.store.SearchAction
import net.hanggok.dgbus.store.SearchHit
import net.hanggok.dgbus.store.SearchKind
import net.hanggok.dgbus.store.SearchUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchScreenLogicTest {
    private fun route(id: String, no: String, branch: String = "", ends: String? = "A ↔ B", type: String = "간선") = SearchHit(
        kind = SearchKind.Route, id = id, title = no, subtitle = ends, routeTCd = "3", express = false,
        region = Region.Daegu, branchLabel = branch, typeLabel = type,
    )

    private fun stop(id: String, name: String, win: String? = null, routes: String? = null) = SearchHit(
        kind = SearchKind.Stop, id = id, title = name, subtitle = routes, routeTCd = null, express = false,
        region = Region.Unknown, wincId = win, routesText = routes,
    )

    @Test
    fun autoShowsNumberHeadsAndSubmitListsBranches() {
        val routes = listOf(route("1", "401", "덕곡방면"), route("2", "401", "범물방면"), route("3", "5"))
        val state = SearchUiState(query = "4", routes = routes, stops = listOf(stop("s1", "반월당")))
        assertEquals(listOf("h:노선", "r:401", "r:5", "h:정류장", "s:s1"), searchRows(state, auto = true).map { it.key })
        assertEquals(
            listOf("h:노선", "r:401", "b:1", "b:2", "r:5", "h:정류장", "s:s1"),
            searchRows(state, auto = false).map { it.key },
        )
    }

    @Test
    fun groupSubTextTellsTheBranchCount() {
        val hit = route("1", "401")
        assertEquals("간선", routeSub(hit, 1))
        assertEquals("간선 · 가지노선 3개 전체", routeSub(hit, 3))
    }

    @Test
    fun primaryBranchPrefersTheMainLine() {
        val branches = listOf(route("1", "401", "덕곡방면"), route("2", "401", ""))
        assertEquals("2", primaryBranch(branches)?.id)
        assertEquals("1", primaryBranch(branches.take(1))?.id)
        assertNull(primaryBranch(emptyList()))
    }

    @Test
    fun stopSubTextUsesWebWording() {
        assertEquals("번호 7001 · 경유 401, 급행1", stopSub(stop("s", "반월당", "7001", "401, 급행1")))
        assertEquals("경유 401", stopSub(stop("s", "반월당", null, "401")))
        assertNull(stopSub(stop("s", "반월당")))
    }

    @Test
    fun noteStatesUseWebMessages() {
        assertEquals(SearchRow.Note("검색 중…", loading = true), searchRows(SearchUiState(query = "x", searching = true), true).single())
        assertEquals(SearchRow.Note("검색 결과가 없어요"), searchRows(SearchUiState(query = "x"), true).single())
        assertEquals(SearchRow.Note("검색 실패: 오류"), searchRows(SearchUiState(query = "x", error = "오류"), true).single())
    }

    @Test
    fun partialErrorKeepsTheHits() {
        val state = SearchUiState(query = "x", routes = listOf(route("1", "401")), error = "stops failed")
        assertTrue(searchRows(state, true).any { it is SearchRow.Group })
    }

    @Test
    fun duplicateIdsNeverShareAKey() {
        val state = SearchUiState(query = "x", routes = listOf(route("1", "401"), route("1", "401")), stops = listOf(stop("s", "a"), stop("s", "a")))
        val keys = searchRows(state, false).map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun recentsShowHeaderWithClearAction() {
        assertTrue(recentRows(emptyList()).isEmpty())
        val rows = recentRows(listOf(RecentItem.Stop("7001", "반월당"), RecentItem.Route("401", "r1", "3")))
        assertEquals(listOf("h:최근 검색", "rs:7001", "rr:401"), rows.map { it.key })
        assertEquals("모두 지우기", (rows.first() as SearchRow.Header).action)
    }

    @Test
    fun submitOpensTheWholeLineOrTheStop() {
        val branches = listOf(route("1", "401", "덕곡방면"), route("2", "401", ""))
        assertEquals(SubmitTarget.Route(RouteOpen("1,2", "401", "3")), submitTarget(SearchAction.OpenRoute(branches)))
        assertEquals(SubmitTarget.Route(RouteOpen("1", "401", "3")), submitTarget(SearchAction.OpenRoute(branches.take(1))))
        val s = stop("s", "반월당")
        assertEquals(SubmitTarget.Stop(s), submitTarget(SearchAction.OpenStop(s)))
        assertEquals(SubmitTarget.None, submitTarget(SearchAction.Results))
        assertEquals(SubmitTarget.None, submitTarget(SearchAction.OpenRoute(emptyList())))
    }

    @Test
    fun severalBranchesOpenTogetherOneBranchOpensDirectly() {
        val branches = listOf(route("1", "401", "덕곡방면"), route("2", "401", ""), route("2", "401", ""))
        assertEquals(RouteOpen("1,2", "401", "3"), routeOpenOf(branches))
        assertEquals(RouteOpen("2", "401", "3"), routeOpenOf(branches.subList(1, 2)))
        assertNull(routeOpenOf(emptyList()))
    }

    @Test
    fun aGroupRowKeepsAllItsBranchesForTheWholeLineTap() {
        val routes = listOf(route("1", "401", "덕곡방면"), route("2", "401", ""), route("3", "5"))
        val groups = searchRows(SearchUiState(query = "4", routes = routes), auto = true).filterIsInstance<SearchRow.Group>()
        assertEquals(listOf("1", "2"), groups[0].branches.map { it.id })
        assertEquals(RouteOpen("1,2", "401", "3"), routeOpenOf(groups[0].branches))
        assertEquals(RouteOpen("3", "5", "3"), routeOpenOf(groups[1].branches))
    }

    @Test
    fun aBranchRowOpensOnlyItsOwnRoute() {
        val hit = route("2", "401", "범물방면")
        assertEquals(RouteOpen("2", "401", "3"), routeOpenOf(listOf(hit)))
    }
}
