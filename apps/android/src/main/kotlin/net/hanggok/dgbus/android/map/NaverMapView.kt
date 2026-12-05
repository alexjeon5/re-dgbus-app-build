package net.hanggok.dgbus.android

import android.graphics.PointF
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.naver.maps.geometry.LatLng
import com.naver.maps.geometry.LatLngBounds
import com.naver.maps.map.CameraAnimation
import com.naver.maps.map.CameraPosition
import com.naver.maps.map.CameraUpdate
import com.naver.maps.map.MapView
import com.naver.maps.map.NaverMap
import com.naver.maps.map.NaverMapSdk
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.RouteSign
import net.hanggok.dgbus.android.ui.SectionHeader
import net.hanggok.dgbus.android.ui.isDarkTheme
import net.hanggok.dgbus.android.ui.regionColor
import net.hanggok.dgbus.map.MapInsets
import net.hanggok.dgbus.map.MapMath
import net.hanggok.dgbus.store.CatalogStopUi
import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

data class LatLngD(val lat: Double, val lng: Double)

/** A vehicle with a known position, as the grid placeholder lists it (no live map). */
data class MapBus(
    val id: String,
    val routeId: String?,
    val routeNo: String,
    val region: Region,
    val express: Boolean,
    val lat: Double,
    val lng: Double,
    val plate: String?,
    val stopLevel: Boolean = false,
    val lowFloor: Boolean? = null,
    /** Server heading; the bearing of the last movement takes over once the bus moves. */
    val heading: Double? = null,
    val dir: String? = null,
    /** GPS age 11-30 s: drawn at .45 opacity. */
    val stale: Boolean = false,
)

/** A stop as the grid placeholder lists it. */
data class MapStop(
    val bsId: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val index: Int = 0,
    val end: Boolean = false,
    val dimmed: Boolean = false,
    val thin: Boolean = false,
)

/** Route line: [active] direction in the sign colour, the other one grey and thinner. */
data class MapLine(val coords: List<Pair<Double, Double>>, val active: Boolean = true)

/** Map content padding in px: the part of the map covered by a sheet or a side panel. */
data class MapInsetsPx(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0) {
    companion object {
        val Zero = MapInsetsPx()
    }
}

/** Web `mapInsets` guard (shared [MapMath]): when less than 120 px stay on an axis, that axis' insets are dropped. */
fun effectiveInsets(raw: MapInsetsPx, viewW: Int, viewH: Int): MapInsetsPx {
    val e: MapInsets = MapMath.effectiveInsets(raw.toMapInsets(), viewW.toDouble(), viewH.toDouble())
    return MapInsetsPx(e.left.roundToInt(), e.top.roundToInt(), e.right.roundToInt(), e.bottom.roundToInt())
}

const val NAVER_AUTH_FAILED_MESSAGE = "네이버 지도 인증 실패: NCP 콘솔의 Web 서비스 URL 등록을 확인하세요"
const val NAVER_LOAD_FAILED_MESSAGE = "네이버 지도를 불러오지 못했어요"

private val DefaultDaeguCenter = LatLngD(35.8714, 128.6014)
private const val DefaultZoom = 13.0
private const val FitPaddingDp = 40

internal fun shouldForwardCameraIdle(firstIdleConsumed: Boolean, programmatic: Boolean): Boolean =
    firstIdleConsumed && !programmatic

private class CameraIdleGate {
    var firstIdleConsumed: Boolean = false
    var programmaticMove: Boolean = false
}

/** Finger on the map: the follow pan waits (web: no pull while touching). */
private class TouchState {
    var down = false
}

/** One gesture on the map: where it started, so a drag can be told from a pinch (web: only a drag releases). */
private class GestureState {
    var startTarget: LatLng? = null
    var startZoom = 0.0
    var multiTouch = false
}

private class FitState {
    var lastRequest = 0
    var pendingBounds: LatLngBounds? = null
    /** Bounds of the last route fit and the end of its refit window (0 = no refit; a drag clears it). */
    var refitBounds: LatLngBounds? = null
    var refitUntilMs = 0L
    var viewport: ViewportKey? = null
}

