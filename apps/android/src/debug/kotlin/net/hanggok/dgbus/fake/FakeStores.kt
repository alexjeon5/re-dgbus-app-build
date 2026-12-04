// Stand-in store implementations for the fake :shared module (package net.hanggok.dgbus).
// Simulates live vehicle drift on a background coroutine started in start() and cancelled in stop().
package net.hanggok.dgbus

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class Dgbus(
    val config: DgbusConfig = DgbusConfig(),
    val platform: PlatformDeps = PlatformDeps(),
) {
    val auth: AuthManager = AuthManager(AuthState.NotRequired, "${config.baseUrl.trimEnd('/')}/login")
    private val _connection = MutableStateFlow<ConnectionState>(ConnectionState.Live)
    val connection: StateFlow<ConnectionState> = _connection.asStateFlow()
    val favorites: FavoritesStore = FavoritesStore()
    val settings: SettingsStore = SettingsStore()

    fun homeStore(): HomeStore = HomeStore()
    fun routeStore(routeId: String): RouteStore = RouteStore(routeId)
    fun stopStore(bsId: String): StopStore = StopStore(bsId, favorites)
    fun searchStore(): SearchStore = SearchStore()
}

class HomeStore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tickJob: Job? = null
    private val _state = MutableStateFlow(
        HomeUiState(
            loading = false,
            nearbyStops = SampleData.nearbyStops(SampleData.CENTER_LAT, SampleData.CENTER_LNG),
            buses = SampleData.allVehicles,
            arrivalsByStop = SampleData.stops.associate { it.bsId to SampleData.arrivalsForStop(it.bsId) },
            zoomHint = false,
        ),
    )
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    fun start() {
        if (tickJob?.isActive == true) return
        tickJob = scope.launch {
            while (isActive) {
                delay(1000L)
                _state.update { cur -> cur.copy(buses = cur.buses.map(::driftVehicle)) }
            }
        }
    }

    fun stop() { tickJob?.cancel(); tickJob = null }

    fun onLocation(lat: Double, lng: Double) {
        _state.update { it.copy(nearbyStops = SampleData.nearbyStops(lat, lng)) }
    }

    fun onMapMoved(lat: Double, lng: Double, r: Double) {
        _state.update { it.copy(nearbyStops = SampleData.nearbyStops(lat, lng), zoomHint = r > 2500.0) }
    }

    private fun driftVehicle(v: VehicleView): VehicleView {
        val dist = SampleData.distanceMeters(SampleData.CENTER_LAT, SampleData.CENTER_LNG, v.lat, v.lng)
        val heading = if (dist > 1500) bearingDegrees(v.lat, v.lng, SampleData.CENTER_LAT, SampleData.CENTER_LNG) else (v.heading + 4f) % 360f
        val rad = heading * PI / 180.0
        val step = 0.00018
        return v.copy(lat = v.lat + cos(rad) * step, lng = v.lng + sin(rad) * step / cos(v.lat * PI / 180.0), heading = heading)
    }
}

class RouteStore(routeId: String) {
    private val spec = SampleData.findRoute(routeId)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tickJob: Job? = null
    private var selectedBranch: String? = null
    private var tickCount = 0

    private val _state = MutableStateFlow(buildState(branch = null, vehicles = spec.vehicles))
    val state: StateFlow<RouteUiState> = _state.asStateFlow()

    fun start() {
        if (tickJob?.isActive == true) return
        tickJob = scope.launch {
            while (isActive) {
                delay(1000L)
                tickCount++
                val advance = tickCount % 4 == 0
                _state.update { cur ->
                    val n = cur.stops.size.coerceAtLeast(1)
                    val moved = cur.vehicles.map { v ->
                        val baseIdx = (v.stopIndex ?: 0).coerceIn(0, n - 1)
                        val nextIdx = if (advance) (baseIdx + 1) % n else baseIdx
                        val a = cur.stops[nextIdx]
                        val b = cur.stops[(nextIdx + 1) % n]
                        val frac = (tickCount % 4) / 4.0
                        v.copy(
                            lat = a.lat + (b.lat - a.lat) * frac,
                            lng = a.lng + (b.lng - a.lng) * frac,
                            heading = bearingDegrees(a.lat, a.lng, b.lat, b.lng),
                            stopIndex = nextIdx,
                        )
                    }
                    buildState(branch = selectedBranch, vehicles = moved)
                }
            }
        }
    }

    fun stop() { tickJob?.cancel(); tickJob = null }

    fun selectBranch(routeTCd: String?) {
        val wasReverse = selectedBranch == "1"
        val isReverse = routeTCd == "1"
        selectedBranch = routeTCd
        val orderedIds = if (isReverse) spec.stopIds.asReversed() else spec.stopIds
        val n = orderedIds.size.coerceAtLeast(1)
        val adjusted = if (wasReverse != isReverse) {
            _state.value.vehicles.map { v ->
                val idx = (n - 1 - (v.stopIndex ?: 0)).coerceIn(0, n - 1)
                val s = SampleData.stopsById[orderedIds[idx]]
                if (s != null) v.copy(lat = s.lat, lng = s.lng, stopIndex = idx) else v.copy(stopIndex = idx)
            }
        } else _state.value.vehicles
        _state.value = buildState(branch = routeTCd, vehicles = adjusted)
    }

