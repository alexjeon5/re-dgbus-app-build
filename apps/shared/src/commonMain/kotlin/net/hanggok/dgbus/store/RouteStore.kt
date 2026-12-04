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
import net.hanggok.dgbus.Region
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
    private val routeNoHint: String? = null,
) : AutoCloseable {
    private val ids = routeId.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    private val _state = MutableStateFlow(RouteUiState(routeId = routeId))
    val state: StateFlow<RouteUiState> = _state.asStateFlow()

    private class Intent(val routeTCd: String? = null, val started: Boolean = false)

    private val intent = MutableStateFlow(Intent())
    private val infoJob = MutableStateFlow<Job?>(null)
    private val infoLoaded = MutableStateFlow(false)
    /** routeId -> direction -> stops of that branch's own list (vehicle `seq` refers to these). */
    private val branchStops = MutableStateFlow<Map<String, Map<String, List<RouteStopUi>>>>(emptyMap())
    /** routeId -> official type and short label from the route search. */
    private val branchMeta = MutableStateFlow<Map<String, BranchMeta>>(emptyMap())
    private val metaJob = MutableStateFlow<Job?>(null)
    private val metaFor = MutableStateFlow<String?>(null)
    private val routeNoSeen = MutableStateFlow(routeNoHint?.takeIf { it.isNotBlank() })

    private class BranchMeta(val routeTCd: String?, val label: String)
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
        loadMeta()
    }

    fun stop() {
        intent.update { Intent(it.routeTCd, started = false) }
        binding.sync()
        infoJob.getAndUpdate { null }?.cancel()
        metaJob.getAndUpdate { null }?.cancel()
    }

    /** Same as [stop]. */
    override fun close() = stop()

    /** Marks the stops behind this vehicle as passed (`RouteStopUi.passed`); null clears it. */
    fun follow(vehicleId: String?) {
        _state.update { derive(it.copy(followedId = vehicleId)) }
    }

    /** Switch the shown direction. STUB. */
    fun setDir(dir: String) {}

    /** Show one branch (routeId) in the list/map; null = 전체 노선. STUB. */
    fun setBranch(routeId: String?) {}

    /** Open/close a fork row of the merged list. STUB. */
    fun toggleFork(key: String) {}

    /** Own position for near-me rows and the near pin. STUB. */
    fun updateMe(lat: Double?, lng: Double?) {}

    /** Mark [vehicleId] as the ride vehicle. STUB. */
    fun startRide(vehicleId: String) {}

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
            val own = LinkedHashMap<String, Map<String, List<RouteStopUi>>>()
            var failure: String? = null
            for (id in ids) {
                try {
                    val info = api.routeInfo(id)
                    own[id] = info.stops.mapValues { (_, list) -> list.map { it.toUi() } }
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
            branchStops.value = own
            _state.update { derive(it.copy(stops = merged, infoError = failure)) }
        }
        if (infoJob.compareAndSet(running, job)) job.start() else job.cancel()
    }

    private fun onUpdate(obj: JsonObject) {
        val snap = obj.toLiveSnapshot()
        if (routeNoSeen.value == null) {
            routeNoSeen.value = snap.vehicles.firstNotNullOfOrNull { it.routeNo?.takeIf { n -> n.isNotBlank() } }
            if (routeNoSeen.value != null) loadMeta()
        }
        _state.update {
            derive(
                it.copy(
                    mode = LiveMode.of(snap.mode),
                    message = snap.message,
                    branches = snap.branches.map { (id, b) -> BranchUi(id, LiveMode.of(b.mode), b.message) },
                    vehicles = snap.vehicles.map { v -> v.toUi(intent.value.routeTCd) },
                    updatedAt = snap.updatedAt,
                ),
            )
        }
    }

    /** Looks up the official type and label of the branches once the route number is known (route search by number). */
    private fun loadMeta() {
        val no = routeNoSeen.value ?: return
        if (metaFor.value == no) return
        val running = metaJob.value
        if (running?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val found = api.routesSearch(no).routes.filter { it.routeId in ids }
                branchMeta.value = found.associate { r ->
                    r.routeId to BranchMeta(r.routeTCd, Regex("""^[^(]*\((.*)\)$""").find(r.routeNm.orEmpty())?.groupValues?.get(1).orEmpty())
                }
                metaFor.value = no
                _state.update { derive(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // cosmetic: the next start() or update tries again
            }
        }
        if (metaJob.compareAndSet(running, job)) job.start() else job.cancel()
    }

    /** Fills everything computed from the raw parts: branch meta, vehicle stop ids, stop flags, header values. */
    private fun derive(s: RouteUiState): RouteUiState {
        val meta = branchMeta.value
        val own = branchStops.value
        val branches = s.branches.map { b ->
            val m = meta[b.routeId]
            b.copy(routeTCd = m?.routeTCd ?: b.routeTCd, label = m?.label ?: b.label, express = isExpressCode(m?.routeTCd ?: b.routeTCd))
        }
        val vehicles = s.vehicles.map { v ->
            val list = v.routeId?.let { own[it] }?.get(v.moveDir ?: "")
            v.copy(stopBsId = v.stopBsId ?: list?.firstOrNull { it.seq == v.seq }?.bsId)
        }
        val followed = vehicles.firstOrNull { it.id == s.followedId }
        val stops = s.stops.mapValues { (dir, list) ->
            val here = HashMap<String, MutableList<String>>()
            val next = HashMap<String, MutableList<String>>()
            for (v in vehicles) {
                if (v.moveDir != dir || v.seq == null) continue
                // Without the vehicle's own branch list (not loaded yet) the sequence number of the shown list is the best match.
                val key = v.stopBsId ?: list.firstOrNull { it.seq == v.seq }?.bsId ?: continue
                (if (v.seqKind == SeqKind.At) here else next).getOrPut(key) { mutableListOf() }.add(v.id)
            }
            val cut = if (followed != null && followed.moveDir == dir) list.indexOfFirst { it.bsId != null && it.bsId == followed.stopBsId } else -1
            list.mapIndexed { i, st ->
                val h = here[st.bsId].orEmpty()
                val n = next[st.bsId].orEmpty()
                st.copy(passed = cut >= 0 && i < cut, vehicleHere = h.isNotEmpty(), vehicleNext = n.isNotEmpty(), hereIds = h, nextIds = n)
            }
        }
        val no = s.routeNo.ifEmpty { routeNoSeen.value.orEmpty() }
        val region = vehicles.firstOrNull { it.region != Region.Unknown }?.region
            ?: branches.firstNotNullOfOrNull { regionOfRouteTCd(it.routeTCd).takeIf { r -> r != Region.Unknown } }
            ?: Region.Unknown
        return s.copy(
            branches = branches, vehicles = vehicles, stops = stops, routeNo = no, region = region,
            express = branches.any { it.express } || (branches.isEmpty() && vehicles.any { it.express }),
        )
    }

    /** A payload that does not decode: the last view stays; with none yet the screen gets an error. */
    private fun onBadUpdate(e: Exception) {
        _state.update {
            if (it.mode != LiveMode.Starting || it.updatedAt != null) it
            else it.copy(mode = LiveMode.Error, message = e.message ?: "error")
        }
    }
}
