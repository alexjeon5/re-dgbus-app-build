package net.hanggok.dgbus.android

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.PointF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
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
import com.naver.maps.map.CameraAnimation
import com.naver.maps.map.CameraPosition
import com.naver.maps.map.CameraUpdate
import com.naver.maps.map.MapView
import com.naver.maps.map.NaverMap
import com.naver.maps.map.NaverMapSdk
import com.naver.maps.map.overlay.Marker
import com.naver.maps.map.overlay.OverlayImage
import com.naver.maps.map.overlay.PathOverlay
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgColors
import net.hanggok.dgbus.android.ui.RouteSign
import net.hanggok.dgbus.android.ui.SectionHeader
import net.hanggok.dgbus.android.ui.isDarkTheme
import net.hanggok.dgbus.android.ui.regionColor
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

data class LatLngD(val lat: Double, val lng: Double)

/** A vehicle with a known position. [stopLevel] = last passed stop, not a GPS fix: drawn hollow. */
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
)

data class MapStop(val bsId: String, val name: String, val lat: Double, val lng: Double)

private val DefaultDaeguCenter = LatLngD(35.8714, 128.6014)
private const val DefaultZoom = 14.5
private const val MinimalZoom = 16.0

internal fun shouldForwardCameraIdle(firstIdleConsumed: Boolean, programmatic: Boolean): Boolean =
    firstIdleConsumed && !programmatic

private class CameraIdleGate {
    var firstIdleConsumed: Boolean = false
    var programmaticMove: Boolean = false
}

