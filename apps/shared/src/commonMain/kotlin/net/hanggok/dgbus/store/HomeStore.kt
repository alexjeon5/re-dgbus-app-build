package net.hanggok.dgbus.store

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import net.hanggok.dgbus.LiveFeed
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.map.VisibleArea
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.model.StopInfoResponse
import net.hanggok.dgbus.model.toLiveSnapshot

/**
 * Buses around the user (me mode) or inside the visible map (map mode), plus the favourite stop
 * cards of the home screen. All methods are safe to call from any thread; the hub coalesces
 * rapid area changes. The UI must call [stop] (or [close]) when the screen goes away, otherwise
 * the subscription stays open and counts against the server's limit.
 *
 * Me mode and map mode both query an Area circle (the visible map area); they differ in the
 * reference point (own position) and the texts. The user panning away from the own position
 * (distance > visible radius) pauses me mode; coming back within min(300, 0.6 * radius)
 * resumes it. [onLocation] keeps the older Nearby-target behaviour.
 *
 * Intents given before [start] are remembered and used to open the subscription. A switch
 * between Nearby and Area opens a fresh subscription, so views of the old kind that are still
 * in flight never show up under the new source.
 */
class HomeStore internal constructor(
    feed: LiveFeed,
    private val scope: CoroutineScope,
    private val nearbyRadius: Double = DEFAULT_NEARBY_RADIUS,
    private val api: net.hanggok.dgbus.api.DgbusApi? = null,
    private val catalog: StopCatalogCache? = null,
    private val favorites: FavoritesStore? = null,
    private val settings: SettingsStore? = null,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val freshnessOf: (VehicleUi, Long) -> Freshness = { v, t -> v.freshness(t) },
    private val fetchStop: (suspend (String) -> StopInfoResponse)? = api?.let { a -> { id: String -> a.stopInfo(id) } },
    layersSource: StateFlow<MapLayers>? = null,
) : AutoCloseable {
    private val layerFlow: StateFlow<MapLayers>? = layersSource ?: settings?.layers
    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private val _extras = MutableStateFlow(HomeExtras())
    /** Header count, away note, empty text and the selected near stop's card. */
    val extras: StateFlow<HomeExtras> = _extras.asStateFlow()

    private class MeFix(val lat: Double, val lng: Double, val accM: Double?)

    private data class Ctl(
        val me: MeFix? = null,
        val visible: VisibleArea? = null,
        val paused: Boolean = false,
        /** Fix of the older [onLocation] path (Nearby target). */
        val legacy: LatLng? = null,
    )

    private val ctl = MutableStateFlow(Ctl())
    private val base = MutableStateFlow("")
    private val aroundSrc = MutableStateFlow(AroundSource.None)
    private val trends = AroundTrendEngine()
    private val derive = Serialized(::deriveNow)

    private val fix = MutableStateFlow<Pair<Double, Double>?>(null)
    private val stopsJob = MutableStateFlow<Job?>(null)
    private val layersJob = MutableStateFlow<Job?>(null)
    /** Position the favourite cards are sorted for; moves only after more than 100 m (web `shouldResort`). */
    private val sortPos = MutableStateFlow<LatLng?>(null)

    private fun layers(): MapLayers = layerFlow?.value ?: MapLayers()

    /** Catalog stops near the last fix (the catalog is downloaded once; no catalog, no list). */
    private fun refreshNearbyStops() = swiftSafe { refreshNearbyStopsBody() }

    private fun refreshNearbyStopsBody() {
        val cat = catalog ?: return
        val me = fix.value ?: run {
            _state.update { it.copy(nearbyStops = emptyList(), nearChips = emptyList(), selectedNearBsId = null) }
            publishCards()
            return
        }
        val job = scope.launch {
            val list = try {
                cat.entries()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { recordSwiftSafeError(e)
                return@launch
            }
            val near = nearestStops(list, me.first, me.second)
            _state.update {
                val keep = it.selectedNearBsId?.takeIf { id -> near.any { s -> s.bsId == id } }
                it.copy(nearbyStops = near, nearChips = near, selectedNearBsId = keep ?: near.firstOrNull()?.bsId)
            }
            publishCards()
            wake.trySend(Unit)
        }
        stopsJob.getAndUpdate { job }?.cancel()
    }

    // ---- sources ------------------------------------------------------------------------

    /** Own position from GPS: me mode (an Area query of the visible map area, centred on the user by the UI). */
    fun setMe(lat: Double, lng: Double, accM: Double?) {
        ctl.update { it.copy(me = MeFix(lat, lng, accM), legacy = null) }
        fix.value = lat to lng
        refreshNearbyStops()
        apply()
    }

    /** GPS lost/off: map mode only. */
    fun clearMe() {
        ctl.update { it.copy(me = null, paused = false, legacy = null) }
        fix.value = null
        refreshNearbyStops()
        apply()
    }

    /**
     * The visible map area changed (insets applied). Applies the web rules: wider than
     * [AREA_ZOOM_OUT_R] asks for a closer map without subscribing, at most [AREA_MAX_R] is
     * queried, a small move keeps the previous circle. In me mode the pan-away rule runs here.
     */
    fun setVisibleArea(a: VisibleArea) = setVisibleArea(a, userPanned = true, following = false)

    /**
     * Same as [setVisibleArea], with the web rule of `checkPanAway`: me mode pauses only when the user panned
     * ([userPanned]) or follows a vehicle ([following]); a camera callback of the layout or of centring on the
     * GPS fix does not. Resuming needs [following] to be false.
     */
    fun setVisibleArea(a: VisibleArea, userPanned: Boolean, following: Boolean) {
        ctl.update { c ->
            var paused = c.paused
            val me = c.me
            if (me != null) {
                val d = haversineM(a.lat, a.lng, me.lat, me.lng)
                if (!paused && (userPanned || following) && d > a.radiusM) paused = true
                else if (paused && !following && d <= min(300.0, a.radiusM * 0.6)) paused = false
            }
            c.copy(visible = a, paused = paused, legacy = null)
        }
        apply()
    }

    /** Resume me mode after the user panned away (the UI moves the camera to the own position). */
    fun backToMe() {
        touch()
        ctl.update { c ->
            val me = c.me ?: return@update c
            c.copy(paused = false, visible = c.visible?.let { VisibleArea(me.lat, me.lng, it.radiusM) })
        }
        apply()
    }

    /** A new GPS fix: switches to the Nearby target. */
    fun onLocation(lat: Double, lng: Double) {
        ctl.update { it.copy(legacy = LatLng(lat, lng)) }
        fix.value = lat to lng
        refreshNearbyStops()
        apply()
    }

    /** The map settled on a new view (center and radius in meters). Same as [setVisibleArea]. */
    fun onMapMoved(lat: Double, lng: Double, r: Double) = setVisibleArea(VisibleArea(lat, lng, r))

    /** Same as [setVisibleArea] with the pan and follow flags. */
    fun onMapMoved(lat: Double, lng: Double, r: Double, userPanned: Boolean, following: Boolean) =
        setVisibleArea(VisibleArea(lat, lng, r), userPanned, following)

    private class Intent(val target: LiveTarget? = null, val started: Boolean = false)

    private val intent = MutableStateFlow(Intent())
    private val binding = LiveBinding(
        feed, scope,
        reopenOnKindChange = true,
        wanted = { intent.value.let { if (it.started) it.target else null } },
        onUpdate = ::onUpdate,
        onBadUpdate = ::onBadUpdate,
    )

    private val nearbyOn = MutableStateFlow(true)

    private fun sourceOf(c: Ctl) = if (c.me != null && !c.paused) AroundSource.Me else AroundSource.Map

    /** Decides the live target from the current intents and layers. */
    private fun apply() {
        val c = ctl.value
        if (!nearbyOn.value) {
            off(c)
            return
        }
        val legacy = c.legacy
        val vis = c.visible
        when {
            legacy != null -> moveTo(LiveTarget.Nearby(legacy.lat, legacy.lng, nearbyRadius), HomeSource.Nearby, AroundSource.Me)
            vis != null -> {
                if (vis.radiusM > AREA_ZOOM_OUT_R) {
                    zoomOut(sourceOf(c))
                } else {
                    // Same rules as the web (around.js): only the middle (at most AREA_MAX_R) is queried, and a
                    // small move keeps the previous circle so the server starts fewer scanners.
                    val nr = maxOf(1.0, kotlin.math.round(minOf(vis.radiusM, AREA_MAX_R)))
                    val prev = intent.value.target as? LiveTarget.Area
                    val keep = prev != null && distanceMeters(prev.lat, prev.lng, vis.lat, vis.lng) <= prev.r * 0.1 &&
                        abs(nr - prev.r) <= prev.r * 0.15
                    moveTo(if (keep) prev!! else LiveTarget.Area(vis.lat, vis.lng, nr), HomeSource.Area, sourceOf(c))
                }
            }
            c.me != null && !c.paused -> moveTo(LiveTarget.Area(c.me.lat, c.me.lng, ME_FALLBACK_R), HomeSource.Area, AroundSource.Me)
            else -> idle()
        }
    }

    private fun fresh(source: HomeSource, src: AroundSource): HomeUiState {
        val cur = _state.value
        return HomeUiState(
            source = source,
            aroundSource = src,
            nearbyStops = cur.nearbyStops,
            nearChips = cur.nearChips,
            selectedNearBsId = cur.selectedNearBsId,
            favoriteCards = cur.favoriteCards,
            budgetWarn = cur.budgetWarn,
        )
    }

    private fun moveTo(next: LiveTarget, source: HomeSource, src: AroundSource) {
        val srcChanged = aroundSrc.getAndUpdate { src } != src
        val before = intent.getAndUpdate { Intent(next, it.started) }.target
        val kindChanged = before?.let { it::class != next::class } ?: true
        if (kindChanged) {
            _state.value = fresh(source, src)
            base.value = SEARCHING
        } else {
            _state.update { it.copy(source = source) }
            if (srcChanged) base.value = SEARCHING
        }
        // The first intent of a started store opens the subscription; later ones move it.
        binding.sync()
        derive.run()
    }

    private fun zoomOut(src: AroundSource) {
        aroundSrc.value = src
        intent.update { Intent(null, it.started) }
        binding.sync()
        base.value = ZOOM_NOTICE
        _state.update { it.copy(source = HomeSource.Area, mode = LiveMode.Zoom, zoom = true, vehicles = emptyList()) }
        derive.run()
    }

    private fun off(c: Ctl) {
        aroundSrc.value = if (c.me != null || c.visible != null || c.legacy != null) sourceOf(c) else AroundSource.None
        intent.update { Intent(null, it.started) }
        binding.sync()
        base.value = NEARBY_OFF_MSG
        _state.update { it.copy(vehicles = emptyList(), zoom = false) }
        derive.run()
    }

    private fun idle() {
        aroundSrc.value = AroundSource.None
        val before = intent.getAndUpdate { Intent(null, it.started) }.target
        binding.sync()
        if (before != null || _state.value.vehicles.isNotEmpty()) _state.value = fresh(HomeSource.None, AroundSource.None)
        base.value = ""
        derive.run()
    }

    /** Opens the subscription for the last known position; without one it waits for an intent. */
    fun start() {
        intent.update { Intent(it.target, started = true) }
        binding.sync()
        touch()
        watchLayers()
        startCards()
    }

    fun stop() {
        intent.update { Intent(it.target, started = false) }
        binding.sync()
        cardsJob.getAndUpdate { null }?.cancel()
        layersJob.getAndUpdate { null }?.cancel()
        stopsJob.getAndUpdate { null }?.cancel()
    }

    /** Same as [stop]. */
    override fun close() = stop()

    // ---- live updates ---------------------------------------------------------------------

    private fun onUpdate(obj: JsonObject) {
        val snap = obj.toLiveSnapshot()
        val mode = LiveMode.of(snap.mode)
        // Second line of defense next to the reopen on a kind switch: only nearby items carry `inRadius`, only area has `zoom`.
        val source = _state.value.source
        if (source == HomeSource.Area && snap.vehicles.any { it.inRadius != null }) return
        if (source == HomeSource.Nearby && mode == LiveMode.Zoom) return
        val c = ctl.value
        val mine = aroundSrc.value == AroundSource.Me
        val vehicles = if (mode == LiveMode.Zoom) {
            emptyList()
        } else if (mine && c.me != null) {
            // Me mode: nearest to the own position first.
            snap.vehicles.map { it.toUi() }.sortedBy { v ->
                if (v.lat != null && v.lng != null) haversineM(c.me.lat, c.me.lng, v.lat, v.lng) else Double.MAX_VALUE
            }
        } else {
            // Stable sort by distance; vehicles without a distance go last.
            snap.vehicles.map { it.toUi() }.sortedBy { it.distM ?: Int.MAX_VALUE }
        }
        val had = _state.value.vehicles.isNotEmpty()
        val warming = (snap.mode == "starting" || snap.mode == "error") && vehicles.isEmpty()
        base.value = when {
            snap.refreshing == true || (warming && had) -> RESEARCHING
            snap.mode == "partial" -> "일부만 표시"
            warming -> if (mine) (if (snap.mode == "starting") SEARCHING else "주변 버스 조회 실패") else snap.message
            vehicles.isEmpty() -> snap.message
            else -> ""
        }
        _state.update {
            it.copy(
                mode = mode,
                message = snap.message,
                zoom = mode == LiveMode.Zoom,
                refreshing = snap.refreshing == true,
                radius = snap.radius,
                vehicles = vehicles,
                updatedAt = snap.updatedAt,
            )
        }
        derive.run()
    }

    /** A payload that does not decode: the last view stays; with none yet the screen gets an error. */
    private fun onBadUpdate(e: Exception) {
        val kept = _state.value.let { it.updatedAt != null || it.vehicles.isNotEmpty() || it.mode != LiveMode.Starting }
        _state.update {
            if (kept) it else it.copy(mode = LiveMode.Error, message = e.message ?: "error")
        }
        if (!kept) base.value = (if (aroundSrc.value == AroundSource.Me) "주변 버스 조회 실패: " else "이 지역 버스 조회 실패: ") + (e.message ?: "error")
        derive.run()
    }

    /** Rows, title, messages and flags: everything derived from the vehicles, the source and the layers. */
    private fun deriveNow() = swiftSafe { deriveNowBody() }

    private fun deriveNowBody() {
        val s = _state.value
        val c = ctl.value
        val layers = layers()
        val now = nowMs()
        val src = aroundSrc.value
        val mine = src == AroundSource.Me
        val me = c.me?.let { LatLng(it.lat, it.lng) } ?: c.legacy
        val target = intent.value.target
        val query = when (target) {
            is LiveTarget.Area -> LatLng(target.lat, target.lng)
            is LiveTarget.Nearby -> LatLng(target.lat, target.lng)
            else -> null
        }
        val ref = me ?: query
        trends.retain(s.vehicles.mapTo(HashSet()) { it.id })
        val trendOf = HashMap<String, Trend?>()
        val freshOf = HashMap<String, Freshness>()
        for (v in s.vehicles) {
            val fr = freshnessOf(v, now)
            freshOf[v.id] = fr
            val pos = if (v.lat != null && v.lng != null) LatLng(v.lat, v.lng) else null
            val usable = fr != Freshness.Lost && fr != Freshness.StopLevel
            trendOf[v.id] = trends.trendFor(v.id, pos, ref, usable, v.speedKmh, now)
        }
        val ordered = if (layers.approachSort) orderByTrend(s.vehicles) { trendOf[it.id] } else s.vehicles
        val all = ordered.map { v ->
            val trend = trendOf[v.id]
            val (dist, text) = aroundState(v, mine, trend, me, freshOf.getValue(v.id))
            AroundRowUi(v, trend, dist, text, aroundTitle(v), aroundMeta(v, layers))
        }
        val rows = if (layers.showAway) all else all.filter { it.trend != Trend.Away }
        val q = target as? LiveTarget.Area
        val clamped = src == AroundSource.Map && q != null && (c.visible?.radiusM ?: 0.0) > AREA_MAX_R
        val message = listOf(base.value, if (clamped) "가운데 ${((q!!.r / 100).roundToInt() / 10.0)}km 안의 버스" else "")
            .filter { it.isNotEmpty() }.joinToString(" · ")
        val away = !layers.showAway && all.isNotEmpty() && all.size == all.count { it.trend == Trend.Away }
        _state.update {
            it.copy(
                aroundSource = src,
                aroundMessage = message,
                title = when (src) { AroundSource.Me -> "내 주변"; AroundSource.Map -> "이 지역"; AroundSource.None -> "" },
                rows = rows,
                paused = c.paused,
                clamped = clamped,
                clampedRadiusKm = if (clamped) q!!.r / 1000 else null,
            )
        }
        _extras.update {
            it.copy(
                countText = if (src == AroundSource.None) "" else "${all.size}대",
                awayNote = if (away) "멀어지는 버스 ${all.size}대 숨김" else "",
                emptyText = if (all.isEmpty() && message.isEmpty() && src != AroundSource.None) "운행 버스 없음" else "",
            )
        }
    }

    // ---- favourite cards ------------------------------------------------------------------

    private val cache = MutableStateFlow<Map<String, CardData>>(emptyMap())
    private val cardsJob = MutableStateFlow<Job?>(null)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val lastInteract = MutableStateFlow(0L)
    private val forced = MutableStateFlow(false)

    private fun touch() {
        lastInteract.value = nowMs()
    }

    /** Select a chip of 내 근처 정류장: its arrivals (5 rows) are polled like a favourite card. */
    fun selectNearStop(bsId: String) {
        if (_state.value.nearChips.none { it.bsId == bsId }) return
        _state.update { it.copy(selectedNearBsId = bsId) }
        touch()
        publishCards()
        wake.trySend(Unit)
    }

    /** Reload the favourite stop cards now ([force]: even if the last request is recent). Also ends the idle pause. */
    fun refreshCards(force: Boolean) {
        touch()
        if (force) forced.value = true
        wake.trySend(Unit)
    }

    private fun favoriteStops() =
        favorites?.items?.value.orEmpty().filter { it.kind == FavoriteKind.Stop }

    private fun targetIds(): List<String> {
        val ids = LinkedHashSet<String>()
        for (f in favoriteStops()) ids += f.bsId ?: f.id
        _state.value.selectedNearBsId?.let(ids::add)
        return ids.toList()
    }

    private fun publishCards() = swiftSafe { publishCardsBody() }

    private fun publishCardsBody() {
        val now = nowMs()
        val data = cache.value
        val pos = fix.value?.let { LatLng(it.first, it.second) }
        val at = sortPos.updateAndGet { prev -> if (shouldResort(prev, pos)) pos else prev }
        val ordered = favorites?.let { sortStopFavs(favoriteStops(), at?.lat, at?.lng, it.sort.value) } ?: favoriteStops()
        val favs = ordered.map { f ->
            val id = f.bsId ?: f.id
            val d = data[id]
            StopCardUi(
                favoriteId = f.id,
                bsId = id,
                title = f.alias.ifEmpty { f.title },
                subtitle = if (f.routes.isEmpty()) "전체 노선" else f.routes.joinToString(" · "),
                arrivals = cardArrivals(d?.data, f.routes, now),
                loading = d?.loading == true,
                error = d?.error?.takeIf { it.isNotEmpty() },
            )
        }
        val sel = _state.value.nearChips.firstOrNull { it.bsId == _state.value.selectedNearBsId }
        val near = sel?.let { s ->
            val d = data[s.bsId]
            StopCardUi("", s.bsId, s.name, "전체 노선", cardArrivals(d?.data, emptyList(), now, NEAR_CARD_ROWS), d?.loading == true, d?.error?.takeIf { it.isNotEmpty() })
        }
        _state.update { it.copy(favoriteCards = favs) }
        _extras.update { it.copy(nearCard = near) }
    }

    private fun startCards() {
        val fetch = fetchStop ?: return
        val job = scope.launch {
            val watcher = favorites?.let { f ->
                launch {
                    f.items.collect {
                        publishCards()
                        wake.trySend(Unit)
                    }
                }
                launch { f.sort.collect { publishCards() } }
            }
            try {
                cardLoop(fetch)
            } finally {
                watcher?.cancel()
            }
        }
        cardsJob.getAndUpdate { job }?.cancel()
    }

    /** 30 s (90 s when the server reports a budget warning) per stop; nothing after 180 s without interaction. */
    private suspend fun cardLoop(fetch: suspend (String) -> StopInfoResponse) {
        while (true) {
            val now = nowMs()
            val idleLeft = IDLE_MS - (now - lastInteract.value)
            if (idleLeft <= 0) {
                wake.receive()
                continue
            }
            val interval = if (_state.value.budgetWarn) WARN_MS else NORMAL_MS
            val force = forced.getAndUpdate { false }
            val ids = targetIds()
            cache.update { m -> m.filterKeys { it in ids } }
            val due = ids.filter { id ->
                val at = cache.value[id]?.attempt
                force || at == null || now - at >= interval
            }
            if (due.isNotEmpty()) coroutineScope { for (id in due) launch { fetchCard(id, fetch) } }
            val after = nowMs()
            var delayMs = IDLE_MS - (after - lastInteract.value)
            for (id in ids) {
                val at = cache.value[id]?.attempt ?: continue
                delayMs = min(delayMs, interval - (after - at))
            }
            withTimeoutOrNull(maxOf(1L, delayMs)) { wake.receive() }
        }
    }

    private suspend fun fetchCard(id: String, fetch: suspend (String) -> StopInfoResponse) {
        cache.update { m -> m + (id to (m[id] ?: CardData()).let { CardData(it.data, it.error, true, nowMs()) }) }
        publishCards()
        try {
            val data = fetch(id)
            cache.update { m ->
                val prev = m[id] ?: CardData()
                val keep = if (data.arrivalError.isNullOrBlank() || prev.data == null) data else prev.data
                m + (id to CardData(keep, if (!data.arrivalError.isNullOrBlank()) CARD_ERROR else "", false, prev.attempt))
            }
            if (data.usage?.level == "warn") _state.update { it.copy(budgetWarn = true) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { recordSwiftSafeError(e)
            cache.update { m ->
                val prev = m[id] ?: CardData()
                m + (id to CardData(prev.data, CARD_ERROR_RETRY, false, prev.attempt))
            }
        }
        publishCards()
    }

    private fun watchLayers() {
        val flow = layerFlow ?: return
        val running = layersJob.value
        if (running?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            flow.collect {
                if (it.nearby != nearbyOn.value) {
                    nearbyOn.value = it.nearby
                    apply()
                } else {
                    derive.run()
                }
            }
        }
        if (layersJob.compareAndSet(running, job)) job.start() else job.cancel()
    }

    init {
        watchLayers()
    }

    internal companion object {
        const val DEFAULT_NEARBY_RADIUS = 100.0
        /** Query circle in me mode before the UI reported the visible area. */
        const val ME_FALLBACK_R = 500.0
        const val NORMAL_MS = 30_000L
        const val WARN_MS = 90_000L
        const val IDLE_MS = 180_000L
        const val SEARCHING = "찾는 중"
        const val RESEARCHING = "다시 찾는 중"
        const val ZOOM_NOTICE = "주변 버스는 지도 확대 후 표시"
        const val NEARBY_OFF_MSG = "주변 버스 표시가 꺼져 있어요"
    }
}

/** Web `AREA_MAX_R`: the largest radius the server accepts for an area query (m). */
internal const val AREA_MAX_R = 1000.0

/** Web `AREA_ZOOM_OUT_R`: a half-diagonal wider than this asks the user to zoom in (m). */
internal const val AREA_ZOOM_OUT_R = 2500.0

private fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val rad = kotlin.math.PI / 180
    val dLat = (lat2 - lat1) * rad
    val dLng = (lng2 - lng1) * rad
    val a = kotlin.math.sin(dLat / 2).let { it * it } +
        kotlin.math.cos(lat1 * rad) * kotlin.math.cos(lat2 * rad) * kotlin.math.sin(dLng / 2).let { it * it }
    return 6_371_000.0 * 2 * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1 - a))
}