/**
 * The one shared map. The screens' [SceneLayer] decides what is drawn; this composable owns the SDK view, the
 * camera (content padding from the covering sheet/panel, focus, route fit, follow) and the per-frame loop that
 * moves the buses ([MapOverlays]).
 */
@Composable
fun NaverMapView(
    modifier: Modifier = Modifier,
    scene: MapScene,
    catalog: List<CatalogStopUi> = emptyList(),
) {
    val context = LocalContext.current
    val isDark = isDarkTheme()
    val density = LocalDensity.current.density

    val sceneLayer = scene.effective()
    // The me dot is the home layer's even while a route or stop is open.
    val layer = if (sceneLayer != null && sceneLayer.me == null && scene.home?.me != null) {
        sceneLayer.copy(me = scene.home?.me, meAccM = sceneLayer.meAccM ?: scene.home?.meAccM)
    } else sceneLayer
    val rawInsets = sceneInsets(layer?.insets ?: MapInsetsPx.Zero, scene.panelLeftPx)

    var mapProblem by remember { mutableStateOf(if (BuildConfig.NAVER_CLIENT_ID.isBlank()) NAVER_LOAD_FAILED_MESSAGE else null) }
    val usePlaceholder = mapProblem != null

    if (!usePlaceholder) {
        DisposableEffect(context) {
            val sdk = runCatching { NaverMapSdk.getInstance(context) }.getOrNull()
            if (sdk == null) {
                mapProblem = NAVER_LOAD_FAILED_MESSAGE
            } else {
                sdk.onAuthFailedListener = NaverMapSdk.OnAuthFailedListener {
                    mapProblem = NAVER_AUTH_FAILED_MESSAGE
                }
            }
            onDispose {
                runCatching { sdk?.onAuthFailedListener = null }
            }
        }
    }

    val currentScene by rememberUpdatedState(scene)
    val currentLayer by rememberUpdatedState(layer)

    val mapView = remember(context) {
        if (usePlaceholder) null else runCatching { MapView(context) }.getOrNull()
    }
    if (usePlaceholder || mapView == null) {
        if (!usePlaceholder) LaunchedEffect(Unit) { mapProblem = NAVER_LOAD_FAILED_MESSAGE }
        MapPlaceholder(
            modifier = modifier,
            message = mapProblem ?: NAVER_LOAD_FAILED_MESSAGE,
            buses = layer?.vehicles.orEmpty().mapNotNull { v ->
                val lat = v.lat
                val lng = v.lng
                if (lat == null || lng == null) null
                else MapBus(v.id, v.routeId, v.routeNo, v.region, v.express, lat, lng, v.plate)
            },
            stops = layer?.routeStops.orEmpty().mapIndexedNotNull { i, s ->
                s.bsId?.let { MapStop(it, s.name, s.lat, s.lng, index = i) }
            },
            selectedBsId = layer?.selectedBsId,
            onStopTap = { currentScene.effective()?.onStopTap?.invoke(it) },
            onBusTap = { bus ->
                currentLayer?.vehicles?.firstOrNull { it.id == bus.id }?.let { v ->
                    currentScene.effective()?.onVehicleTap?.invoke(v)
                }
            },
        )
        return
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val currentCenter by rememberUpdatedState(scene.center)
    val currentRecenterRequest by rememberUpdatedState(scene.recenterRequest)
    val currentRawInsets by rememberUpdatedState(rawInsets)

    var naverMap by remember(mapView) { mutableStateOf<NaverMap?>(null) }
    var lastAppliedCenter by remember(mapView) { mutableStateOf<LatLngD?>(null) }
    var lastRecenterRequest by remember(mapView) { mutableIntStateOf(0) }
    var zoomInt by remember(mapView) { mutableIntStateOf(DefaultZoom.toInt()) }
    var viewW by remember(mapView) { mutableIntStateOf(0) }
    var viewH by remember(mapView) { mutableIntStateOf(0) }
    var idleTick by remember(mapView) { mutableIntStateOf(0) }
    var popover by remember(mapView) { mutableStateOf<ClusterPopoverState?>(null) }
    val idleGate = remember(mapView) { CameraIdleGate() }
    val touch = remember(mapView) { TouchState() }
    val gesture = remember(mapView) { GestureState() }
    val currentMap by rememberUpdatedState(naverMap)
    val fit = remember(mapView) { FitState() }
    val wake = remember(mapView) { Channel<Unit>(Channel.CONFLATED) }
    val reducedMotion = remember(context) {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
            .getOrDefault(false)
    }
    val overlays = remember(mapView, density) {
        MapOverlays(density, reducedMotion).also {
            it.callbacks = OverlayCallbacks(
                onVehicleTap = { v -> currentScene.effective()?.onVehicleTap?.invoke(v) },
                onStopTap = { id -> currentScene.effective()?.onStopTap?.invoke(id) },
                onCluster = { list, x, y -> popover = ClusterPopoverState(list, x, y) },
            )
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        var created = false
        var started = false
        var resumed = false
        var destroyed = false

        fun ensureCreated() {
            if (!created && !destroyed) {
                runCatching { mapView.onCreate(null) }.onFailure { mapProblem = NAVER_LOAD_FAILED_MESSAGE }
                created = true
            }
        }

        fun ensureStarted() {
            ensureCreated()
            if (!started && !destroyed) {
                runCatching { mapView.onStart() }
                started = true
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> ensureCreated()
                Lifecycle.Event.ON_START -> ensureStarted()
                Lifecycle.Event.ON_RESUME -> {
                    ensureStarted()
                    if (!resumed && !destroyed) {
                        runCatching { mapView.onResume() }
                        resumed = true
                        wake.trySend(Unit)
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    if (resumed && !destroyed) {
                        runCatching { mapView.onPause() }
                        resumed = false
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    if (started && !destroyed) {
                        runCatching { mapView.onStop() }
                        started = false
                    }
                }
                Lifecycle.Event.ON_DESTROY -> {
                    overlays.clear()
                    if (!destroyed) {
                        runCatching { mapView.onDestroy() }
                        destroyed = true
                    }
                }
                else -> Unit
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        runCatching {
            mapView.getMapAsync { map ->
                if (destroyed) return@getMapAsync
                val initial = currentCenter ?: DefaultDaeguCenter
                val initialZoom = if (currentCenter != null) {
                    focusZoom(DefaultZoom, currentScene.centerMinZoom, currentScene.centerKeepZoom)
                } else DefaultZoom
                map.cameraPosition = CameraPosition(LatLng(initial.lat, initial.lng), initialZoom)
                // The web keeps the bright map in dark mode too: markers use a fixed palette.
                map.mapType = NaverMap.MapType.Basic
                map.isNightModeEnabled = false
                map.uiSettings.apply {
                    isCompassEnabled = false
                    isScaleBarEnabled = false
                    isZoomControlEnabled = false
                    isLocationButtonEnabled = false
                    isIndoorLevelPickerEnabled = false
                    isTiltGesturesEnabled = false
                }
                zoomInt = floor(map.cameraPosition.zoom).toInt()
                overlays.viewBox = viewBoxOf(map)
                map.addOnCameraChangeListener { reason, _ ->
                    if (reason == CameraUpdate.REASON_GESTURE) {
                        idleGate.programmaticMove = false
                        // Only a pan releases the camera from the bus; a pinch/zoom does not (web: dragstart).
                        if (gestureReleasesFollow(map, gesture, density)) {
                            fit.refitUntilMs = 0L
                            currentScene.effective()?.onUserMove?.invoke()
                        }
                    }
                    val z = floor(map.cameraPosition.zoom).toInt()
                    if (z != zoomInt) zoomInt = z
                    overlays.viewBox = viewBoxOf(map)
                    wake.trySend(Unit)
                }
                map.addOnCameraIdleListener {
                    val forward = shouldForwardCameraIdle(
                        firstIdleConsumed = idleGate.firstIdleConsumed,
                        programmatic = idleGate.programmaticMove,
                    )
                    idleGate.firstIdleConsumed = true
                    idleGate.programmaticMove = false
                    if (forward) {
                        emitVisibleArea(map, viewW, viewH, currentRawInsets) { lat, lng, r ->
                            currentScene.effective()?.onCameraIdle?.invoke(lat, lng, r)
                        }
                    }
                    fit.pendingBounds?.let { b ->
                        fit.pendingBounds = null
                        if (extraFitStepWanted(map, b, viewW, viewH, currentRawInsets, density)) {
                            idleGate.programmaticMove = true
                            map.moveCamera(CameraUpdate.zoomBy(1.0).animate(CameraAnimation.Easing))
                        }
                    }
                    idleTick += 1
                }
                lastAppliedCenter = currentCenter
                lastRecenterRequest = currentRecenterRequest
                naverMap = map
            }
        }.onFailure {
            mapProblem = NAVER_LOAD_FAILED_MESSAGE
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            overlays.clear()
            naverMap = null
            if (resumed && !destroyed) {
                runCatching { mapView.onPause() }
                resumed = false
            }
            if (started && !destroyed) {
                runCatching { mapView.onStop() }
                started = false
            }
            if (!destroyed) {
                runCatching { mapView.onDestroy() }
                destroyed = true
            }
        }
    }

    // Content padding = the part of the map covered by the sheet / side panel. The SDK centres the camera in the
    // padded area, so focus, follow and fit land in the visible rectangle; the radius sent to the server is that of
    // the visible rectangle only (web `visibleArea`, shared MapMath).
    LaunchedEffect(naverMap, rawInsets, viewW, viewH) {
        val map = naverMap ?: return@LaunchedEffect
        if (viewW <= 0 || viewH <= 0) return@LaunchedEffect
        val eff = effectiveInsets(rawInsets, viewW, viewH)
        val cur = map.contentPadding
        if (cur[0] == eff.left && cur[1] == eff.top && cur[2] == eff.right && cur[3] == eff.bottom) return@LaunchedEffect
        map.setContentPadding(eff.left, eff.top, eff.right, eff.bottom)
        overlays.viewBox = viewBoxOf(map)
        wake.trySend(Unit)
        // Re-query once the layout settles (web scheduleAreaLayoutSync, 150 ms).
        delay(150)
        if (idleGate.firstIdleConsumed) {
            emitVisibleArea(map, viewW, viewH, rawInsets) { lat, lng, r -> currentScene.effective()?.onCameraIdle?.invoke(lat, lng, r) }
        }
    }

    LaunchedEffect(naverMap, scene.center, scene.recenterRequest) {
        val map = naverMap ?: return@LaunchedEffect
        val target = scene.center ?: return@LaunchedEffect
        val explicitRecenter = scene.recenterRequest != lastRecenterRequest
        if (explicitRecenter || target != lastAppliedCenter) {
            lastAppliedCenter = target
            lastRecenterRequest = scene.recenterRequest
            idleGate.programmaticMove = true
            val zoom = focusZoom(map.cameraPosition.zoom, scene.centerMinZoom, scene.centerKeepZoom)
            val update = CameraUpdate.scrollAndZoomTo(LatLng(target.lat, target.lng), zoom)
            val ms = scene.centerAnimMs
            map.moveCamera(if (ms != null) update.animate(CameraAnimation.Easing, ms) else update.animate(CameraAnimation.Easing))
        }
    }

    // Fit the active route: 40 dp + the covering sheet's inset on every side, then one more zoom step if it still
    // fills less than half of the padded rectangle.
    val fitRequest = layer?.fitRouteRequest ?: 0
    val fitStops = layer?.routeStops?.size ?: 0
    LaunchedEffect(naverMap, fitRequest, fitStops) {
        val map = naverMap ?: return@LaunchedEffect
        val l = currentLayer ?: return@LaunchedEffect
        if (fitRequest == 0 || fitRequest == fit.lastRequest) return@LaunchedEffect
        val points = fitPointsOf(l)
        if (points.isEmpty()) return@LaunchedEffect
        delay(60)
        fit.lastRequest = fitRequest
        val bounds = LatLngBounds.fromOrNull(points.map { LatLng(it.lat, it.lng) }) ?: return@LaunchedEffect
        fit.refitBounds = bounds
        fit.refitUntilMs = refitUntil(System.currentTimeMillis())
        fitRouteBounds(map, bounds, fit, idleGate, density)
    }

    // Rotation, keyboard or sheet height change while the route is fitted (web `S.refit`): fit it again for 1.5 s
    // after the last change, unless a bus is followed or the user dragged.
    val effForRefit = if (viewW > 0 && viewH > 0) effectiveInsets(rawInsets, viewW, viewH) else MapInsetsPx.Zero
    val viewport = ViewportKey(viewW, viewH, effForRefit.left, effForRefit.top, effForRefit.right, effForRefit.bottom)
    LaunchedEffect(naverMap, viewport) {
        val map = naverMap ?: return@LaunchedEffect
        val prev = fit.viewport
        fit.viewport = viewport
        if (!viewportChanged(prev, viewport)) return@LaunchedEffect
        fun wanted() = refitWanted(
            fit.refitUntilMs, System.currentTimeMillis(), currentLayer?.routeStops?.isNotEmpty() == true, currentLayer?.followedId,
        )
        if (!wanted()) return@LaunchedEffect
        delay(REFIT_DELAY_MS)
        val bounds = fit.refitBounds ?: return@LaunchedEffect
        if (!wanted()) return@LaunchedEffect
        fit.refitUntilMs = refitUntil(System.currentTimeMillis())
        fitRouteBounds(map, bounds, fit, idleGate, density)
    }

    // Scene sync: diff the screens' layer into overlays.
    LaunchedEffect(naverMap, layer, catalog, zoomInt, isDark, idleTick, viewW, viewH) {
        val map = naverMap ?: return@LaunchedEffect
        val l = layer
        if (l == null) {
            overlays.clear()
            return@LaunchedEffect
        }
        overlays.sync(
            map,
            ApplyCtx(
                layer = l, zoom = zoomInt, dark = isDark, catalog = catalog,
                nowMs = System.currentTimeMillis(), viewW = viewW, viewH = viewH,
                metersPerDp = map.projection.metersPerDp,
            ),
        )
        wake.trySend(Unit)
    }

    // Per-frame loop (~30 fps, Compose frame clock = Choreographer): replay the buses, tails, pulse, follow pan.
    // It sleeps while nothing moves and wakes on new data or camera changes.
    LaunchedEffect(naverMap, overlays) {
        val map = naverMap ?: return@LaunchedEffect
        var idle = 0
        var lastStyle = 0L
        var lastCluster = 0L
        var lastFollow = 0L
        var lastPan: LatLng? = null
        var lastKey: FollowKey? = null
        var kick: FollowKick? = null
        while (isActive) {
            if (idle >= IDLE_FRAMES || !overlays.hasBuses && !overlays.hasPulse) {
                val signalled = withTimeoutOrNull(STYLE_TICK_MS) { wake.receive(); true } == true
                if (signalled) idle = 0
            }
            val started = SystemClock.uptimeMillis()
            withFrameNanos { }
            val now = System.currentTimeMillis()
            var active = overlays.tick(now, map.projection.metersPerDp)
            if (now - lastStyle >= STYLE_TICK_MS) {
                lastStyle = now
                overlays.restyle(now)
                overlays.updateStopped(force = false, nowMs = now)
            }
            if (now - lastCluster >= CLUSTER_MS) {
                lastCluster = now
                overlays.recomputeCulling(map)
                overlays.recomputeClusters(map, viewW, viewH)
            }
            val l = currentLayer
            val followed = l?.followedId
            // Follow start (web `setFollow`): jump to the bus at once, zoom in to 16, even if it never moves. It waits
            // for the bus position (up to 10 s) when the bus is not in the scene yet.
            val key = FollowKey(followed, l != null && l.followCamera && followed != null)
            if (followKickWanted(lastKey, key)) {
                kick = FollowKick(key.id!!, l?.followKeepZoom == true, now)
                lastPan = null
            }
            lastKey = key
            val pending = kick
            if (pending != null) {
                val pos = overlays.vehiclePos(pending.id)
                when (followKickStep(pending, if (key.camera) followed else null, pos != null, now)) {
                    KickStep.Run -> {
                        kick = null
                        if (pos != null) {
                            lastFollow = now
                            lastPan = pos
                            idleGate.programmaticMove = true
                            map.moveCamera(
                                CameraUpdate.scrollAndZoomTo(
                                    pos, focusZoom(map.cameraPosition.zoom, FocusZooms.BUS, pending.keepZoom),
                                ),
                            )
                        }
                    }
                    KickStep.Wait -> active = true
                    KickStep.None -> kick = null
                }
            }
            if (l != null && l.followCamera && followed != null) {
                active = true
                if (followDue(now, lastFollow, touch.down)) {
                    val p = overlays.vehiclePos(followed)
                    if (p != null && p != lastPan) {
                        lastFollow = now
                        lastPan = p
                        idleGate.programmaticMove = true
                        map.moveCamera(CameraUpdate.scrollTo(p).animate(CameraAnimation.Linear, FOLLOW_PAN_MS))
                    }
                }
            } else {
                lastPan = null
            }
            if (active) idle = 0 else idle++
            val spent = SystemClock.uptimeMillis() - started
            if (spent < FRAME_MS) delay(FRAME_MS - spent)
        }
    }

    Box(
        modifier = modifier
            .onSizeChanged { viewW = it.width; viewH = it.height }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.count { it.pressed }
                        if (pressed > 0 && !touch.down) {
                            // A finger lands: remember where the gesture starts and stop a running follow pan at once.
                            currentMap?.let { m ->
                                gesture.startTarget = m.cameraPosition.target
                                gesture.startZoom = m.cameraPosition.zoom
                                gesture.multiTouch = false
                                if (currentLayer?.followCamera == true) runCatching { m.cancelTransitions() }
                            }
                        }
                        if (pressed > 1) gesture.multiTouch = true
                        touch.down = pressed > 0
                    }
                }
            },
    ) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { mapView })
        popover?.let { state ->
            ClusterPopover(
                state = state,
                onPick = { v ->
                    popover = null
                    currentScene.effective()?.onVehicleTap?.invoke(v)
                },
                onDismiss = { popover = null },
            )
        }
    }
}

/** Fits [bounds] with 40 dp around the content padding; the idle listener adds one more zoom step when it is still small. */
private fun fitRouteBounds(map: NaverMap, bounds: LatLngBounds, fit: FitState, idleGate: CameraIdleGate, density: Float) {
    val pad = (FitPaddingDp * density).roundToInt()
    idleGate.programmaticMove = true
    fit.pendingBounds = bounds
    map.moveCamera(CameraUpdate.fitBounds(bounds, pad, pad, pad, pad).animate(CameraAnimation.Easing))
}

/** Whether the gesture the camera is in the middle of is a pan (not a pinch) that moved far enough to release. */
private fun gestureReleasesFollow(map: NaverMap, gesture: GestureState, density: Float): Boolean {
    val start = gesture.startTarget ?: return true
    return runCatching {
        val cam = map.cameraPosition
        val proj = map.projection
        val a = proj.toScreenLocation(start)
        val b = proj.toScreenLocation(cam.target)
        val movedDp = kotlin.math.hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()) / density
        shouldReleaseFollow(gesture.multiTouch, cam.zoom - gesture.startZoom, movedDp)
    }.getOrDefault(true)
}

