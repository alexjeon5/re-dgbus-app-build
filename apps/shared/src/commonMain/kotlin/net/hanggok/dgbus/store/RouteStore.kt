package net.hanggok.dgbus.store

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import net.hanggok.dgbus.LiveFeed
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.RouteSpec
import net.hanggok.dgbus.api.DgbusApi
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.model.RouteInfo
import net.hanggok.dgbus.model.RoutesTripsResponse
import net.hanggok.dgbus.model.StopArrival
import net.hanggok.dgbus.model.Vehicle
import net.hanggok.dgbus.model.toLiveSnapshot
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Clock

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
    private val favorites: FavoritesStore? = null,
    private val settings: SettingsStore? = null,
    private val catalog: StopCatalogCache? = null,
    private val clock: Clock = Clock.System,
) : AutoCloseable {
    private val ids = routeId.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    private val _state = MutableStateFlow(RouteUiState(routeId = routeId))
    val state: StateFlow<RouteUiState> = _state.asStateFlow()

    private class Intent(val routeTCd: String? = null, val started: Boolean = false)

    private val intent = MutableStateFlow(Intent())
    private val infoJob = MutableStateFlow<Job?>(null)
    private val infoLoaded = MutableStateFlow(false)
    /** Everything the screen derives its lists from besides the live frame. */
    private data class Inputs(
        val infos: List<BranchInfo> = emptyList(),
        val raw: List<RouteInfo> = emptyList(),
        val dir: String? = null,
        val autoDirDone: Boolean = false,
        val branchAll: Boolean = true,
        val listBranchId: String? = null,
        val forkOpen: Set<String> = emptySet(),
        val me: LatLng? = null,
        val trips: RoutesTripsResponse? = null,
        val rep: RepChoice? = null,
        val followSynced: String? = null,
        val near: NearCache? = null,
    )

    /** Arrivals of the stop near me, fetched at most every 20 s (failures wait too). */
    private class NearCache(val bsId: String, val at: Long, val pending: Boolean, val arrivals: List<StopArrival>)

    private val inputs = MutableStateFlow(Inputs())
    private val _ride = MutableStateFlow<String?>(null)
    /** Vehicle the user rides (set by [startRide]); null = none. */
    val rideVehicle: StateFlow<String?> = _ride.asStateFlow()
    private val rideTarget = MutableStateFlow<String?>(null)
    private val tripsJob = MutableStateFlow<Job?>(null)
    private val nearJob = MutableStateFlow<Job?>(null)
    private val layersJob = MutableStateFlow<Job?>(null)
    private val tripsFor = MutableStateFlow<String?>(null)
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
        loadTrips()
        watchLayers()
    }

    fun stop() {
        intent.update { Intent(it.routeTCd, started = false) }
        binding.sync()
        infoJob.getAndUpdate { null }?.cancel()
        metaJob.getAndUpdate { null }?.cancel()
        tripsJob.getAndUpdate { null }?.cancel()
        layersJob.getAndUpdate { null }?.cancel()
        if (nearJob.getAndUpdate { null }?.also { it.cancel() } != null) {
            // a cancelled fetch must not leave its entry pending: the next start fetches again
            inputs.update { if (it.near?.pending == true) it.copy(near = null) else it }
        }
    }

    /** Same as [stop]. */
    override fun close() = stop()

    /**
     * Marks the stops behind this vehicle as passed (`RouteStopUi.passed`); null clears it. Also switches the
     * shown direction and the list branch to the vehicle's own, as soon as the vehicle is known.
     */
    fun follow(vehicleId: String?) {
        refresh { it.copy(followedId = vehicleId) }
    }

    /** Switch the shown direction (ignored on a circular route, which has one). */
    fun setDir(dir: String) {
        inputs.update { it.copy(dir = dir) }
        refresh()
    }

    /** Show one branch (routeId) in the list; null = 전체 노선. */
    fun setBranch(routeId: String?) {
        inputs.update { if (routeId == null) it.copy(branchAll = true) else it.copy(branchAll = false, listBranchId = routeId) }
        refresh()
    }

    /** Open/close a fork row of the merged list ([RouteListRowUi.ForkHead.key]). */
    fun toggleFork(key: String) {
        inputs.update { it.copy(forkOpen = if (key in it.forkOpen) it.forkOpen - key else it.forkOpen + key) }
        refresh()
    }

    /** Own position for near-me rows and the near pin; null clears it. */
    fun updateMe(lat: Double?, lng: Double?) {
        inputs.update { it.copy(me = if (lat != null && lng != null) LatLng(lat, lng) else null) }
        refresh()
    }

    /** Mark [vehicleId] as the ride vehicle (the list dims the stops behind it, the follow bar shows 탑승 중). */
    fun startRide(vehicleId: String) {
        _ride.value = vehicleId
        refresh()
    }

    /** Ends the ride mark set by [startRide]. */
    fun endRide() {
        _ride.value = null
        rideTarget.value = null
        refresh()
    }

    /** The stop the rider chose to get off at: its row gets `rideTarget`. */
    fun setRideTarget(bsId: String?) {
        rideTarget.value = bsId
        refresh()
    }

    /** Watches only the branch with this `routeTCd`; null watches all of them. */
    fun selectBranch(routeTCd: String?) {
        if (intent.getAndUpdate { Intent(routeTCd, it.started) }.routeTCd == routeTCd) return
        _state.update { it.copy(routeTCd = routeTCd) }
        binding.sync()
    }

    private fun target(routeTCd: String?) = LiveTarget.Routes(ids.map { RouteSpec(it, routeTCd) })

    /** Applies [change] to the state and fills everything derived; then makes sure the near-me arrivals are fetched. */
    private fun refresh(change: (RouteUiState) -> RouteUiState = { it }) {
        try {
            refreshBody(change)
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Throwable) {
            recordSwiftSafeError(e)
            // Keep the list usable: retry once without the GPS-dependent parts (near pin, distances).
            if (inputs.value.me != null) swiftSafe {
                inputs.update { it.copy(me = null) }
                refreshBody(change)
            }
        }
    }

    private fun refreshBody(change: (RouteUiState) -> RouteUiState) {
        _state.update { derive(change(it)) }
        ensureNearArrivals()
    }

    /** The info toggles and the vehicle-type layer change texts of the lists and the follow bar. */
    private fun watchLayers() {
        val source = settings?.layers ?: return
        val running = layersJob.value
        if (running?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            source.drop(1).collect { refresh() }
        }
        if (layersJob.compareAndSet(running, job)) job.start() else job.cancel()
    }

    private fun loadInfo() {
        if (infoLoaded.value) return
        val running = infoJob.value
        if (running?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            // One request per id; [derive] merges the stops and lines of the branches.
            val loaded = mutableListOf<BranchInfo>()
            val raw = mutableListOf<RouteInfo>()
            var failure: String? = null
            for (id in ids) {
                try {
                    val info = api.routeInfo(id)
                    val own = info.stops.mapValues { (_, list) -> list.map { it.toUi() } }
                    loaded += BranchInfo(id, own, info.lines, info.roundTrip != null)
                    raw += info
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) { recordSwiftSafeError(e)
                    failure = e.message ?: "error"
                }
            }
            infoLoaded.value = failure == null
            inputs.update { it.copy(infos = loaded, raw = raw, rep = null) }
            refresh { it.copy(infoError = failure?.let { f -> "노선 정보 조회 실패: $f" }) }
        }
        if (infoJob.compareAndSet(running, job)) job.start() else job.cancel()
    }

    private fun onUpdate(obj: JsonObject) {
        val snap = obj.toLiveSnapshot()
        if (routeNoSeen.value == null) {
            routeNoSeen.value = snap.vehicles.firstNotNullOfOrNull { it.routeNo?.takeIf { n -> n.isNotBlank() } }
            if (routeNoSeen.value != null) { loadMeta(); loadTrips() }
        }
        val vehicles = snap.vehicles.map { v -> v.toRouteUi(intent.value.routeTCd) }
        if (vehicles.isNotEmpty()) inputs.update { inp ->
            if (inp.autoDirDone) inp else {
                // A route with one running direction opens on it, not on an empty one.
                val dirs = vehicles.mapNotNull { it.moveDir }.distinct()
                val shown = inp.dir ?: "0"
                inp.copy(autoDirDone = true, dir = if (dirs.isNotEmpty() && shown !in dirs) dirs.first() else inp.dir)
            }
        }
        refresh {
            it.copy(
                mode = LiveMode.of(snap.mode),
                message = snap.message,
                branches = snap.branches.map { (id, b) -> BranchUi(id, LiveMode.of(b.mode), b.message) },
                vehicles = vehicles,
                updatedAt = snap.updatedAt,
            )
        }
    }

    private fun Vehicle.toRouteUi(hint: String?): VehicleUi {
        val ui = toUi(hint)
        return ui.copy(
            dstBsNm = ui.dstBsNm ?: chunks.lastOrNull { it.dstBsNm != null }?.dstBsNm,
            vhcNo = ui.vhcNo ?: vhcNo,
        )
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
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { recordSwiftSafeError(e)
                // cosmetic: the next start() or update tries again
            }
        }
        if (metaJob.compareAndSet(running, job)) job.start() else job.cancel()
    }

    /** Official trips of the day, first/last bus and today's service for the route number (once per number). */
    private fun loadTrips() {
        val no = routeNoSeen.value ?: return
        if (tripsFor.value == no) return
        val running = tripsJob.value
        if (running?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val data = api.routesTrips(no)
                tripsFor.value = no
                // The counts decide the representative branch, so it is chosen again.
                inputs.update { it.copy(trips = data, rep = null) }
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { recordSwiftSafeError(e)
                // cosmetic: the next start() tries again
            }
        }
        if (tripsJob.compareAndSet(running, job)) job.start() else job.cancel()
    }

    /** The stop nearest to me (pin target) needs its arrivals: one fetch per stop, again after 20 s, failures wait too. */
    private fun ensureNearArrivals() {
        val bsId = _state.value.nearPin?.bsId ?: return
        val now = clock.now().toEpochMilliseconds()
        val cur = inputs.value.near
        if (cur != null && cur.bsId == bsId && (cur.pending || now - cur.at < NEAR_TTL_MS)) return
        val entry = NearCache(bsId, now, true, emptyList())
        inputs.update { it.copy(near = entry) }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var arrivals = emptyList<StopArrival>()
            try {
                arrivals = api.stopInfo(bsId).arrivals
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { recordSwiftSafeError(e)
                // the pin falls back to the bus position
            }
            val done = NearCache(bsId, entry.at, false, arrivals)
            var mine = false
            inputs.update { if (it.near === entry) { mine = true; it.copy(near = done) } else it }
            if (mine) _state.update { derive(it) }
        }
        nearJob.getAndUpdate { job }?.cancel()
        job.start()
    }

    private fun labelsOf(s: RouteUiState): Map<String, String> = ids.associateWith { id ->
        branchMeta.value[id]?.label?.takeIf { it.isNotEmpty() } ?: s.branches.firstOrNull { it.routeId == id }?.label.orEmpty()
    }

    /** Fills everything computed from the raw parts: branch meta, vehicle stop ids, stop flags, lists and header values. */
    private fun derive(s: RouteUiState): RouteUiState {
        val nowMs = clock.now().toEpochMilliseconds()
        val meta = branchMeta.value
        val base = inputs.value
        var inp = base
        val layers = settings?.layers?.value
        val own = inp.infos.associate { it.routeId to it.stops }
        val branches = s.branches.map { b ->
            val m = meta[b.routeId]
            b.copy(routeTCd = m?.routeTCd ?: b.routeTCd, label = m?.label ?: b.label, express = isExpressCode(m?.routeTCd ?: b.routeTCd))
        }
        val vehicles = s.vehicles.map { v ->
            val list = v.routeId?.let { own[it] }?.get(v.moveDir ?: "")
            v.copy(stopBsId = v.stopBsId ?: list?.firstOrNull { it.seq == v.seq }?.bsId)
        }
        val followed = vehicles.firstOrNull { it.id == s.followedId }
        val no = s.routeNo.ifEmpty { routeNoSeen.value.orEmpty() }
        val region = vehicles.firstOrNull { it.region != Region.Unknown }?.region
            ?: branches.firstNotNullOfOrNull { regionOfRouteTCd(it.routeTCd).takeIf { r -> r != Region.Unknown } }
            ?: Region.Unknown

        // ---- direction, circular, tabs ----
        val dirSet = inp.infos.flatMap { i -> i.stops.filter { it.value.isNotEmpty() }.keys }.distinct().sorted().toCollection(LinkedHashSet())
        val circular = dirSet.size == 1
        // Following a vehicle moves the list to its direction and branch (once per followed vehicle).
        if (s.followedId == null) {
            if (inp.followSynced != null) inp = inp.copy(followSynced = null)
        } else if (inp.followSynced != s.followedId && followed != null) {
            var n = inp.copy(followSynced = followed.id)
            if (!circular && followed.moveDir != null) n = n.copy(dir = followed.moveDir)
            if (inp.infos.size >= 2 && inp.infos.any { it.routeId == followed.routeId } && followed.routeId != inp.listBranchId) n = n.copy(listBranchId = followed.routeId)
            inp = n
        }
        val dir: String? = when {
            circular -> dirSet.first()
            inp.dir != null -> inp.dir
            dirSet.isEmpty() -> null
            "0" in dirSet -> "0"
            else -> dirSet.first()
        }
        val labels = labelsOf(s.copy(branches = branches))
        val rideId = _ride.value
        val effFollow = rideId ?: s.followedId
        val tcd = intent.value.routeTCd ?: branches.firstOrNull()?.routeTCd ?: ids.firstNotNullOfOrNull { meta[it]?.routeTCd } ?: vehicles.firstOrNull()?.routeTCd
        val dirTabs = if (circular) emptyList() else dirSet.map { d ->
            val dest = inp.infos.firstNotNullOfOrNull { i -> i.stops[d]?.lastOrNull()?.name }.orEmpty()
            DirTabUi(d, if (dest.isNotEmpty()) shortStop(dest) + " 방면" else if (d == "0") "정방향" else "역방향", vehicles.count { it.moveDir == d })
        }

        // ---- the list ----
        val res = buildRouteList(
            RouteListInput(
                dir = dir, circular = circular, infos = inp.infos, labels = labels, branchCount = ids.size, vehicles = vehicles,
                branchAll = inp.branchAll, listBranchId = inp.listBranchId, forkOpen = inp.forkOpen, followedId = effFollow,
                rideTargetBsId = rideTarget.value, me = inp.me, tripCounts = inp.trips?.trips.orEmpty(), rep = inp.rep, nowMs = nowMs,
            ),
        )
        if (res.listBranchId != inp.listBranchId || res.rep != inp.rep) inp = inp.copy(listBranchId = res.listBranchId, rep = res.rep)
        // Only the parts derived here go back, and only where nobody changed them meanwhile (setDir, setBranch, ... run concurrently).
        if (inp != base) inputs.update { cur ->
            cur.copy(
                dir = keepOr(cur.dir, base.dir, inp.dir),
                listBranchId = keepOr(cur.listBranchId, base.listBranchId, inp.listBranchId),
                rep = keepOr(cur.rep, base.rep, inp.rep),
                followSynced = keepOr(cur.followSynced, base.followSynced, inp.followSynced),
            )
        }

        // ---- stops and lines on the map: every branch merged, or only the listed branch (web `drawRoute` / `applyBranchFilter`) ----
        val only = if (inp.branchAll || inp.infos.size < 2) null else res.listBranchId
        val drawn = if (only == null) inp.infos else inp.infos.filter { it.routeId == only }.ifEmpty { inp.infos }
        val merged = LinkedHashMap<String, MutableList<RouteStopUi>>()
        val seenStops = HashSet<String>()
        for (info in drawn) {
            val fresh = ArrayList<String>()
            for ((d, list) in info.stops) {
                val out = merged.getOrPut(d) { mutableListOf() }
                for (st in list) {
                    val key = "$d|${st.bsId}"
                    if (st.bsId != null && key in seenStops) continue  // shared by an earlier branch: once
                    out += st
                    if (st.bsId != null) fresh += key
                }
            }
            seenStops += fresh
        }
        val stops = merged.mapValues { (dir, list) ->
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

        // ---- header ----
        val minAge = vehicles.filter { it.basis != PositionBasis.StopLevel }.mapNotNull { gpsAgeSec(it.gpsTm, nowMs) }.minOrNull()
        val (statusText, statusStale) = routeStatus(s.mode, minAge)
        val lines = LinkedHashMap<String, MutableList<List<LatLng>>>()
        val seenLines = HashSet<String>()
        for (info in drawn) for ((d, parts) in info.lines) for (part in parts) {
            if (part.isEmpty()) continue
            if (!seenLines.add("$d|${part.size}|${part.first()}|${part.last()}")) continue
            lines.getOrPut(d) { mutableListOf() } += part
        }
        val multi = inp.infos.size > 1
        val closed = routeClosedText(inp.trips?.today)
        val pick = inp.trips?.service.orEmpty().let { all ->
            if (!inp.branchAll && multi) all.filter { it.title == labels[res.listBranchId] && it.title != null } else all
        }
        val shownList = res.stops
        val near = res.near
        val nearOk = near != null && near.d <= 600

        val gap = if (layers?.strip == true && shownList.isNotEmpty()) {
            val last = max(1, shownList.size - 1)
            GapStripUi(
                shownList.first().name, shownList.last().name,
                res.mine.mapNotNull { v -> busIndex(v, shownList)?.let { p -> max(0.0, min(100.0, p / last * 100)) / 100 } },
                if (nearOk) near!!.i.toDouble() / last else null,
            )
        } else null

        val pin = if (nearOk && shownList.isNotEmpty()) nearPinOf(shownList, near!!, res.mine, inp, dir, labels, nowMs) else null
        val followBar = followBarOf(vehicles, effFollow, rideId, no, inp, circular, dirSet, labels, nowMs, layers)

        return s.copy(
            branches = branches, vehicles = vehicles, stops = stops, routeNo = no, region = region,
            express = branches.any { it.express } || (branches.isEmpty() && vehicles.any { it.express }),
            lines = lines,
            subtitle = routeSubtitle(inp.raw, no, tcd),
            typeLabel = routeTypeLabel(no, tcd),
            circular = circular,
            statusText = statusText,
            statusStale = statusStale,
            rows = if (layers == null) res.rows else res.rows.map { if (it is RouteListRowUi.Bus) it.copy(meta = filterBusMeta(it.meta, layers)) else it },
            dir = dir,
            dirTabs = dirTabs,
            serviceLine = if (closed.isNotEmpty()) "" else serviceLineText(pick),
            serviceRows = if (closed.isNotEmpty() || pick.size < 2) emptyList() else serviceRowTexts(pick),
            closedLine = closed,
            repNote = res.repNote,
            nearPin = pin,
            gapStrip = gap,
            follow = followBar,
            branchAll = inp.branchAll,
            listBranchId = if (inp.branchAll) null else res.listBranchId,
        )
    }

    private fun nearPinOf(
        shown: List<RouteStopUi>, near: NearStop, mine: List<VehicleUi>, inp: Inputs, dir: String?,
        labels: Map<String, String>, nowMs: Long,
    ): NearPinUi {
        val target = shown[near.i]
        class Incoming(val v: VehicleUi, val n: Int)
        val incoming = mine.mapNotNull { v ->
            val p = busIndex(v, shown)
            if (p == null || p > near.i) null else Incoming(v, ceil(near.i - p).toInt())
        }.sortedBy { it.n }
        val cache = inp.near?.takeIf { it.bsId == target.bsId }
        val arrivals = cache?.arrivals.orEmpty().filter { a ->
            a.routeId in ids && a.moveDir == dir && (inp.branchAll || a.routeId == inp.listBranchId) && !Arrivals.isServiceEnded(a, nowMs)
        }.sortedWith { a, b ->
            val pre = (if (Arrivals.isPreDeparture(a, nowMs)) 1 else 0) - (if (Arrivals.isPreDeparture(b, nowMs)) 1 else 0)
            if (pre != 0) pre else (a.arrTime ?: 1_000_000_000) - (b.arrTime ?: 1_000_000_000)
        }
        val arrival = arrivals.firstOrNull()
        val first = incoming.firstOrNull()
        val vno = if (arrival != null) arrival.vhcNo2.orEmpty() else first?.v?.plate.orEmpty()
        val n = arrival?.bsGap ?: first?.n
        val pre = arrival != null && Arrivals.isPreDeparture(arrival, nowMs)
        val status = if (pre) "기점 출발 예정" else if (n != null) (if (n == 0) "정차 중" else "${n}정거장 전") else "도착 정보 없음"
        val eta = when {
            arrival != null -> Arrivals.etaText(arrival, nowMs)
            first != null && first.n == 0 -> "정차 중"
            first != null && first.n == 1 -> "곧 도착"
            else -> "—"
        }
        return NearPinUi(
            label = "내 근처 " + fmtDistText(near.d), stopName = target.name,
            meta = (if (vno.isNotEmpty()) "$vno · " else "") + status, eta = eta, pre = pre, bsId = target.bsId.orEmpty(),
        )
    }

    private fun followBarOf(
        vehicles: List<VehicleUi>, id: String?, rideId: String?, routeNo: String, inp: Inputs, circular: Boolean,
        dirSet: Set<String>, labels: Map<String, String>, nowMs: Long, layers: MapLayers?,
    ): FollowBarUi? {
        val v = vehicles.firstOrNull { it.id == id } ?: return null
        val vno = v.plate
        val vehOn = layers?.vehType == true
        val title = if (rideId != null) "탑승 중" + (if (vno.isNotEmpty()) " · $vno" else "")
        else (if (vno.isNotEmpty()) "$vno " else "") + "따라가는 중"
        var (status, stale) = vehicleStatus(v, nowMs, layers)
        val type = if (vehOn) vehTypeText(v.lowFloor) else if (v.lowFloor == true) "저상" else ""
        if (type.isNotEmpty() && !vehOn) status += " · $type"
        val model = if (vehOn) vehModelText(v.modelYear, v.model) else ""
        val vehLine = if (vehOn) listOf(type, model).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { null } else null
        // The followed bus's own branch and direction list.
        val info = inp.infos.firstOrNull { it.routeId == v.routeId } ?: if (inp.infos.size == 1) inp.infos[0] else null
        val list = info?.let { it.stops[v.moveDir.orEmpty()] ?: if (circular) it.stops[dirSet.firstOrNull().orEmpty()] else null }?.takeIf { it.isNotEmpty() }
        val parts = mutableListOf<String>()
        if (list != null) parts += list.last().name + " 방면" else v.dirLabel?.takeIf { it.isNotEmpty() }?.let { parts += it }
        if (ids.size >= 2) labels[v.routeId]?.takeIf { it.isNotEmpty() }?.let { parts += it.replace('-', '\u2011') }
        if (list == null && inp.me != null && v.lat != null && v.lng != null) parts += "내 위치에서 " + fmtDistText(distM(inp.me.lat, inp.me.lng, v.lat, v.lng))
        val detail = (v.dstBsNm?.takeIf { it.isNotEmpty() }?.let { "다음 $it" + (if (parts.isNotEmpty()) " · " else "") }.orEmpty()) + parts.joinToString(" · ")
        var toMe: String? = null
        if (list != null && inp.me != null) {
            var best: NearStop? = null
            list.forEachIndexed { i, s ->
                val d = distM(inp.me.lat, inp.me.lng, s.lat, s.lng)
                if (best == null || d < best!!.d) best = NearStop(i, d)
            }
            val near = best
            if (near != null && near.d <= 600) toMeText(v, list, near)?.let { toMe = list[near.i].name + " · " + it.replace("내 근처 정류장", "내 근처") }
        }
        val rideOff = layers != null && !layers.detect && !layers.rideAlert
        return FollowBarUi(
            routeNo = routeNo.ifEmpty { v.routeNo }, title = title, status = status, stale = stale,
            detail = detail, toMe = toMe, vehLine = vehLine, canRide = list != null && rideId == null && !rideOff,
        )
    }

    /** A payload that does not decode: the last view stays; with none yet the screen gets an error. */
    private fun onBadUpdate(e: Exception) {
        _state.update {
            if (it.mode != LiveMode.Starting || it.updatedAt != null) it
            else it.copy(mode = LiveMode.Error, message = e.message ?: "error")
        }
    }

    private fun <T> keepOr(cur: T, base: T, mine: T): T = if (cur == base) mine else cur

    private companion object {
        const val NEAR_TTL_MS = 20_000L
    }
}
