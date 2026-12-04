package net.hanggok.dgbus.store

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.api.DgbusApi
import net.hanggok.dgbus.model.CatalogStop
import net.hanggok.dgbus.model.RouteSummary

/**
 * Route and stop search. [query] is debounced by 300 ms; a newer query cancels the one in
 * flight, a blank one clears the result at once. Routes and stops are requested in parallel;
 * when only one of them fails the other still shows and [SearchUiState.error] is set.
 */
class SearchStore internal constructor(
    private val api: DgbusApi,
    private val scope: CoroutineScope,
    private val debounceMs: Long = DEBOUNCE_MS,
) : AutoCloseable {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private var job: Job? = null

    /** [auto] = autocomplete mode: nothing opens by itself. STUB: same as the old behaviour. */
    fun query(text: String, auto: Boolean) = query(text)

    /** Submit rules of the web search (exact number opens all branches, single stop opens it). STUB. */
    fun submit(text: String): SearchAction = SearchAction.Results

    fun query(text: String) {
        job?.cancel()
        val q = text.trim()
        if (q.isEmpty()) {
            job = null
            _state.value = SearchUiState()
            return
        }
        _state.value = _state.value.copy(query = q, searching = true, error = null)
        job = scope.launch {
            delay(debounceMs)
            val (routes, stops) = coroutineScope {
                val r = async { runCatching { api.routesSearch(q).routes } }
                val s = async { runCatching { api.stopsSearch(q).stops } }
                r.await() to s.await()
            }
            routes.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            stops.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val failure = routes.exceptionOrNull() ?: stops.exceptionOrNull()
            _state.value = SearchUiState(
                query = q,
                searching = false,
                routes = routes.getOrNull().orEmpty().map { it.toHit() },
                stops = stops.getOrNull().orEmpty().map { it.toHit() },
                error = failure?.let { it.message ?: "error" },
            )
        }
    }

    /** Cancels the search in flight; the last result stays. */
    override fun close() {
        job?.cancel()
        job = null
        _state.value = _state.value.copy(searching = false)
    }

    private fun RouteSummary.toHit() = SearchHit(
        kind = SearchKind.Route,
        id = routeId,
        title = routeNo ?: routeNm.orEmpty(),
        subtitle = listOfNotNull(stNm, edNm).filter { it.isNotBlank() }.joinToString(" ↔ ").ifEmpty { null },
        routeTCd = routeTCd,
        express = isExpressCode(routeTCd),
        region = regionOfRouteTCd(routeTCd),
    )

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
    )

    private companion object {
        const val DEBOUNCE_MS = 300L
    }
}

sealed interface SearchAction {
    data class OpenRoute(val branches: List<SearchHit>) : SearchAction
    data class OpenStop(val hit: SearchHit) : SearchAction
    data object Results : SearchAction
}