    private fun buildState(branch: String?, vehicles: List<VehicleView>): RouteUiState {
        val reverse = branch == "1"
        val orderedIds = if (reverse) spec.stopIds.asReversed() else spec.stopIds
        val n = orderedIds.size.coerceAtLeast(1)
        val clamped = vehicles.map { v ->
            val idx = (v.stopIndex ?: 0).coerceIn(0, n - 1)
            val s = SampleData.stopsById[orderedIds[idx]]
            if (s != null && v.stopIndex == null) v.copy(lat = s.lat, lng = s.lng, stopIndex = idx) else v.copy(stopIndex = idx)
        }
        val firstIdx = clamped.mapNotNull { it.stopIndex }.minOrNull()
        val rows = orderedIds.mapIndexedNotNull { idx, bsId ->
            val info = SampleData.stopsById[bsId] ?: return@mapIndexedNotNull null
            RouteStopRow(info.bsId, info.name, idx, info.lat, info.lng, firstIdx != null && idx < firstIdx, clamped.filter { it.stopIndex == idx }.map { it.id })
        }
        return RouteUiState(
            loading = false, routeId = spec.routeId, routeNo = spec.routeNo, region = spec.region, express = spec.express,
            headsign = if (reverse) spec.reverseHeadsign else spec.forwardHeadsign,
            branches = spec.branches.map { it.copy(selected = it.routeTCd == branch) },
            stops = rows, vehicles = clamped, polyline = SampleData.polylineFor(orderedIds),
        )
    }
}

class StopStore(private val bsId: String, private val favorites: FavoritesStore? = null) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val stopInfo = SampleData.stopsById[bsId]
        ?: SampleData.StopInfo(bsId, "정류장 $bsId", SampleData.CENTER_LAT, SampleData.CENTER_LNG, bsId, "649")

    private val _state = MutableStateFlow(
        StopUiState(false, stopInfo.bsId, stopInfo.name, stopInfo.lat, stopInfo.lng, SampleData.arrivalsForStop(stopInfo.bsId), isFav(favorites?.items?.value.orEmpty())),
    )
    val state: StateFlow<StopUiState> = _state.asStateFlow()

    private val favListener: (List<Favorite>) -> Unit = { list -> _state.update { it.copy(favorited = isFav(list)) } }

    init { favorites?.addWeakListener(favListener) }

    fun start() {
        if (job?.isActive == true) return
        val fav = favorites ?: return
        job = scope.launch { fav.items.collect { list -> _state.update { it.copy(favorited = isFav(list)) } } }
    }

    fun stop() { job?.cancel(); job = null }

    private fun isFav(list: List<Favorite>): Boolean = list.any { it.bsId == bsId || it.id == bsId || it.id == "stop:$bsId" }
}

class SearchStore {
    private val _state = MutableStateFlow(SearchUiState(query = "", hits = emptyList(), loading = false))
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    fun query(text: String) {
        val q = text.trim()
        val hits = if (q.isEmpty()) emptyList() else SampleData.searchHits.filter { hit ->
            hit.title.contains(q, ignoreCase = true) || hit.subtitle.contains(q, ignoreCase = true) ||
                hit.bsId?.contains(q, ignoreCase = true) == true || hit.routeId?.contains(q, ignoreCase = true) == true
        }
        _state.value = SearchUiState(query = text, hits = hits, loading = false)
    }
}

class FavoritesStore(initial: List<Favorite> = SampleData.initialFavorites) {
    private val _items = MutableStateFlow(initial)
    val items: StateFlow<List<Favorite>> = _items.asStateFlow()
    private val listeners = CopyOnWriteArrayList<WeakReference<(List<Favorite>) -> Unit>>()

    internal fun addWeakListener(listener: (List<Favorite>) -> Unit) { listeners.add(WeakReference(listener)) }

    fun add(f: Favorite) {
        _items.update { list ->
            val exists = list.any {
                it.id == f.id || (f.bsId != null && it.kind == FavKind.Stop && it.bsId == f.bsId) ||
                    (f.routeId != null && it.kind == FavKind.Route && it.routeId == f.routeId)
            }
            if (exists) list else list + f
        }
        notifyListeners()
    }

    fun remove(id: String) {
        _items.update { list ->
            list.filterNot { it.id == id || it.bsId == id || it.routeId == id || it.id == "stop:$id" || it.id == "route:$id" }
        }
        notifyListeners()
    }

    fun move(from: Int, to: Int) {
        _items.update { list ->
            if (from !in list.indices || to !in list.indices || from == to) list
            else list.toMutableList().apply { add(to, removeAt(from)) }
        }
        notifyListeners()
    }

    private fun notifyListeners() {
        val current = _items.value
        val stale = listeners.filter { it.get() == null }
        if (stale.isNotEmpty()) listeners.removeAll(stale)
        listeners.forEach { it.get()?.invoke(current) }
    }
}

class SettingsStore(initial: ThemePref = ThemePref.System) {
    private val _theme = MutableStateFlow(initial)
    val theme: StateFlow<ThemePref> = _theme.asStateFlow()
    fun setTheme(t: ThemePref) { _theme.value = t }
}

private fun bearingDegrees(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
    val dLat = lat2 - lat1
    val dLng = (lng2 - lng1) * cos(lat1 * PI / 180.0)
    if (dLat == 0.0 && dLng == 0.0) return 0f
    return ((atan2(dLng, dLat) * 180.0 / PI + 360.0) % 360.0).toFloat()
}
