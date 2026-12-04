package net.hanggok.dgbus.android.screens.search

import net.hanggok.dgbus.store.RecentItem
import net.hanggok.dgbus.store.SearchAction
import net.hanggok.dgbus.store.SearchHit
import net.hanggok.dgbus.store.SearchUiState
import net.hanggok.dgbus.store.groupByRouteNo

/** Longest query the field takes (web `maxlength`). */
internal const val SEARCH_MAX_LENGTH = 20

internal const val MSG_SEARCHING = "검색 중…"
internal const val MSG_NO_RESULT = "검색 결과가 없어요"
internal const val MSG_FAILED_PREFIX = "검색 실패: "

/** One row of the search list. [key] is unique and stable. */
internal sealed interface SearchRow {
    val key: String

    data class Header(val text: String, val action: String? = null) : SearchRow {
        override val key get() = "h:$text"
    }

    /** Head of a route number: the primary branch, and how many branches the number has. */
    data class Group(val routeNo: String, val primary: SearchHit, val count: Int, val branches: List<SearchHit> = listOf(primary)) : SearchRow {
        override val key get() = "r:$routeNo"
        val title: String get() = routeTitle(primary)
        val sub: String get() = routeSub(primary, count)
    }

    data class Branch(val hit: SearchHit) : SearchRow {
        override val key get() = "b:${hit.id}"
        val label: String get() = branchTitle(hit)
    }

    data class Stop(val hit: SearchHit) : SearchRow {
        override val key get() = "s:${hit.id}"
        val sub: String? get() = stopSub(hit)
    }

    data class Recent(val item: RecentItem) : SearchRow {
        override val key get() = when (item) {
            is RecentItem.Stop -> "rs:${item.bsId}"
            is RecentItem.Route -> "rr:${item.routeNo}"
        }
    }

    data class Note(val text: String, val loading: Boolean = false) : SearchRow {
        override val key get() = "note"
    }
}

/** "A ↔ B", "A 왕복", "A 순환" (the store composes it into `subtitle`), else the route name. */
internal fun routeTitle(hit: SearchHit): String = hit.subtitle?.takeIf { it.isNotBlank() } ?: hit.title

/** Official type, plus "가지노선 N개 전체" when the number has several branches. */
internal fun routeSub(hit: SearchHit, count: Int): String =
    if (count > 1) listOf(hit.typeLabel, "가지노선 ${count}개 전체").filter { it.isNotBlank() }.joinToString(" · ")
    else hit.typeLabel

/** Branch row text: the short branch label, else the ends, else the number. */
internal fun branchTitle(hit: SearchHit): String =
    hit.branchLabel.takeIf { it.isNotBlank() } ?: hit.subtitle?.takeIf { it.isNotBlank() } ?: hit.title

/** "번호 {wincId} · 경유 {routes}" under a stop. */
internal fun stopSub(hit: SearchHit): String? =
    listOf(
        hit.wincId?.takeIf { it.isNotBlank() }?.let { "번호 $it" }.orEmpty(),
        hit.routesText?.takeIf { it.isNotBlank() }?.let { "경유 $it" }.orEmpty(),
    ).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { null }

/** The branch a route number opens: the one without a branch label (the main line), else the first. */
internal fun primaryBranch(branches: List<SearchHit>): SearchHit? =
    branches.firstOrNull { it.branchLabel.isBlank() } ?: branches.firstOrNull()

/** What a route tap opens: [routeId] holds every branch id (comma-separated) when the number has several, like the web's whole-line view. */
internal data class RouteOpen(val routeId: String, val routeNo: String, val routeTCd: String?)

/**
 * A route number with one branch opens that route; with several it opens all of them together (the route
 * screen then offers the branches as chips), as the web does for a group. A branch row opens just its own.
 */
internal fun routeOpenOf(branches: List<SearchHit>): RouteOpen? {
    val distinct = branches.distinctBy { it.id }
    val first = (if (distinct.size > 1) distinct.first() else primaryBranch(distinct)) ?: return null
    return RouteOpen(distinct.joinToString(",") { it.id }, first.title, first.routeTCd)
}

/**
 * Rows for the typed query. [auto] is the autocomplete mode (number heads only, no branch rows),
 * after a submit the branches of a number are listed under its head.
 */
internal fun searchRows(state: SearchUiState, auto: Boolean): List<SearchRow> {
    val noHits = state.routes.isEmpty() && state.stops.isEmpty()
    if (noHits) {
        return when {
            state.searching -> listOf(SearchRow.Note(MSG_SEARCHING, loading = true))
            state.error != null -> listOf(SearchRow.Note(MSG_FAILED_PREFIX + state.error))
            else -> listOf(SearchRow.Note(MSG_NO_RESULT))
        }
    }
    val out = ArrayList<SearchRow>()
    val groups = groupByRouteNo(state.routes.distinctBy { it.id })
    if (groups.isNotEmpty()) {
        out += SearchRow.Header("노선")
        for (g in groups) {
            val primary = primaryBranch(g.branches) ?: continue
            out += SearchRow.Group(g.routeNo, primary, g.branches.size, g.branches)
            if (!auto && g.branches.size > 1) g.branches.forEach { out += SearchRow.Branch(it) }
        }
    }
    val stops = state.stops.distinctBy { it.id }
    if (stops.isNotEmpty()) {
        out += SearchRow.Header("정류장")
        stops.forEach { out += SearchRow.Stop(it) }
    }
    return out
}

/** Rows of the empty query: the recent list under its header with the clear-all action. */
internal fun recentRows(items: List<RecentItem>): List<SearchRow> =
    if (items.isEmpty()) emptyList()
    else listOf<SearchRow>(SearchRow.Header("최근 검색", action = "모두 지우기")) + items.map { SearchRow.Recent(it) }

internal fun recentOfRoute(open: RouteOpen): RecentItem.Route = RecentItem.Route(open.routeNo, open.routeId, open.routeTCd)

internal fun recentOfStop(hit: SearchHit): RecentItem.Stop = RecentItem.Stop(hit.id, hit.title)

/** What a submit does on screen. */
internal sealed interface SubmitTarget {
    data class Route(val open: RouteOpen) : SubmitTarget
    data class Stop(val hit: SearchHit) : SubmitTarget
    data object None : SubmitTarget
}

internal fun submitTarget(action: SearchAction): SubmitTarget = when (action) {
    is SearchAction.OpenRoute -> routeOpenOf(action.branches)?.let { SubmitTarget.Route(it) } ?: SubmitTarget.None
    is SearchAction.OpenStop -> SubmitTarget.Stop(action.hit)
    SearchAction.Results -> SubmitTarget.None
}