/** Visible view (padding area included) grown by 25 %: buses outside it skip `setPosition`. */
private fun viewBoxOf(map: NaverMap): GeoBox? {
    val b = runCatching { map.coveringBounds }.getOrNull() ?: return null
    if (!b.isValid) return null
    return GeoBox.grown(b.southLatitude, b.westLongitude, b.northLatitude, b.eastLongitude, 0.25)
}

/**
 * Centre and radius of the visible (padded) rectangle through the shared [MapMath]; the SDK's content bounds are the
 * fallback and the sanity check (a projection that disagrees by more than half is not trusted).
 */
private fun emitVisibleArea(
    map: NaverMap,
    viewW: Int,
    viewH: Int,
    insets: MapInsetsPx,
    sink: (Double, Double, Double) -> Unit,
) {
    val target = map.cameraPosition.target
    val bounds = map.contentBounds
    val boundsRadius = if (bounds.isValid) target.distanceTo(bounds.northEast) else null
    val area = runCatching {
        if (viewW <= 0 || viewH <= 0) return@runCatching null
        val proj = map.projection
        val centre = proj.fromScreenLocation(PointF(viewW / 2f, viewH / 2f))
        val mpp = proj.metersPerPixel
        if (mpp <= 0.0) null else visibleAreaOf(centre.latitude, centre.longitude, viewW, viewH, insets, mpp)
    }.getOrNull()
    if (area != null && (boundsRadius == null || abs(area.radiusM - boundsRadius) <= boundsRadius * 0.5)) {
        sink(area.lat, area.lng, area.radiusM.coerceIn(100.0, 50_000.0))
        return
    }
    sink(target.latitude, target.longitude, (boundsRadius ?: 1000.0).coerceIn(100.0, 50_000.0))
}