@Composable
fun NaverMapView(
    modifier: Modifier = Modifier,
    center: LatLngD? = null,
    buses: List<MapBus> = emptyList(),
    stops: List<MapStop> = emptyList(),
    polyline: List<Pair<Double, Double>> = emptyList(),
    selectedBsId: String? = null,
    onCameraIdle: (lat: Double, lng: Double, radiusM: Double) -> Unit = { _, _, _ -> },
    onStopTap: (String) -> Unit = {},
    onBusTap: (MapBus) -> Unit = {},
    recenterRequest: Int = 0,
    minimal: Boolean = false,
) {
    val context = LocalContext.current
    val colors = Dg.colors
    val isDark = isDarkTheme()
    val density = LocalDensity.current

    var usePlaceholder by remember { mutableStateOf(BuildConfig.NAVER_CLIENT_ID.isBlank()) }

    if (!usePlaceholder) {
        DisposableEffect(context) {
            val sdk = runCatching { NaverMapSdk.getInstance(context) }.getOrNull()
            if (sdk == null) {
                usePlaceholder = true
            } else {
                sdk.onAuthFailedListener = NaverMapSdk.OnAuthFailedListener {
                    usePlaceholder = true
                }
            }
            onDispose {
                runCatching { sdk?.onAuthFailedListener = null }
            }
        }
    }

    if (usePlaceholder) {
        MapPlaceholder(
            modifier = modifier,
            buses = buses,
            stops = stops,
            selectedBsId = selectedBsId,
            onStopTap = onStopTap,
            onBusTap = onBusTap,
            minimal = minimal,
        )
        return
    }

    val mapView = remember(context) {
        runCatching { MapView(context) }.getOrNull()
    }
    if (mapView == null) {
        LaunchedEffect(Unit) { usePlaceholder = true }
        MapPlaceholder(
            modifier = modifier,
            buses = buses,
            stops = stops,
            selectedBsId = selectedBsId,
            onStopTap = onStopTap,
            onBusTap = onBusTap,
            minimal = minimal,
        )
        return
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val currentCenter by rememberUpdatedState(center)
    val currentRecenterRequest by rememberUpdatedState(recenterRequest)
    val currentOnCameraIdle by rememberUpdatedState(onCameraIdle)
    val currentOnStopTap by rememberUpdatedState(onStopTap)
    val currentOnBusTap by rememberUpdatedState(onBusTap)

    var naverMap by remember(mapView) { mutableStateOf<NaverMap?>(null) }
    var lastAppliedCenter by remember(mapView) { mutableStateOf<LatLngD?>(null) }
    var lastRecenterRequest by remember(mapView) { mutableIntStateOf(0) }
    val idleGate = remember(mapView) { CameraIdleGate() }
    val overlayState = remember(mapView) { MapOverlayState() }

    DisposableEffect(lifecycleOwner, mapView) {
        var created = false
        var started = false
        var resumed = false
        var destroyed = false

        fun ensureCreated() {
            if (!created && !destroyed) {
                runCatching { mapView.onCreate(null) }.onFailure { usePlaceholder = true }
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
                    overlayState.clear()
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
                val initialZoom = if (minimal) MinimalZoom else DefaultZoom
                map.cameraPosition = CameraPosition(LatLng(initial.lat, initial.lng), initialZoom)
                map.uiSettings.apply {
                    isCompassEnabled = false
                    isScaleBarEnabled = false
                    isZoomControlEnabled = false
                    isLocationButtonEnabled = false
                    isIndoorLevelPickerEnabled = false
                    isTiltGesturesEnabled = false
                    if (minimal) {
                        isRotateGesturesEnabled = false
                    }
                }
                if (!minimal) {
                    map.addOnCameraChangeListener { reason, _ ->
                        if (reason == CameraUpdate.REASON_GESTURE) {
                            idleGate.programmaticMove = false
                        }
                    }
                    map.addOnCameraIdleListener {
                        val forward = shouldForwardCameraIdle(
                            firstIdleConsumed = idleGate.firstIdleConsumed,
                            programmatic = idleGate.programmaticMove,
                        )
                        idleGate.firstIdleConsumed = true
                        idleGate.programmaticMove = false
                        if (forward) {
                            val target = map.cameraPosition.target
                            val bounds = map.contentBounds
                            val radiusM = if (bounds.isValid) {
                                target.distanceTo(bounds.northEast).coerceIn(100.0, 50_000.0)
                            } else {
                                1000.0
                            }
                            currentOnCameraIdle(target.latitude, target.longitude, radiusM)
                        }
                    }
                }
                lastAppliedCenter = currentCenter
                lastRecenterRequest = currentRecenterRequest
                naverMap = map
            }
        }.onFailure {
            usePlaceholder = true
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            overlayState.clear()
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

    LaunchedEffect(naverMap, isDark) {
        val map = naverMap ?: return@LaunchedEffect
        map.mapType = if (isDark) NaverMap.MapType.Navi else NaverMap.MapType.Basic
        map.isNightModeEnabled = isDark
    }

    LaunchedEffect(naverMap, center, recenterRequest, minimal) {
        val map = naverMap ?: return@LaunchedEffect
        val target = center ?: return@LaunchedEffect
        val explicitRecenter = recenterRequest != lastRecenterRequest
        if (explicitRecenter || target != lastAppliedCenter) {
            lastAppliedCenter = target
            lastRecenterRequest = recenterRequest
            idleGate.programmaticMove = true
            val targetZoom = if (minimal) MinimalZoom else max(map.cameraPosition.zoom, 15.0)
            map.moveCamera(
                CameraUpdate.scrollAndZoomTo(LatLng(target.lat, target.lng), targetZoom)
                    .animate(CameraAnimation.Easing),
            )
        }
    }

    val busSizePx = with(density) { 16.dp.toPx().roundToInt().coerceAtLeast(16) }
    val stopSizePx = with(density) { 10.dp.toPx().roundToInt().coerceAtLeast(10) }
    val selectedStopSizePx = with(density) { 14.dp.toPx().roundToInt().coerceAtLeast(14) }
    val strokePx = with(density) { 2.dp.toPx() }
    val pathWidthPx = with(density) { 4.dp.toPx().roundToInt().coerceAtLeast(4) }
    val pathOutlinePx = with(density) { 1.dp.toPx().roundToInt().coerceAtLeast(1) }

    LaunchedEffect(naverMap, buses, stops, polyline, selectedBsId, colors) {
        val map = naverMap ?: return@LaunchedEffect
        overlayState.syncBuses(
            map = map,
            buses = buses,
            colors = colors,
            sizePx = busSizePx,
            strokePx = strokePx,
            onBusTap = { currentOnBusTap(it) },
        )
        overlayState.syncStops(
            map = map,
            stops = stops,
            selectedBsId = selectedBsId,
            colors = colors,
            sizePx = stopSizePx,
            selectedSizePx = selectedStopSizePx,
            strokePx = strokePx,
            onStopTap = { currentOnStopTap(it) },
        )
        overlayState.syncPolyline(
            map = map,
            polyline = polyline,
            colorArgb = colors.accent.toArgb(),
            outlineArgb = colors.bg.toArgb(),
            widthPx = pathWidthPx,
            outlinePx = pathOutlinePx,
        )
    }

    AndroidView(
        modifier = modifier,
        factory = { mapView },
    )
}

private fun vehicleMarkerColor(region: Region, express: Boolean, colors: DgColors): Color =
    regionColor(region = region, express = express, colors = colors)

private data class IconKey(val fillArgb: Int, val strokeArgb: Int, val sizePx: Int)

private class BusMarkerEntry(
    val marker: Marker,
    var lat: Double,
    var lng: Double,
    var iconKey: IconKey,
    var routeNo: String,
    var captionColorArgb: Int,
    var captionHaloArgb: Int,
    var visible: Boolean,
    var vehicle: MapBus,
)

private class StopMarkerEntry(
    val marker: Marker,
    var lat: Double,
    var lng: Double,
    var selected: Boolean,
    var iconKey: IconKey,
    var visible: Boolean,
)

private class MapOverlayState {
    private val iconCache = HashMap<IconKey, OverlayImage>()
    private val busMarkers = HashMap<String, BusMarkerEntry>()
    private val stopMarkers = HashMap<String, StopMarkerEntry>()
    private var pathOverlay: PathOverlay? = null
    private var lastPolyline: List<Pair<Double, Double>> = emptyList()
    private var lastPathColorArgb: Int = 0
    private var lastPathOutlineArgb: Int = 0

    private fun dotIcon(key: IconKey, strokePx: Float): OverlayImage =
        iconCache.getOrPut(key) {
            val bitmap = Bitmap.createBitmap(key.sizePx, key.sizePx, Bitmap.Config.ARGB_8888)
            val canvas = AndroidCanvas(bitmap)
            val cx = key.sizePx / 2f
            val cy = key.sizePx / 2f
            val radius = (key.sizePx / 2f) - (strokePx / 2f)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = key.fillArgb
            }
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokePx
                color = key.strokeArgb
            }
            canvas.drawCircle(cx, cy, radius, fillPaint)
            canvas.drawCircle(cx, cy, radius, strokePaint)
            OverlayImage.fromBitmap(bitmap)
        }

    fun syncBuses(
        map: NaverMap,
        buses: List<MapBus>,
        colors: DgColors,
        sizePx: Int,
        strokePx: Float,
        onBusTap: (MapBus) -> Unit,
    ) {
        val activeIds = HashSet<String>(buses.size)
        val strokeArgb = colors.bg.toArgb()
        val captionColorArgb = colors.fg.toArgb()
        val captionHaloArgb = colors.bg.toArgb()

        for (bus in buses) {
            activeIds.add(bus.id)
            val regionArgb = vehicleMarkerColor(bus.region, bus.express, colors).toArgb()
            // A stop-level position is an estimate: hollow dot with a region ring instead of a solid fix.
            val fillArgb = if (bus.stopLevel) (regionArgb and 0x00FFFFFF) or 0x40000000 else regionArgb
            val ringArgb = if (bus.stopLevel) regionArgb else strokeArgb
            val iconKey = IconKey(fillArgb, ringArgb, sizePx)
            val existing = busMarkers[bus.id]
            if (existing == null) {
                val marker = Marker().apply {
                    position = LatLng(bus.lat, bus.lng)
                    anchor = PointF(0.5f, 0.5f)
                    icon = dotIcon(iconKey, strokePx)
                    captionText = bus.routeNo
                    captionTextSize = 11f
                    captionColor = captionColorArgb
                    captionHaloColor = captionHaloArgb
                    captionMinZoom = 12.0
                    isHideCollidedCaptions = true
                    zIndex = 20
                }
                val entry = BusMarkerEntry(
                    marker = marker,
                    lat = bus.lat,
                    lng = bus.lng,
                    iconKey = iconKey,
                    routeNo = bus.routeNo,
                    captionColorArgb = captionColorArgb,
                    captionHaloArgb = captionHaloArgb,
                    visible = true,
                    vehicle = bus,
                )
                marker.setOnClickListener {
                    onBusTap(entry.vehicle)
                    true
                }
                marker.map = map
                busMarkers[bus.id] = entry
            } else {
                existing.vehicle = bus
                if (existing.lat != bus.lat || existing.lng != bus.lng) {
                    existing.marker.position = LatLng(bus.lat, bus.lng)
                    existing.lat = bus.lat
                    existing.lng = bus.lng
                }
                if (existing.iconKey != iconKey) {
                    existing.marker.icon = dotIcon(iconKey, strokePx)
                    existing.iconKey = iconKey
                }
                if (existing.routeNo != bus.routeNo) {
                    existing.marker.captionText = bus.routeNo
                    existing.routeNo = bus.routeNo
                }
                if (existing.captionColorArgb != captionColorArgb) {
                    existing.marker.captionColor = captionColorArgb
                    existing.captionColorArgb = captionColorArgb
                }
                if (existing.captionHaloArgb != captionHaloArgb) {
                    existing.marker.captionHaloColor = captionHaloArgb
                    existing.captionHaloArgb = captionHaloArgb
                }
                if (!existing.visible) {
                    existing.marker.isVisible = true
                    existing.visible = true
                }
            }
        }

        val iterator = busMarkers.entries.iterator()
        while (iterator.hasNext()) {
            val (id, entry) = iterator.next()
            if (id !in activeIds) {
                entry.marker.map = null
                iterator.remove()
            }
        }
    }

    fun syncStops(
        map: NaverMap,
        stops: List<MapStop>,
        selectedBsId: String?,
        colors: DgColors,
        sizePx: Int,
        selectedSizePx: Int,
        strokePx: Float,
        onStopTap: (String) -> Unit,
    ) {
        val activeIds = HashSet<String>(stops.size)
        val regularKey = IconKey(
            fillArgb = colors.bg.toArgb(),
            strokeArgb = colors.muted.toArgb(),
            sizePx = sizePx,
        )
        val selectedKey = IconKey(
            fillArgb = colors.accent.toArgb(),
            strokeArgb = colors.bg.toArgb(),
            sizePx = selectedSizePx,
        )

        for (stop in stops) {
            activeIds.add(stop.bsId)
            val isSelected = stop.bsId == selectedBsId
            val iconKey = if (isSelected) selectedKey else regularKey
            val existing = stopMarkers[stop.bsId]
            if (existing == null) {
                val bsId = stop.bsId
                val marker = Marker().apply {
                    position = LatLng(stop.lat, stop.lng)
                    anchor = PointF(0.5f, 0.5f)
                    icon = dotIcon(iconKey, strokePx)
                    zIndex = if (isSelected) 15 else 10
                    setOnClickListener {
                        onStopTap(bsId)
                        true
                    }
                    this.map = map
                }
                stopMarkers[stop.bsId] = StopMarkerEntry(
                    marker = marker,
                    lat = stop.lat,
                    lng = stop.lng,
                    selected = isSelected,
                    iconKey = iconKey,
                    visible = true,
                )
            } else {
                if (existing.lat != stop.lat || existing.lng != stop.lng) {
                    existing.marker.position = LatLng(stop.lat, stop.lng)
                    existing.lat = stop.lat
                    existing.lng = stop.lng
                }
                if (existing.iconKey != iconKey) {
                    existing.marker.icon = dotIcon(iconKey, strokePx)
                    existing.iconKey = iconKey
                }
                if (existing.selected != isSelected) {
                    existing.marker.zIndex = if (isSelected) 15 else 10
                    existing.selected = isSelected
                }
                if (!existing.visible) {
                    existing.marker.isVisible = true
                    existing.visible = true
                }
            }
        }

        val iterator = stopMarkers.entries.iterator()
        while (iterator.hasNext()) {
            val (id, entry) = iterator.next()
            if (id !in activeIds) {
                entry.marker.map = null
                iterator.remove()
            }
        }
    }

    fun syncPolyline(
        map: NaverMap,
        polyline: List<Pair<Double, Double>>,
        colorArgb: Int,
        outlineArgb: Int,
        widthPx: Int,
        outlinePx: Int,
    ) {
        if (polyline.size < 2) {
            pathOverlay?.map = null
            lastPolyline = emptyList()
            return
        }
        val overlay = pathOverlay ?: PathOverlay().also {
            it.width = widthPx
            it.outlineWidth = outlinePx
            it.zIndex = 5
            pathOverlay = it
        }
        if (polyline != lastPolyline) {
            overlay.coords = polyline.map { (lat, lng) -> LatLng(lat, lng) }
            lastPolyline = polyline
        }
        if (lastPathColorArgb != colorArgb) {
            overlay.color = colorArgb
            lastPathColorArgb = colorArgb
        }
        if (lastPathOutlineArgb != outlineArgb) {
            overlay.outlineColor = outlineArgb
            lastPathOutlineArgb = outlineArgb
        }
        if (overlay.map != map) {
            overlay.map = map
        }
    }

    fun clear() {
        for (entry in busMarkers.values) {
            entry.marker.map = null
        }
        busMarkers.clear()
        for (entry in stopMarkers.values) {
            entry.marker.map = null
        }
        stopMarkers.clear()
        pathOverlay?.map = null
        pathOverlay = null
        lastPolyline = emptyList()
        iconCache.clear()
    }
}

@Composable
private fun MapPlaceholder(
    modifier: Modifier,
    buses: List<MapBus>,
    stops: List<MapStop>,
    selectedBsId: String?,
    onStopTap: (String) -> Unit,
    onBusTap: (MapBus) -> Unit,
    minimal: Boolean = false,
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

        if (minimal) {
            val stop = stops.firstOrNull { it.bsId == selectedBsId } ?: stops.firstOrNull()
            if (stop != null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.bg.copy(alpha = 0.9f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(colors.accent),
                    )
                    Text(
                        text = stop.name,
                        color = colors.fg,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 96.dp,
                    bottom = 260.dp,
                ),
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
                                    .background(vehicleMarkerColor(bus.region, bus.express, colors)),
                            )
                            Spacer(Modifier.width(8.dp))
                            RouteSign(
                                routeNo = bus.routeNo,
                                region = bus.region,
                                express = bus.express,
                            )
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
                                .background(
                                    if (isSelected) colors.accentSoft else colors.bg.copy(alpha = 0.85f),
                                )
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
}

@Suppress("unused")
private fun formatDistance(meters: Int): String =
    if (meters < 1000) "${meters}m" else String.format(Locale.US, "%.1fkm", meters / 1000.0)