private const val NEAR_STOP_RADIUS_M = 300.0
private const val NEAR_STOP_MAX = 6

/** Catalog stops within [NEAR_STOP_RADIUS_M] of the point, nearest first (same rule as the web `nearbyStops`). */
internal fun nearestStops(catalog: List<net.hanggok.dgbus.model.CatalogEntry>, lat: Double, lng: Double): List<NearbyStopUi> {
    val dLat = NEAR_STOP_RADIUS_M / 111_000.0
    val dLng = NEAR_STOP_RADIUS_M / (111_000.0 * cos(lat * PI / 180))
    val out = ArrayList<Pair<Double, net.hanggok.dgbus.model.CatalogEntry>>()
    for (c in catalog) {
        if (abs(c.lat - lat) > dLat || abs(c.lng - lng) > dLng) continue
        val d = haversineM(lat, lng, c.lat, c.lng)
        if (d <= NEAR_STOP_RADIUS_M) out += d to c
    }
    out.sortBy { it.first }
    return out.take(NEAR_STOP_MAX).map { (d, c) ->
        NearbyStopUi(c.bsId, c.bsNm, c.lat, c.lng, d.roundToInt(), Fmt.fmtDist(d))
    }
}

internal fun haversineM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val r = 6_371_000.0
    val p1 = lat1 * PI / 180
    val p2 = lat2 * PI / 180
    val dp = p2 - p1
    val dl = (lng2 - lng1) * PI / 180
    val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
    return 2 * r * asin(sqrt(a))
}