private fun extraFitStepWanted(
    map: NaverMap,
    bounds: LatLngBounds,
    viewW: Int,
    viewH: Int,
    insets: MapInsetsPx,
    density: Float,
): Boolean = runCatching {
    val proj = map.projection
    val sw = proj.toScreenLocation(bounds.southWest)
    val ne = proj.toScreenLocation(bounds.northEast)
    val eff = effectiveInsets(insets, viewW, viewH)
    val pad = 2 * FitPaddingDp * density
    needsExtraFitStep(
        boundsWpx = abs(ne.x - sw.x).toDouble(),
        boundsHpx = abs(sw.y - ne.y).toDouble(),
        rectWpx = (viewW - eff.left - eff.right - pad).toDouble(),
        rectHpx = (viewH - eff.top - eff.bottom - pad).toDouble(),
    )
}.getOrDefault(false)

/** Grid placeholder when the Naver SDK is unavailable: lists what the map would draw, taps still work. */
@Composable
private fun MapPlaceholder(
    modifier: Modifier,
    message: String,
    buses: List<MapBus>,
    stops: List<MapStop>,
    selectedBsId: String?,
    onStopTap: (String) -> Unit,
    onBusTap: (MapBus) -> Unit,
) {
    val colors = Dg.colors
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg2),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val step = 36.dp.toPx()
            val gridColor = colors.line
            var x = step
            while (x < size.width) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                x += step
            }
            var y = step
            while (y < size.height) {
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                y += step
            }
        }

        if (message.isNotBlank()) {
            Text(
                text = message,
                color = colors.fg,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 72.dp, start = 16.dp, end = 16.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.bg.copy(alpha = 0.92f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 96.dp, bottom = 260.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (buses.isNotEmpty()) {
                item(key = "hdr-buses") {
                    SectionHeader("운행 버스 ${buses.size}")
                }
                items(buses, key = { "bus-${it.id}" }) { bus ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.bg.copy(alpha = 0.85f))
                            .clickable { onBusTap(bus) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(regionColor(bus.region, bus.express, colors)),
                        )
                        Spacer(Modifier.width(8.dp))
                        RouteSign(routeNo = bus.routeNo, region = bus.region, express = bus.express)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = bus.plate ?: bus.id,
                            color = colors.fg,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (stops.isNotEmpty()) {
                item(key = "hdr-stops") {
                    Spacer(Modifier.height(6.dp))
                    SectionHeader("정류장 ${stops.size}")
                }
                items(stops, key = { "stop-${it.bsId}" }) { stop ->
                    val isSelected = stop.bsId == selectedBsId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) colors.accentSoft else colors.bg.copy(alpha = 0.85f))
                            .clickable { onStopTap(stop.bsId) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isSelected) colors.accent else colors.muted),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = stop.name,
                            color = colors.fg,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
