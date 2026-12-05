package net.hanggok.dgbus.android

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.store.MapLayers
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.VehicleUi

/**
 * What one screen wants on the single shared map (CONTRACT: every screen publishes raw shared types;
 * the map owns MotionEngine replay, plans (planRouteStops/planCatalogDots/expressPlan/stoppedStops/groupPills),
 * tails, rings, cluster badges and the camera).
 */
data class SceneLayer(
    /** Live vehicles; the map feeds them to MotionEngine and draws per frame. */
    val vehicles: List<VehicleUi> = emptyList(),
    /** Stops of the active direction of an open route (empty on home/stop). */
    val routeStops: List<RouteStopUi> = emptyList(),
    /** Official lines by direction key; [activeDir] one is drawn in the sign colour. */
    val lines: Map<String, List<List<LatLng>>> = emptyMap(),
    val activeDir: String? = null,
    /** Route number/region/express of the open route (sign colour of lines & stop dots). */
    val routeNo: String = "",
    val region: Region = Region.Unknown,
    val express: Boolean = false,
    val selectedBsId: String? = null,
    val followedId: String? = null,
    /** Stop the user chose to get off at (ride mode): always visible, distinct dot. */
    val rideTargetBsId: String? = null,
    val me: LatLngD? = null,
    val meAccM: Double? = null,
    /** Favourite stops drawn as star markers (home). */
    val starStops: List<CatalogStopUi> = emptyList(),
    /** Draw catalog dots (zoom >= 15) for stops not in the route. */
    val showCatalog: Boolean = true,
    /** Home with several buses: number pills instead of disc + plate. */
    val pill: Boolean = false,
    /** A route is open: other-direction buses dim, tails/express highlight apply. */
    val routeOpen: Boolean = false,
    val layers: MapLayers = MapLayers(),
    /** Vertical padding (sheet / search bar) in px; the left side comes from the side panels. */
    val insets: MapInsetsPx = MapInsetsPx.Zero,
    /** Increment to ask the map to fit the active route (padding 40 dp + insets, extra zoom step). */
    val fitRouteRequest: Int = 0,
    /** Camera follows [followedId] (700 ms ease); a user drag calls [onUserMove] and the screen clears it. */
    val followCamera: Boolean = false,
    /** The next follow start keeps the current zoom (a route opened from a bus on home) instead of zooming in to 16. */
    val followKeepZoom: Boolean = false,
    val onVehicleTap: (VehicleUi) -> Unit = {},
    val onStopTap: (String) -> Unit = {},
    val onCameraIdle: ((lat: Double, lng: Double, radiusM: Double) -> Unit)? = null,
    val onUserMove: () -> Unit = {},
)

/**
 * One full-screen map per flow (web architecture). Home, route and stop screens publish their layer;
 * the shell draws the highest-priority one and pads the map by whatever covers it.
 */
@Stable
class MapScene {
    var home by mutableStateOf<SceneLayer?>(null)
    var route by mutableStateOf<SceneLayer?>(null)
    var stop by mutableStateOf<SceneLayer?>(null)

    /** Width (px) of the side panels covering the map on two-pane layouts. */
    var panelLeftPx by mutableIntStateOf(0)

    var center by mutableStateOf<LatLngD?>(null)
    var recenterRequest by mutableIntStateOf(0)

    /** Zoom rule of the last [focus]: at least [centerMinZoom] (zoom in only), or the current zoom when [centerKeepZoom]. */
    var centerMinZoom by mutableDoubleStateOf(FocusZooms.BUS)
    var centerKeepZoom by mutableStateOf(false)

    /** Animation length of the last [focus]; null = the SDK default. */
    var centerAnimMs by mutableStateOf<Long?>(null)

    /**
     * Move the camera so the point sits in the middle of the VISIBLE (padded) area. Zoom goes in to [minZoom] and
     * never out, unless [keepZoom] (then the current zoom stays). [animMs] sets the pan length (null = SDK default).
     */
    fun focus(
        lat: Double,
        lng: Double,
        minZoom: Double = FocusZooms.BUS,
        keepZoom: Boolean = false,
        animMs: Long? = null,
    ) {
        centerMinZoom = minZoom
        centerKeepZoom = keepZoom
        centerAnimMs = animMs
        center = LatLngD(lat, lng)
        recenterRequest += 1
    }

    /** Layer actually drawn: route over stop over home; a stop opened from a route adds its highlight. */
    fun effective(): SceneLayer? {
        val r = route
        val s = stop
        val h = home
        return when {
            r != null && s != null -> r.copy(selectedBsId = s.selectedBsId ?: r.selectedBsId)
            r != null -> r
            s != null -> s
            else -> h
        }
    }
}

val LocalMapScene = compositionLocalOf { MapScene() }

/** True when the screen is a left side panel (tablet) and not a bottom sheet (phone). */
val LocalPanelMode = compositionLocalOf { false }
