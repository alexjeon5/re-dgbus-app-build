package net.hanggok.dgbus.android.nav

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.hanggok.dgbus.Dgbus
import net.hanggok.dgbus.store.HomeStore
import net.hanggok.dgbus.store.RouteStore
import net.hanggok.dgbus.store.SearchStore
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
        updateNav(_nav.value.push(dest))
    }

    fun pop(): Boolean {
        val current = _nav.value
        if (current.isHome) return false
        updateNav(current.pop())
        return true
    }

    fun remove(dest: Dest): Boolean {
        val current = _nav.value
        val next = current.remove(dest)
        if (next == current) return false
        updateNav(next)
        return true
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
