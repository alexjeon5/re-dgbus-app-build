package net.hanggok.dgbus.store

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import net.hanggok.dgbus.LiveFeed
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.RouteSpec
import net.hanggok.dgbus.api.DgbusApi
import net.hanggok.dgbus.model.toLiveSnapshot

/**
 * One route: live vehicles per branch plus the stop list.
 *
 * [routeId] is the id of the route; several ids can be given comma-separated to watch the
 * branches of one route number together. [selectBranch] narrows the subscription to one
 * `routeTCd` (null = every branch again). `routeInfo` is fetched once per store (retried on the
 * next [start] after a failure); a failure only sets [RouteUiState.infoError]. All methods are
 * safe to call from any thread. The UI must call [stop] (or [close]) when the screen goes away,
 * otherwise the subscription stays open and counts against the server's limit.
 */
class RouteStore internal constructor(
    private val routeId: String,
    private val feed: LiveFeed,
    private val api: DgbusApi,
    private val scope: CoroutineScope,
) : AutoCloseable {
    private val ids = routeId.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    private val _state = MutableStateFlow(RouteUiState(routeId = routeId))
    val state: StateFlow<RouteUiState> = _state.asStateFlow()

    private class Intent(val routeTCd: String? = null, val started: Boolean = false)

    private val intent = MutableStateFlow(Intent())
    private val infoJob = MutableStateFlow<Job?>(null)
    private val infoLoaded = MutableStateFlow(false)
    private val binding = LiveBinding(
        feed, scope,
        wanted = { intent.value.let { if (it.started) target(it.routeTCd) else null } },
        onUpdate = ::onUpdate,
        onBadUpdate = ::onBadUpdate,
    )

    fun start() {
        intent.update { Intent(it.routeTCd, started = true) }
        binding.sync()
        loadInfo()
    }

    fun stop() {
        intent.update { Intent(it.routeTCd, started = false) }
        binding.sync()
        infoJob.getAndUpdate { null }?.cancel()
    }

    /** Same as [stop]. */
    override fun close() = stop()

    /** Watches only the branch with this `routeTCd`; null watches all of them. */
    fun selectBranch(routeTCd: String?) {
        if (intent.getAndUpdate { Intent(routeTCd, it.started) }.routeTCd == routeTCd) return
        _state.update { it.copy(routeTCd = routeTCd) }
        binding.sync()
    }

    private fun target(routeTCd: String?) = LiveTarget.Routes(ids.map { RouteSpec(it, routeTCd) })

    private fun loadInfo() {
        if (infoLoaded.value) return
        val running = infoJob.value
        if (running?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            // One request per id; stops of branches with the same direction key are concatenated.
            val merged = LinkedHashMap<String, List<RouteStopUi>>()
            var failure: String? = null
            for (id in ids) {
                try {
                    val info = api.routeInfo(id)
                    for ((dir, stops) in info.stops) {
                        if (dir !in merged) merged[dir] = stops.map { it.toUi() }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e.message ?: "error"
                }
            }
            infoLoaded.value = failure == null
            _state.update { it.copy(stops = merged, infoError = failure) }
        }
        if (infoJob.compareAndSet(running, job)) job.start() else job.cancel()
    }

    private fun onUpdate(obj: JsonObject) {
        val snap = obj.toLiveSnapshot()
        _state.update {
            it.copy(
                mode = LiveMode.of(snap.mode),
                message = snap.message,
                branches = snap.branches.map { (id, b) -> BranchUi(id, LiveMode.of(b.mode), b.message) },
                vehicles = snap.vehicles.map { v -> v.toUi(intent.value.routeTCd) },
                updatedAt = snap.updatedAt,
            )
        }
    }

    /** A payload that does not decode: the last view stays; with none yet the screen gets an error. */
    private fun onBadUpdate(e: Exception) {
        _state.update {
            if (it.mode != LiveMode.Starting || it.updatedAt != null) it
            else it.copy(mode = LiveMode.Error, message = e.message ?: "error")
        }
    }
}
