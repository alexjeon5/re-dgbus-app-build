package net.hanggok.dgbus.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.launch
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.store.Favorite
import net.hanggok.dgbus.android.ui.FavoriteIds
import net.hanggok.dgbus.store.FavoriteKind
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.VehicleUi
import net.hanggok.dgbus.store.FavoritesStore
import net.hanggok.dgbus.store.HomeStore
import net.hanggok.dgbus.android.nav.MapFocus
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.EmptyHint
import net.hanggok.dgbus.android.ui.GlassPanel
import net.hanggok.dgbus.android.ui.IconButtonGlass
import net.hanggok.dgbus.android.ui.SectionHeader
import net.hanggok.dgbus.android.ui.LowFloorMark
import net.hanggok.dgbus.android.ui.RouteSign
import net.hanggok.dgbus.android.ui.StopRowItem

internal enum class SheetState { Collapsed, Peek, Expanded }

private const val SHEET_FLING_VELOCITY_DP = 400f

/**
 * Decides the settled [SheetState] on drag release.
 *
 * @param offsetFraction normalized expansion in 0f..1f (0 = Collapsed, 0.5 = Peek, 1 = Expanded).
 * @param velocityDpPerSec vertical pointer velocity in dp/s (negative = upward/expanding, positive = downward/collapsing).
 * @param current the [SheetState] before the drag started.
 */
internal fun settleSheet(
    offsetFraction: Float,
    velocityDpPerSec: Float,
    current: SheetState,
): SheetState {
    val clamped = offsetFraction.coerceIn(0f, 1f)
    if (velocityDpPerSec <= -SHEET_FLING_VELOCITY_DP) {
        return when (current) {
            SheetState.Collapsed -> if (clamped >= 0.5f) SheetState.Expanded else SheetState.Peek
            SheetState.Peek -> SheetState.Expanded
            SheetState.Expanded -> if (clamped < 0.25f) SheetState.Peek else SheetState.Expanded
        }
    }
    if (velocityDpPerSec >= SHEET_FLING_VELOCITY_DP) {
        return when (current) {
            SheetState.Expanded -> if (clamped <= 0.5f) SheetState.Collapsed else SheetState.Peek
            SheetState.Peek -> SheetState.Collapsed
            SheetState.Collapsed -> if (clamped > 0.75f) SheetState.Peek else SheetState.Collapsed
        }
    }
    return when {
        clamped < 0.25f -> SheetState.Collapsed
        clamped < 0.75f -> SheetState.Peek
        else -> SheetState.Expanded
    }
}

internal fun sheetHeightToFraction(
    heightPx: Float,
    collapsedPx: Float,
    peekPx: Float,
    expandedPx: Float,
): Float {
    if (expandedPx <= collapsedPx) return 0f
    val clamped = heightPx.coerceIn(collapsedPx, expandedPx)
    return if (clamped <= peekPx) {
        val lowerSpan = (peekPx - collapsedPx).coerceAtLeast(1f)
        0.5f * ((clamped - collapsedPx) / lowerSpan).coerceIn(0f, 1f)
    } else {
        val upperSpan = (expandedPx - peekPx).coerceAtLeast(1f)
        0.5f + 0.5f * ((clamped - peekPx) / upperSpan).coerceIn(0f, 1f)
    }
}

internal fun isLocationPermissionGranted(results: Map<String, Boolean>): Boolean =
    results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
        results[Manifest.permission.ACCESS_COARSE_LOCATION] == true

private val DefaultDaeguCenter = LatLngD(35.8714, 128.6014)
private const val DefaultScanRadiusM = 1500.0

/** Vehicles with a position become map markers; stop-level estimates are drawn hollow. */
internal fun toMapBuses(vehicles: List<VehicleUi>): List<MapBus> = vehicles.mapNotNull { v ->
    val lat = v.lat ?: return@mapNotNull null
    val lng = v.lng ?: return@mapNotNull null
    MapBus(
        id = v.id,
        routeId = v.routeId,
        routeNo = v.routeNo,
        region = v.region,
        express = v.express,
        lat = lat,
        lng = lng,
        plate = v.plate,
        stopLevel = v.basis == PositionBasis.StopLevel,
    )
}

