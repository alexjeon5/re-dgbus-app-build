package net.hanggok.dgbus.store

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import net.hanggok.dgbus.LiveFeed
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.api.DgbusApi
import net.hanggok.dgbus.model.DgbusJson
import net.hanggok.dgbus.model.StopInfoResponse
import kotlin.time.Clock

/**
 * One stop: every update of the Stop subscription is the whole `/api/stops/{bsId}` response.
 * The response has no stop name, so it is looked up once: first by a stop search for the id
 * (cheap), and when that does not return the stop, in the stop catalog ([catalog] keeps the
 * downloaded catalog, share one between stores). [name] seeds it when the caller already knows
 * it. All methods are safe to call from any thread. The UI must call [stop] (or [close]) when the
 * screen goes away, otherwise the subscription stays open and counts against the server's limit.
 *
 * A subscription error (`mode: "error"`, e.g. a refused subscription or a dropped socket) shows
 * as [StopUiState.arrivalError] with the arrivals of the last good response kept.
 */
class StopStore internal constructor(
    private val bsId: String,
    feed: LiveFeed,
    private val api: DgbusApi,
    private val scope: CoroutineScope,
    name: String? = null,
    private val clock: Clock = Clock.System,
    private val catalog: StopCatalogCache = StopCatalogCache(api),
    private val timetable: TimetableRepository? = null,
    @Suppress("unused") private val favorites: FavoritesStore? = null,
    private val settings: SettingsStore? = null,
    private val stopCatalog: StopCatalog? = null,
) : AutoCloseable {
    private val _state = MutableStateFlow(StopUiState(bsId = bsId, name = name))
    val state: StateFlow<StopUiState> = _state.asStateFlow()

    private val nameJob = MutableStateFlow<Job?>(null)
    private val oppositeJob = MutableStateFlow<Job?>(null)
    private val routeJob = MutableStateFlow<Job?>(null)
    private val settingsJob = MutableStateFlow<Job?>(null)
    private val refreshJob = MutableStateFlow<Job?>(null)
    private val timetableJobs = MutableStateFlow<Set<Job>>(emptySet())
    private val started = MutableStateFlow(false)

    /** What the grouped rows are derived from: the last good response, the fetch error and the user's choices. */
    private data class Inputs(
        val info: StopInfoResponse? = null,
        val fetchError: String? = null,
        val open: Map<String, Boolean> = emptyMap(),
        val route: RouteUiState? = null,
    )

    private val inputs = MutableStateFlow(Inputs())
    private val loading = MutableStateFlow<Set<Triple<String, String, String>>>(emptySet())
    private val binding = LiveBinding(
        feed, scope,
        wanted = { if (started.value) LiveTarget.Stop(bsId) else null },
        onUpdate = ::onUpdate,
        onBadUpdate = ::onBadUpdate,
    )

    fun start() {
        started.value = true
        binding.sync()
        loadName()
        loadOpposite()
        watchSettings()
    }

    fun stop() {
        started.value = false
        binding.sync()
        nameJob.getAndUpdate { null }?.cancel()
        oppositeJob.getAndUpdate { null }?.cancel()
        settingsJob.getAndUpdate { null }?.cancel()
        routeJob.getAndUpdate { null }?.cancel()
        timetableJobs.getAndUpdate { emptySet() }.forEach { it.cancel() }
        refreshJob.getAndUpdate { null }?.cancel()
        _state.update { if (it.refreshing) it.copy(refreshing = false) else it }
    }

    /** Same as [stop]. */
    override fun close() = stop()

    /**
     * Reload with `?refresh=1`. [StopUiState.refreshing] stays true for a 3 s cooldown (and until the
     * request is done); a call while it is true does nothing.
     */
    fun refresh() {
        if (_state.getAndUpdate { it.copy(refreshing = true) }.refreshing) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val request = async {
                try {
                    apply(api.stopInfo(bsId, refresh = true))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) { recordSwiftSafeError(e)
                    onBadUpdate(e)
                }
            }
            delay(REFRESH_COOLDOWN_MS)
            request.await()
            _state.update { it.copy(refreshing = false) }
        }
        refreshJob.getAndUpdate { job }?.cancel()
        job.start()
    }

    /** Open/close a same-route-number group (a group of one row has nothing to open). */
    fun toggleGroup(routeNo: String) {
        val current = _state.value.groups.firstOrNull { it.routeNo == routeNo } ?: return
        inputs.update { it.copy(open = it.open + (routeNo to !current.open)) }
        publish()
    }

    /**
     * The route screen the stop was opened from: its branches decide the current route (sorted
     * first, shown as [StopUiState.currentBlock]). null = opened from the map or a list.
     */
    fun setRouteContext(route: RouteStore?) {
        routeJob.getAndUpdate { null }?.cancel()
        inputs.update { it.copy(route = route?.state?.value) }
        publish()
        if (route == null) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            route.state.collect { st ->
                inputs.update { it.copy(route = st) }
                publish()
            }
        }
        routeJob.getAndUpdate { job }?.cancel()
        job.start()
    }

    private fun watchSettings() {
        val layers = settings?.layers ?: return
        val running = settingsJob.value
        if (running?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var vehType = layers.value.vehType
            var liveTime = layers.value.showLiveTime
            layers.collect { l ->
                if (l.vehType != vehType || l.showLiveTime != liveTime) {
                    vehType = l.vehType
                    liveTime = l.showLiveTime
                    publish()
                }
            }
        }
        if (settingsJob.compareAndSet(running, job)) job.start() else job.cancel()
    }

    private fun loadOpposite() {
        val catalog = stopCatalog ?: return
        if (_state.value.opposite != null) return
        val running = oppositeJob.value
        if (running?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val hit = lookup {
                catalog.ensure()
                catalog.opposite(bsId)
            }
            if (hit != null) _state.update { it.copy(opposite = hit) }
        }
        if (oppositeJob.compareAndSet(running, job)) job.start() else job.cancel()
    }

    private fun loadName() {
        if (_state.value.lat != null) return
        val running = nameJob.value
        if (running?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var hit = lookup { api.stopsSearch(bsId).stops.firstOrNull { it.bsId == bsId }?.let { Found(it.bsNm, it.lat, it.lng, it.wincId) } }
            // A search by id can miss the stop (the result list is capped): ask the catalog.
            if (hit == null) hit = lookup { catalog.entryOf(bsId)?.let { Found(it.bsNm, it.lat, it.lng, "") } }
            if (hit != null) {
                _state.update {
                    it.copy(name = it.name ?: hit.name, lat = hit.lat, lng = hit.lng, wincId = hit.wincId.takeIf { w -> w.isNotEmpty() } ?: it.wincId)
                }
            }
        }
        if (nameJob.compareAndSet(running, job)) job.start() else job.cancel()
    }

    /** The name is cosmetic: a failed lookup is null and the next start() tries again. */
    private suspend fun <T> lookup(block: suspend () -> T?): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { recordSwiftSafeError(e)
            null
        }

    private class Found(val name: String, val lat: Double, val lng: Double, val wincId: String)

    private fun onUpdate(obj: JsonObject) {
        if ((obj["mode"] as? JsonPrimitive)?.contentOrNull == "error") {
            val message = (obj["message"] as? JsonPrimitive)?.contentOrNull?.takeIf { m -> m.isNotBlank() } ?: "error"
            inputs.update { it.copy(fetchError = message) }
            publish { it.copy(arrivalError = message, loaded = true) }
            return
        }
        apply(DgbusJson.json.decodeFromJsonElement(StopInfoResponse.serializer(), obj))
    }

    private fun apply(info: StopInfoResponse) {
        inputs.update { it.copy(info = info, fetchError = null) }
        val tcdByRoute = HashMap<String, String?>()
        for (r in info.routes) if (tcdByRoute[r.routeId] == null) tcdByRoute[r.routeId] = r.routeTCd
        val minute = ((clock.now().epochSeconds + KST_OFFSET_SEC) % 86_400 / 60).toInt()
        val rows = info.arrivals.map { a -> a.toUi(a.routeId?.let(tcdByRoute::get), minute) }
        publish {
            it.copy(
                arrivals = rows,
                arrivalError = info.arrivalError?.takeIf { e -> e.isNotBlank() },
                loaded = true,
                updatedAt = info.updatedAt,
            )
        }
    }

    /** A payload that does not decode (or a failed reload): the last arrivals stay and the error is shown. */
    private fun onBadUpdate(e: Exception) {
        val message = e.message ?: "error"
        inputs.update { it.copy(fetchError = message) }
        publish { it.copy(arrivalError = message, loaded = true) }
    }

    /** Applies [change], then recomputes the grouped rows, block and footer from [inputs]. */
    private fun publish(change: (StopUiState) -> StopUiState = { it }) = swiftSafe { publishBody(change) }

    private fun publishBody(change: (StopUiState) -> StopUiState) {
        var wanted: Set<Triple<String, String, String>> = emptySet()
        _state.update { s ->
            val (next, w) = derive(change(s), inputs.value)
            wanted = w
            next
        }
        loadTimetables(wanted)
    }

    private fun derive(s: StopUiState, inp: Inputs): Pair<StopUiState, Set<Triple<String, String, String>>> {
        val info = inp.info
        val footer = ArrayList<String>()
        if (info?.updatedAt != null && settings?.layers?.value?.showLiveTime != false) footer += kstClockSeconds(info.updatedAt) + " 기준"
        inp.fetchError?.let { footer += "정류장 정보 불러오기 실패: $it" }
        info?.arrivalError?.takeIf { it.isNotEmpty() }?.let { footer += it }
        if (info?.index?.building == true) footer += "노선 정보 준비 중"
        if (info == null) return s.copy(footer = footer) to emptySet()
        val route = inp.route
        val builder = StopRowsBuilder(
            info, clock.now().toEpochMilliseconds(), timetable, settings?.layers?.value?.vehType == true,
            route?.let { r -> r.branches.map { it.routeId }.ifEmpty { r.routeId.split(',') }.filter { it.isNotEmpty() }.toSet() }, inp.open,
        )
        if (route != null) builder.route(route.branchAll, route.listBranchId, route.dir)
        val built = builder.build()
        val block = if (route != null) built.currentRow?.let { builder.currentBlock(it, route, bsId) } else null
        return s.copy(
            groups = built.groups,
            currentBlock = block,
            listLabel = if (block != null) "정차 노선" else "빠른 순 · ${built.routeCount}개 노선",
            footer = footer,
        ) to built.wanted
    }

    /** Loads the timetables the rows are missing (each once at a time) and rebuilds when one arrived. */
    private fun loadTimetables(wanted: Set<Triple<String, String, String>>) {
        val repo = timetable ?: return
        for (key in wanted) {
            var mine = false
            loading.update { cur -> if (key in cur) cur.also { mine = false } else (cur + key).also { mine = true } }
            if (!mine) continue
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    repo.load(key.first, key.second, key.third)
                } finally {
                    loading.update { it - key }
                }
                publish()
            }
            timetableJobs.update { it + job }
            job.invokeOnCompletion {
                timetableJobs.update { set -> set - job }
                loading.update { it - key }
            }
            job.start()
        }
    }

    private fun kstClockSeconds(epochSeconds: Double): String {
        val sec = ((epochSeconds.toLong() + KST_OFFSET_SEC).mod(86_400L)).toInt()
        fun two(n: Int) = n.toString().padStart(2, '0')
        return two(sec / 3600) + ":" + two(sec / 60 % 60) + ":" + two(sec % 60)
    }

    private companion object {
        const val KST_OFFSET_SEC = 9 * 3600L
        const val REFRESH_COOLDOWN_MS = 3_000L
    }
}

/** The stop catalog downloaded once. Concurrent first calls may download twice. */
internal class StopCatalogCache(private val api: DgbusApi) {
    private class Loaded(val entries: List<net.hanggok.dgbus.model.CatalogEntry>, val byId: Map<String, net.hanggok.dgbus.model.CatalogEntry>)

    private val loaded = MutableStateFlow<Loaded?>(null)

    private suspend fun load(): Loaded =
        loaded.value ?: api.stopsCatalog().stops.let { list -> Loaded(list, list.associateBy { it.bsId }) }.also { loaded.value = it }

    suspend fun nameOf(bsId: String): String? = load().byId[bsId]?.bsNm

    suspend fun entryOf(bsId: String): net.hanggok.dgbus.model.CatalogEntry? = load().byId[bsId]

    suspend fun entries(): List<net.hanggok.dgbus.model.CatalogEntry> = load().entries
}
