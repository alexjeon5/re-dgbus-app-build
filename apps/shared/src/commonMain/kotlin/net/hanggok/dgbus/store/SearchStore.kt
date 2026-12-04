package net.hanggok.dgbus.store

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.api.DgbusApi
import net.hanggok.dgbus.model.CatalogStop
import net.hanggok.dgbus.model.RouteSummary

/**
 * Route and stop search. [query] is debounced by 150 ms; a newer query cancels the one in
 * flight, a blank one clears the result at once. Routes and stops are requested in parallel;
 * when only one of them fails the other still shows and [SearchUiState.error] is set.
 * Auto (autocomplete) results keep at most [AUTO_ROUTE_MAX] route numbers (all their branches) and [AUTO_STOP_MAX] stops.
 */
class SearchStore internal constructor(
    private val api: DgbusApi,
    private val scope: CoroutineScope,
    private val debounceMs: Long = DEBOUNCE_MS,
) : AutoCloseable {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private val job = MutableStateFlow<Job?>(null)
    /** The query whose shown result was cut for autocomplete; null when the result is a full search. */
    private val autoFor = MutableStateFlow<String?>(null)

    /** [auto] = autocomplete mode: nothing opens by itself, the result is cut to a few numbers/stops. */
    fun query(text: String, auto: Boolean) {
        val q = text.trim()
        if (q.isEmpty()) {
            job.getAndUpdate { null }?.cancel()
            autoFor.value = null
            _state.value = SearchUiState()
            return
        }
        autoFor.value = if (auto) q else null
        _state.value = _state.value.copy(query = q, searching = true, error = null)
        val next = scope.launch(start = CoroutineStart.LAZY) {
            delay(debounceMs)
            _state.value = fetch(q, auto)
        }
        job.getAndUpdate { next }?.cancel()
        next.start()
    }

    fun query(text: String) = query(text, auto = false)

    /**
     * Submit rules of the web search from the result already shown for [text]: an exact route number or a single
     * route number without stops opens all its branches, a single stop without routes opens it, else [SearchAction.Results].
     * When no finished result for [text] is there yet, a full search starts and the answer is Results; use [submitNow] to wait for it.
     */
    fun submit(text: String): SearchAction {
        val q = text.trim()
        val s = _state.value
        if (q.isEmpty() || s.query != q || s.searching || autoFor.value == q) {
            query(q, auto = false)
            return SearchAction.Results
        }
        return decideSubmit(q, s.routes, s.stops)
    }

    /** Searches [text] at once (no debounce, full result) and applies the submit rules to it. */
    suspend fun submitNow(text: String): SearchAction {
        val q = text.trim()
        job.getAndUpdate { null }?.cancel()
        autoFor.value = null
        if (q.isEmpty()) {
            _state.value = SearchUiState()
            return SearchAction.Results
        }
        _state.value = _state.value.copy(query = q, searching = true, error = null)
        val result = fetch(q, auto = false)
        _state.value = result
        return decideSubmit(q, result.routes, result.stops)
    }

    private suspend fun fetch(q: String, auto: Boolean): SearchUiState {
        val (routes, stops) = coroutineScope {
            val r = async { runCatching { api.routesSearch(q).routes } }
            val s = async { runCatching { api.stopsSearch(q).stops } }
            r.await() to s.await()
        }
        routes.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        stops.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        val failure = routes.exceptionOrNull() ?: stops.exceptionOrNull()
        var routeHits = routes.getOrNull().orEmpty().map { it.toHit() }
        var stopHits = stops.getOrNull().orEmpty().map { it.toHit() }
        if (auto) {
            val numbers = routeHits.map { it.title }.distinct().take(AUTO_ROUTE_MAX).toSet()
            routeHits = routeHits.filter { it.title in numbers }
            stopHits = stopHits.take(AUTO_STOP_MAX)
        }
        return SearchUiState(
            query = q,
            searching = false,
            routes = routeHits,
            stops = stopHits,
            error = failure?.let { it.message ?: "error" },
        )
    }

    /** Cancels the search in flight; the last result stays. */
    override fun close() {
        job.getAndUpdate { null }?.cancel()
        _state.value = _state.value.copy(searching = false)
    }

    private fun RouteSummary.toHit(): SearchHit {
        val no = routeNo ?: routeNm.orEmpty()
        val branch = branchLabelOf(routeNm)
        val round = roundTrip != null
        val ends = when {
            round && !stNm.isNullOrBlank() -> "$stNm 왕복"
            !stNm.isNullOrBlank() && !edNm.isNullOrBlank() -> if (stNm == edNm) "$stNm 순환" else "$stNm ↔ $edNm"
            else -> branch
        }
        return SearchHit(
            kind = SearchKind.Route,
            id = routeId,
            title = no,
            subtitle = ends.ifEmpty { null },
            routeTCd = routeTCd,
            express = if (routeTCd != null) isExpressCode(routeTCd) else no.trim().let { it.startsWith("급") || it.startsWith("직행") },
            region = regionOfRouteTCd(routeTCd),
            branchLabel = branch,
            roundTrip = round,
            startName = stNm?.ifBlank { null },
            endName = edNm?.ifBlank { null },
            typeLabel = routeTypeLabel(no, routeTCd),
        )
    }

    private fun CatalogStop.toHit() = SearchHit(
        kind = SearchKind.Stop,
        id = bsId,
        title = bsNm,
        subtitle = routes.ifBlank { null },
        routeTCd = null,
        express = false,
        region = Region.Unknown,
        lat = lat.takeIf { it != 0.0 || lng != 0.0 },
        lng = lng.takeIf { lat != 0.0 || it != 0.0 },
        wincId = wincId.ifBlank { null },
        routesText = routes.ifBlank { null },
    )

    private companion object {
        const val DEBOUNCE_MS = 150L
    }
}

const val AUTO_ROUTE_MAX = 6
const val AUTO_STOP_MAX = 8

/** Branches of one route number, in result order. */
data class RouteGroup(val routeNo: String, val branches: List<SearchHit>)

/** Web `groupRoutes`: route hits grouped by route number, first appearance first. */
fun groupByRouteNo(routes: List<SearchHit>): List<RouteGroup> =
    routes.groupBy { it.title }.map { (no, hits) -> RouteGroup(no, hits) }

/** Short branch text from the parentheses of `routeNm` ("401(덕곡방면)" gives "덕곡방면"), else empty. */
internal fun branchLabelOf(routeNm: String?): String =
    Regex("^[^(]*\\((.*)\\)$").find(routeNm.orEmpty())?.groupValues?.get(1).orEmpty()

internal fun decideSubmit(q: String, routes: List<SearchHit>, stops: List<SearchHit>): SearchAction {
    val groups = groupByRouteNo(routes)
    val exact = groups.firstOrNull { it.routeNo == q.trim() }?.branches
        ?: if (groups.size == 1 && stops.isEmpty()) routes else null
    if (exact != null) return SearchAction.OpenRoute(exact)
    if (routes.isEmpty() && stops.size == 1) return SearchAction.OpenStop(stops[0])
    return SearchAction.Results
}

sealed interface SearchAction {
    data class OpenRoute(val branches: List<SearchHit>) : SearchAction
    data class OpenStop(val hit: SearchHit) : SearchAction
    data object Results : SearchAction
}
