// Stand-in fake implementation for the KMP :shared module (package net.hanggok.dgbus).
// Replace when :shared lands: add implementation(project(":shared")), delete this fake package,
// and construct PlatformDeps(context) per the real expect/actual declaration.
package net.hanggok.dgbus

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

data class DgbusConfig(val baseUrl: String = "https://test.hanggok.net", val protocolVersion: Int = 2)

class PlatformDeps(val context: Context? = null)

class SecureStore {
    private val map = ConcurrentHashMap<String, String>()
    fun get(key: String): String? = map[key]
    fun put(key: String, value: String) { map[key] = value }
    fun remove(key: String) { map.remove(key) }
}

sealed interface ConnectionState {
    data object Connecting : ConnectionState
    data object Live : ConnectionState
    data object Polling : ConnectionState
    data object Offline : ConnectionState
    data object UpdateRequired : ConnectionState
}

sealed interface AuthState {
    data object NotRequired : AuthState
    data object NeedsLogin : AuthState
    data class Authenticated(val expiresAt: Long? = null) : AuthState
    data object Expired : AuthState
}

class AuthManager(
    initialState: AuthState = AuthState.NotRequired,
    private val loginEndpoint: String = "https://test.hanggok.net/login",
) {
    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    fun loginUrl(): String = loginEndpoint

    suspend fun completeLogin(callbackUrl: String): Result<Unit> {
        _state.value = AuthState.Authenticated(System.currentTimeMillis() + 365L * 86_400_000L)
        return Result.success(Unit)
    }

    suspend fun logout() {
        _state.value = AuthState.NeedsLogin
    }
}

enum class Region { Daegu, Gyeongsan, Yeongcheon }
enum class ThemePref { System, Light, Dark }
enum class FavKind { Stop, Route }

data class Favorite(val id: String, val kind: FavKind, val title: String, val subtitle: String, val bsId: String? = null, val routeId: String? = null)

data class VehicleView(
    val id: String, val routeId: String, val routeNo: String, val region: Region,
    val express: Boolean, val lowFloor: Boolean?, val lat: Double, val lng: Double,
    val heading: Float, val plate: String?, val stopIndex: Int?,
)

data class ArrivalRow(
    val routeId: String, val routeNo: String, val region: Region, val express: Boolean,
    val lowFloor: Boolean?, val etaText: String, val stopsLeftText: String?, val dirLabel: String?,
)

data class StopSummary(val bsId: String, val name: String, val lat: Double, val lng: Double, val distanceM: Int?, val sub: String?)

data class HomeUiState(
    val loading: Boolean, val nearbyStops: List<StopSummary>, val buses: List<VehicleView>,
    val arrivalsByStop: Map<String, List<ArrivalRow>>, val zoomHint: Boolean,
)

data class BranchChip(val routeTCd: String?, val label: String, val selected: Boolean)

data class RouteStopRow(
    val bsId: String, val name: String, val index: Int, val lat: Double, val lng: Double,
    val passed: Boolean, val vehicleIds: List<String>,
)

data class RouteUiState(
    val loading: Boolean, val routeId: String, val routeNo: String, val region: Region,
    val express: Boolean, val headsign: String, val branches: List<BranchChip>,
    val stops: List<RouteStopRow>, val vehicles: List<VehicleView>, val polyline: List<Pair<Double, Double>>,
)

data class StopUiState(
    val loading: Boolean, val bsId: String, val name: String, val lat: Double, val lng: Double,
    val arrivals: List<ArrivalRow>, val favorited: Boolean,
)

data class SearchHit(
    val kind: FavKind, val title: String, val subtitle: String, val bsId: String?,
    val routeId: String?, val region: Region?, val express: Boolean,
)

data class SearchUiState(val query: String, val hits: List<SearchHit>, val loading: Boolean)
