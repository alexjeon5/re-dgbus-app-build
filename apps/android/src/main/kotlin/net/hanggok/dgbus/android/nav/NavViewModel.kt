package net.hanggok.dgbus.android.nav

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.hanggok.dgbus.Dgbus
import net.hanggok.dgbus.android.ride.RideSession
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.store.HomeStore
import net.hanggok.dgbus.store.RouteStore
import net.hanggok.dgbus.store.SearchAction
import net.hanggok.dgbus.store.SearchStore
import net.hanggok.dgbus.store.StartPosition
import net.hanggok.dgbus.store.StopStore

class NavViewModel(
    private val handle: SavedStateHandle,
    private val dgbus: Dgbus,
) : ViewModel() {

    private val _nav = MutableStateFlow(
        NavState.decode(handle.get<List<String>>(KEY_STACK)),
    )
    val nav: StateFlow<NavState> = _nav.asStateFlow()

    private var mapFocusSeq = 0
    private val _mapFocus = MutableStateFlow<MapFocus?>(null)
    val mapFocus: StateFlow<MapFocus?> = _mapFocus.asStateFlow()

    private var startRequested = false
    private val _startPos = MutableStateFlow<StartPosition?>(null)

    /** Where the map starts on first launch: GPS if given, else the IP lookup (A12). Null until resolved or when unknown. */
    val startPos: StateFlow<StartPosition?> = _startPos.asStateFlow()

    private val homeRegistry = StoreRegistry<HomeStore>(
        start = { it.start() },
        stop = { it.stop() },
    )
    private val routeRegistry = StoreRegistry<RouteStore>(
        start = { it.start() },
        stop = { it.stop() },
    )
    private val stopRegistry = StoreRegistry<StopStore>(
        start = { it.start() },
        stop = { it.stop() },
    )
    private val searchRegistry = StoreRegistry<SearchStore>(
        start = {},
        stop = {},
    )

    fun push(dest: Dest) {
        if (dest is Dest.Route && dest.followVehicleId != null) {
            followSeq += 1
            _routeFollow.value = RouteFollow(dest.id, dest.followVehicleId, followSeq)
            updateNav(_nav.value.push(dest.copy(followVehicleId = null)))
            return
        }
        updateNav(_nav.value.push(dest))
    }

    private var followSeq = 0
    private val _routeFollow = MutableStateFlow<RouteFollow?>(null)

    /** A bus the route screen should follow once it shows it (a route opened from a bus on home). */
    val routeFollow: StateFlow<RouteFollow?> = _routeFollow.asStateFlow()

    fun clearRouteFollow(seq: Int) {
        if (_routeFollow.value?.seq == seq) _routeFollow.value = null
    }

    fun pop(): Boolean {
        val current = _nav.value
        if (current.isHome) return false
        updateNav(current.pop())
        return true
    }

    /** Closes the stop screens above the route [dest]; the route screen shows again. */
    fun popTo(dest: Dest): Boolean {
        val current = _nav.value
        val next = current.popTo(dest)
        if (next == current) return false
        updateNav(next)
        return true
    }

    private var focusSeq = 0
    private val _routeFocus = MutableStateFlow<StopFocus?>(null)

    /** A stop the route screen should scroll to and centre on (stop screen "반대 방향"). */
    val routeFocus: StateFlow<StopFocus?> = _routeFocus.asStateFlow()

    fun focusRouteStop(routeId: String, bsId: String, lat: Double?, lng: Double?) {
        focusSeq += 1
        _routeFocus.value = StopFocus(routeId, bsId, lat, lng, focusSeq)
    }

    /** A route opened from one of a stop's arrival rows: shown in the row's direction, with that stop centred and highlighted. */
    fun openRouteAtStop(routeId: String, routeNo: String?, bsId: String, moveDir: String?, stop: CatalogStopUi?) {
        if (moveDir != null) routeStore(routeId, routeNo).setDir(moveDir)
        push(Dest.Route(routeId, routeNo))
        focusRouteStop(routeId, bsId, stop?.lat, stop?.lng)
    }

    fun clearRouteFocus(seq: Int) {
        if (_routeFocus.value?.seq == seq) _routeFocus.value = null
    }

    fun remove(dest: Dest): Boolean {
        val current = _nav.value
        val next = current.remove(dest)
        if (next == current) return false
        updateNav(next)
        return true
    }

    /** Resolves [startPos] once per process; [gpsLat]/[gpsLng] are null when no GPS fix is available. */
    fun resolveStartPosition(gpsLat: Double?, gpsLng: Double?) {
        if (startRequested) return
        startRequested = true
        viewModelScope.launch {
            try {
                _startPos.value = dgbus.startPosition(gpsLat, gpsLng)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // No start position: the map keeps its default centre.
            }
        }
    }

    /** Opens what a `dgbus://route|stop` link points at. A route number is resolved to its route id first. */
    fun openDeepLink(link: DeepLink) {
        when (link) {
            is DeepLink.Stop -> push(Dest.Stop(link.bsId))
            is DeepLink.Route -> {
                if (looksLikeRouteId(link.token)) {
                    push(Dest.Route(link.token))
                    return
                }
                viewModelScope.launch {
                    val resolved = resolveRouteNumber(link.token)
                    push(resolved ?: Dest.Route(link.token, link.token))
                }
            }
        }
    }

    private suspend fun resolveRouteNumber(number: String): Dest.Route? {
        val search = dgbus.searchStore()
        return try {
            when (val action = search.submitNow(number)) {
                is SearchAction.OpenRoute -> action.branches.firstOrNull()?.let { Dest.Route(it.id, it.title) }
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            search.close()
        }
    }

    fun focusMap(lat: Double, lng: Double) {
        mapFocusSeq += 1
        _mapFocus.value = MapFocus(lat = lat, lng = lng, seq = mapFocusSeq)
    }

    fun clearMapFocus() {
        _mapFocus.value = null
    }

    fun homeStore(): HomeStore =
        homeRegistry.getOrCreate(KEY_HOME) { dgbus.homeStore() }

    fun acquireHome(): HomeStore =
        homeRegistry.acquire(KEY_HOME) { dgbus.homeStore() }

    fun releaseHome() {
        homeRegistry.release(KEY_HOME)
    }

    fun routeStore(id: String, routeNo: String? = null): RouteStore =
        routeRegistry.getOrCreate(id) { dgbus.routeStore(id, routeNo) }

    fun acquireRoute(id: String, routeNo: String? = null): RouteStore =
        routeRegistry.acquire(id) { dgbus.routeStore(id, routeNo) }

    fun releaseRoute(id: String) {
        routeRegistry.release(id)
        pruneStores()
    }

    fun stopStore(id: String): StopStore =
        stopRegistry.getOrCreate(id) { dgbus.stopStore(id) }

    fun acquireStop(id: String): StopStore =
        stopRegistry.acquire(id) { dgbus.stopStore(id) }

    fun releaseStop(id: String) {
        stopRegistry.release(id)
        pruneStores()
    }

    fun searchStore(): SearchStore =
        searchRegistry.getOrCreate(KEY_SEARCH) { dgbus.searchStore() }

    override fun onCleared() {
        homeRegistry.clear()
        routeRegistry.clear()
        stopRegistry.clear()
        searchRegistry.clear()
        // A ride in progress goes on without the screens: its route store keeps running on its own.
        RideSession.onHostCleared()
    }

    private fun updateNav(next: NavState) {
        if (next == _nav.value) return
        _nav.value = next
        handle[KEY_STACK] = ArrayList(next.encode())
        pruneStores(next)
    }

    private fun pruneStores(state: NavState = _nav.value) {
        val routeKeys = state.stack.filterIsInstance<Dest.Route>().map { it.id }.toSet()
        val stopKeys = state.stack.filterIsInstance<Dest.Stop>().map { it.id }.toSet()
        routeRegistry.retainOnly(routeKeys)
        stopRegistry.retainOnly(stopKeys)
    }

    companion object {
        private const val KEY_STACK = "nav_stack"
        private const val KEY_HOME = "home"
        private const val KEY_SEARCH = "search"

        fun factory(dgbus: Dgbus): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                return NavViewModel(
                    handle = extras.createSavedStateHandle(),
                    dgbus = dgbus,
                ) as T
            }
        }
    }
}
