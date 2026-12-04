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
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.draw.clip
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
import net.hanggok.dgbus.FavKind
import net.hanggok.dgbus.Favorite
import net.hanggok.dgbus.FavoritesStore
import net.hanggok.dgbus.HomeStore
import net.hanggok.dgbus.android.ui.ArrivalLine
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.EmptyHint
import net.hanggok.dgbus.android.ui.GlassPanel
import net.hanggok.dgbus.android.ui.IconButtonGlass
import net.hanggok.dgbus.android.ui.SectionHeader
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

@Composable
fun HomeScreen(
    store: HomeStore,
    favorites: FavoritesStore,
    onOpenRoute: (routeId: String) -> Unit,
    onOpenStop: (bsId: String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val colors = Dg.colors
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val uiState by store.state.collectAsStateWithLifecycle()
    val favItems by favorites.items.collectAsStateWithLifecycle()

    var mapCenter by remember { mutableStateOf<LatLngD?>(null) }
    var recenterRequest by remember { mutableIntStateOf(0) }
    var selectedStopId by remember { mutableStateOf<String?>(null) }
    var locating by remember { mutableStateOf(false) }

    val locationPermissions = remember {
        arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    }

    fun fetchLocation(moveCamera: Boolean = true) {
        if (!hasLocationPermission(context)) {
            locating = false
            return
        }
        locating = true
        requestLastLocation(
            context = context,
            onResult = { lat, lng ->
                locating = false
                store.onLocation(lat, lng)
                if (moveCamera) {
                    mapCenter = LatLngD(lat, lng)
                    recenterRequest += 1
                }
            },
            onUnavailable = {
                locating = false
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
        }
    }

    LaunchedEffect(Unit) {
        if (hasLocationPermission(context)) {
            fetchLocation(moveCamera = true)
        }
    }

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
            buses = uiState.buses,
            stops = uiState.nearbyStops,
            selectedBsId = selectedStopId,
            onCameraIdle = { lat, lng, radiusM ->
                store.onMapMoved(lat, lng, radiusM)
            },
            onStopTap = { bsId ->
                selectedStopId = bsId
                onOpenStop(bsId)
            },
            onBusTap = { vehicle ->
                onOpenRoute(vehicle.routeId)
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
                visible = uiState.zoomHint,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                GlassPanel(
                    shape = RoundedCornerShape(DgTokens.Radius.pill),
                    strong = true,
                ) {
                    Text(
                        text = "지도를 확대하세요",
                        color = colors.fg,
                        fontSize = DgTokens.Type.chipSize,
                        fontWeight = DgTokens.Type.strongWeight,
                        maxLines = 1,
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
                                        FavKind.Stop -> fav.bsId?.let(onOpenStop)
                                        FavKind.Route -> fav.routeId?.let(onOpenRoute)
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

                    item(key = "sec-nearby") {
                        SectionHeader("주변 버스")
                    }

                    if (uiState.loading && uiState.nearbyStops.isEmpty()) {
                        item(key = "nearby-loading") {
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
                        }
                    } else if (uiState.nearbyStops.isEmpty()) {
                        item(key = "nearby-empty") {
                            EmptyHint("주변 정류장 없음")
                        }
                    } else {
                        for (stop in uiState.nearbyStops) {
                            item(key = "stop-head-${stop.bsId}") {
                                StopRowItem(
                                    stop = stop,
                                    onClick = {
                                        selectedStopId = stop.bsId
                                        onOpenStop(stop.bsId)
                                    },
                                    modifier = Modifier.background(colors.bg2.copy(alpha = 0.65f)),
                                )
                            }

                            val arrivals = uiState.arrivalsByStop[stop.bsId].orEmpty()
                            if (arrivals.isNotEmpty()) {
                                itemsIndexed(
                                    items = arrivals,
                                    key = { idx, row -> "arr-${stop.bsId}-$idx-${row.routeId}" },
                                ) { _, row ->
                                    ArrivalLine(
                                        row = row,
                                        onClick = { onOpenRoute(row.routeId) },
                                    )
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = colors.line,
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                    )
                                }
                            }
                            item(key = "stop-gap-${stop.bsId}") {
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                    }
                }
            }
        }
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
            imageVector = if (favorite.kind == FavKind.Route) DgIcons.Bus else DgIcons.StarFilled,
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
            if (favorite.subtitle.isNotBlank()) {
                Text(
                    text = favorite.subtitle,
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