/** In-radius buses first, then the ones outside; each group nearest first, unknown distance last. */
internal fun groupNearbyBuses(vehicles: List<VehicleUi>): List<VehicleUi> =
    vehicles.sortedWith(
        compareBy<VehicleUi> { it.inRadius == false }
            .thenBy { it.distM ?: Int.MAX_VALUE },
    )

internal fun busDistanceText(distM: Int?): String = when {
    distM == null -> ""
    distM < 1000 -> "${distM}m"
    else -> "%.1fkm".format(java.util.Locale.US, distM / 1000.0)
}

/** "상행 · 320m" style secondary line; empty parts are dropped. */
internal fun busRowText(v: VehicleUi): String =
    listOfNotNull(v.dirLabel?.takeIf { it.isNotBlank() }, busDistanceText(v.distM).takeIf { it.isNotEmpty() })
        .joinToString(" · ")

/** Text for the status chip, or null when the data is fine. */
internal fun homeStatusText(zoom: Boolean, mode: LiveMode, message: String): String? = when {
    zoom -> "주변 버스는 지도 확대 후 표시"
    mode == LiveMode.Error -> message.ifBlank { "버스 정보를 불러오지 못했어요" }
    mode == LiveMode.Starting -> message.takeIf { it.isNotBlank() }
    else -> null
}

@Composable
fun HomeScreen(
    store: HomeStore,
    favorites: FavoritesStore,
    onOpenRoute: (routeId: String, routeNo: String?) -> Unit,
    onOpenStop: (bsId: String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    mapFocus: MapFocus? = null,
    onClearMapFocus: () -> Unit = {},
) {
    val context = LocalContext.current
    val colors = Dg.colors
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val uiState by store.state.collectAsStateWithLifecycle()
    val favItems by favorites.items.collectAsStateWithLifecycle()

    var mapCenter by remember { mutableStateOf(mapFocus?.let { LatLngD(it.lat, it.lng) }) }
    var recenterRequest by remember { mutableIntStateOf(0) }
    var appliedFocusSeq by remember { mutableIntStateOf(mapFocus?.seq ?: 0) }
    var locating by remember { mutableStateOf(false) }
    var fixReceived by remember { mutableStateOf(false) }
    var defaultScanSent by remember { mutableStateOf(false) }

    fun scanDefaultCentre() {
        if (defaultScanSent || fixReceived) return
        defaultScanSent = true
        store.onMapMoved(DefaultDaeguCenter.lat, DefaultDaeguCenter.lng, DefaultScanRadiusM)
    }

    val locationPermissions = remember {
        arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    }

    fun fetchLocation(moveCamera: Boolean = true) {
        if (!hasLocationPermission(context)) {
            locating = false
            scanDefaultCentre()
            return
        }
        locating = true
        requestLastLocation(
            context = context,
            onResult = { lat, lng ->
                locating = false
                fixReceived = true
                store.onLocation(lat, lng)
                if (moveCamera) {
                    mapCenter = LatLngD(lat, lng)
                    recenterRequest += 1
                }
            },
            onUnavailable = {
                locating = false
                scanDefaultCentre()
                if (moveCamera && mapCenter != null) {
                    recenterRequest += 1
                }
            },
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        if (isLocationPermissionGranted(results)) {
            fetchLocation(moveCamera = true)
        } else {
            locating = false
            scanDefaultCentre()
        }
    }

    LaunchedEffect(Unit) {
        val initialFocus = mapFocus
        if (initialFocus != null) {
            defaultScanSent = true
            store.onMapMoved(initialFocus.lat, initialFocus.lng, DefaultScanRadiusM)
        } else if (hasLocationPermission(context)) {
            fetchLocation(moveCamera = true)
        } else {
            // No permission yet: the map's first idle is not forwarded, so scan the default centre.
            scanDefaultCentre()
        }
    }

    LaunchedEffect(mapFocus?.seq) {
        val focus = mapFocus ?: return@LaunchedEffect
        if (focus.seq != appliedFocusSeq) {
            appliedFocusSeq = focus.seq
            defaultScanSent = true
            mapCenter = LatLngD(focus.lat, focus.lng)
            recenterRequest += 1
            store.onMapMoved(focus.lat, focus.lng, DefaultScanRadiusM)
        }
    }

    val nearbyBuses = remember(uiState.vehicles) { groupNearbyBuses(uiState.vehicles) }
    val mapBuses = remember(uiState.vehicles) { toMapBuses(uiState.vehicles) }
    val statusText = homeStatusText(uiState.zoom, uiState.mode, uiState.message)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val totalHeight = maxHeight
        val collapsedHeight = (totalHeight * 0.22f).coerceIn(140.dp, 200.dp)
        val peekHeight = (totalHeight * 0.42f).coerceIn(240.dp, 380.dp)
        val expandedHeight = (totalHeight * 0.74f).coerceAtLeast(peekHeight + 80.dp)

        val collapsedPx = with(density) { collapsedHeight.toPx() }
        val peekPx = with(density) { peekHeight.toPx() }
        val expandedPx = with(density) { expandedHeight.toPx() }

        var sheetState by remember { mutableStateOf(SheetState.Peek) }
        val sheetHeightPx = remember { Animatable(peekPx) }
        var isDragging by remember { mutableStateOf(false) }
        var dragHeightPx by remember { mutableFloatStateOf(peekPx) }

        val currentCollapsedPx by rememberUpdatedState(collapsedPx)
        val currentPeekPx by rememberUpdatedState(peekPx)
        val currentExpandedPx by rememberUpdatedState(expandedPx)

        LaunchedEffect(collapsedPx, peekPx, expandedPx) {
            if (!isDragging) {
                val targetPx = when (sheetState) {
                    SheetState.Collapsed -> collapsedPx
                    SheetState.Peek -> peekPx
                    SheetState.Expanded -> expandedPx
                }
                sheetHeightPx.snapTo(targetPx)
            }
        }

        val currentSheetHeightDp = with(density) {
            (if (isDragging) dragHeightPx else sheetHeightPx.value)
                .coerceIn(collapsedPx, expandedPx)
                .toDp()
        }

        NaverMapView(
            modifier = Modifier.fillMaxSize(),
            center = mapCenter,
            buses = mapBuses,
            stops = emptyList(),
            polyline = emptyList(),
            selectedBsId = null,
            onCameraIdle = { lat, lng, radiusM ->
                onClearMapFocus()
                store.onMapMoved(lat, lng, radiusM)
            },
            onStopTap = {},
            onBusTap = { bus ->
                bus.routeId?.let { id -> onOpenRoute(id, bus.routeNo.takeIf { it.isNotBlank() }) }
            },
            recenterRequest = recenterRequest,
        )

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassPanel(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = DgTokens.Size.touch),
                    shape = RoundedCornerShape(DgTokens.Radius.pill),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = DgTokens.Size.touch)
                            .clickable(role = Role.Button, onClick = onOpenSearch)
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = DgIcons.Search,
                            contentDescription = "검색",
                            tint = colors.fg,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "노선 · 정류장",
                            color = colors.muted,
                            fontSize = DgTokens.Type.bodySize,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                IconButtonGlass(
                    icon = DgIcons.Locate,
                    onClick = {
                        onClearMapFocus()
                        if (hasLocationPermission(context)) {
                            fetchLocation(moveCamera = true)
                        } else {
                            permissionLauncher.launch(locationPermissions)
                        }
                    },
                    contentDescription = "내 위치",
                    active = locating,
                )

                IconButtonGlass(
                    icon = DgIcons.Gear,
                    onClick = onOpenSettings,
                    contentDescription = "설정",
                )
            }

            AnimatedVisibility(
                visible = statusText != null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                GlassPanel(
                    shape = RoundedCornerShape(DgTokens.Radius.pill),
                    strong = true,
                ) {
                    Text(
                        text = statusText.orEmpty(),
                        color = colors.fg,
                        fontSize = DgTokens.Type.chipSize,
                        fontWeight = DgTokens.Type.strongWeight,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
        }

        GlassPanel(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(currentSheetHeightDp),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            strong = true,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (isDragging) return@clickable
                            val nextState = when (sheetState) {
                                SheetState.Expanded -> SheetState.Peek
                                SheetState.Collapsed -> SheetState.Peek
                                SheetState.Peek -> SheetState.Expanded
                            }
                            sheetState = nextState
                            val targetPx = when (nextState) {
                                SheetState.Collapsed -> collapsedPx
                                SheetState.Peek -> peekPx
                                SheetState.Expanded -> expandedPx
                            }
                            coroutineScope.launch {
                                sheetHeightPx.animateTo(
                                    targetValue = targetPx,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                        }
                        .pointerInput(Unit) {
                            val velocityTracker = VelocityTracker()
                            var cumulativeDragY = 0f
                            detectVerticalDragGestures(
                                onDragStart = {
                                    isDragging = true
                                    dragHeightPx = sheetHeightPx.value
                                    cumulativeDragY = 0f
                                    velocityTracker.resetTracking()
                                    coroutineScope.launch { sheetHeightPx.stop() }
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    cumulativeDragY += dragAmount
                                    velocityTracker.addPosition(
                                        change.uptimeMillis,
                                        Offset(0f, cumulativeDragY),
                                    )
                                    dragHeightPx = (dragHeightPx - dragAmount)
                                        .coerceIn(currentCollapsedPx, currentExpandedPx)
                                },
                                onDragEnd = {
                                    val finalHeightPx = dragHeightPx
                                    val velocityDpPerSec =
                                        velocityTracker.calculateVelocity().y.toDp().value
                                    val fraction = sheetHeightToFraction(
                                        heightPx = finalHeightPx,
                                        collapsedPx = currentCollapsedPx,
                                        peekPx = currentPeekPx,
                                        expandedPx = currentExpandedPx,
                                    )
                                    val nextState = settleSheet(
                                        offsetFraction = fraction,
                                        velocityDpPerSec = velocityDpPerSec,
                                        current = sheetState,
                                    )
                                    sheetState = nextState
                                    val targetPx = when (nextState) {
                                        SheetState.Collapsed -> currentCollapsedPx
                                        SheetState.Peek -> currentPeekPx
                                        SheetState.Expanded -> currentExpandedPx
                                    }
                                    coroutineScope.launch {
                                        sheetHeightPx.snapTo(finalHeightPx)
                                        isDragging = false
                                        sheetHeightPx.animateTo(
                                            targetValue = targetPx,
                                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                        )
                                    }
                                },
                                onDragCancel = {
                                    val finalHeightPx = dragHeightPx
                                    val targetPx = when (sheetState) {
                                        SheetState.Collapsed -> currentCollapsedPx
                                        SheetState.Peek -> currentPeekPx
                                        SheetState.Expanded -> currentExpandedPx
                                    }
                                    coroutineScope.launch {
                                        sheetHeightPx.snapTo(finalHeightPx)
                                        isDragging = false
                                        sheetHeightPx.animateTo(
                                            targetValue = targetPx,
                                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                        )
                                    }
                                },
                            )
                        }
                        .padding(top = 10.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(DgTokens.Size.sheetHandleWidth)
                            .height(DgTokens.Size.sheetHandleHeight)
                            .clip(RoundedCornerShape(DgTokens.Radius.pill))
                            .background(colors.muted.copy(alpha = 0.4f)),
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    if (favItems.isNotEmpty()) {
                        item(key = "sec-fav") {
                            SectionHeader("즐겨찾기")
                        }
                        items(favItems, key = { "fav-${it.id}" }) { fav ->
                            FavoriteRow(
                                favorite = fav,
                                onClick = {
                                    when (fav.kind) {
                                        FavoriteKind.Stop -> FavoriteIds.bsIdOf(fav)?.let(onOpenStop)
                                        FavoriteKind.Route -> FavoriteIds.routeIdOf(fav)?.let { id ->
                                            onOpenRoute(id, fav.title.takeIf { it.isNotBlank() })
                                        }
                                    }
                                },
                            )
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = colors.line,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                    }

                    if (uiState.nearbyStops.isNotEmpty()) {
                        item(key = "sec-nearby-stops") {
                            SectionHeader("주변 정류장")
                        }
                        items(uiState.nearbyStops, key = { "near-stop-${it.bsId}" }) { stop ->
                            StopRowItem(
                                name = stop.name,
                                distanceText = stop.distText,
                                onClick = { onOpenStop(stop.bsId) },
                            )
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = colors.line,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                    }

                    item(key = "sec-nearby") {
                        SectionHeader("주변 버스")
                    }

                    if (nearbyBuses.isEmpty()) {
                        item(key = "nearby-empty") {
                            if (uiState.refreshing || uiState.mode == LiveMode.Starting) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 24.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.accent,
                                    )
                                }
                            } else {
                                EmptyHint(statusText ?: "주변 버스 없음")
                            }
                        }
                    } else {
                        items(nearbyBuses, key = { "bus-${it.id}" }) { bus ->
                            NearbyBusRow(
                                bus = bus,
                                onClick = {
                                    bus.routeId?.let { id ->
                                        onOpenRoute(id, bus.routeNo.takeIf { it.isNotBlank() })
                                    }
                                },
                            )
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = colors.line,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NearbyBusRow(
    bus: VehicleUi,
    onClick: () -> Unit,
) {
    val colors = Dg.colors
    val estimate = bus.basis == PositionBasis.StopLevel
    val outside = bus.inRadius == false
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .alpha(if (outside || estimate) 0.6f else 1f)
            .clickable(enabled = bus.routeId != null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RouteSign(
            routeNo = bus.routeNo,
            region = bus.region.takeUnless { it == Region.Unknown },
            express = bus.express,
        )
        Text(
            text = bus.dirLabel.orEmpty(),
            color = colors.fg,
            fontSize = DgTokens.Type.bodySize,
            lineHeight = 20.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        LowFloorMark(bus.lowFloor)
        if (bus.approaching == true) {
            Icon(
                imageVector = DgIcons.Chevron,
                contentDescription = "접근 중",
                tint = colors.accent,
                modifier = Modifier.size(14.dp).rotate(-90f),
            )
        }
        Text(
            text = busDistanceText(bus.distM),
            color = if (bus.approaching == true) colors.accent else colors.muted,
            fontSize = DgTokens.Type.chipSize,
            fontWeight = DgTokens.Type.strongWeight,
            maxLines = 1,
        )
    }
}

@Composable
private fun FavoriteRow(
    favorite: Favorite,
    onClick: () -> Unit,
) {
    val colors = Dg.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = if (favorite.kind == FavoriteKind.Route) DgIcons.Bus else DgIcons.StarFilled,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(18.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = favorite.title,
                color = colors.fg,
                fontSize = DgTokens.Type.bodySize,
                fontWeight = FontWeight.Medium,
                lineHeight = 20.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            favorite.subtitle?.takeIf { it.isNotBlank() }?.let { subtitle ->
                Text(
                    text = subtitle,
                    color = colors.muted,
                    fontSize = DgTokens.Type.chipSize,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = DgIcons.Chevron,
            contentDescription = null,
            tint = colors.muted,
            modifier = Modifier.size(16.dp),
        )
    }
}

private fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
    return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
}

@SuppressLint("MissingPermission")
private fun requestLastLocation(
    context: Context,
    onResult: (lat: Double, lng: Double) -> Unit,
    onUnavailable: () -> Unit,
) {
    runCatching {
        val client = LocationServices.getFusedLocationProviderClient(context)
        client.lastLocation
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    onResult(loc.latitude, loc.longitude)
                } else {
                    client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
                        .addOnSuccessListener { cur ->
                            if (cur != null) {
                                onResult(cur.latitude, cur.longitude)
                            } else {
                                onUnavailable()
                            }
                        }
                        .addOnFailureListener { onUnavailable() }
                }
            }
            .addOnFailureListener { onUnavailable() }
    }.onFailure {
        onUnavailable()
    }
}
