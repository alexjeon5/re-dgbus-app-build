package net.hanggok.dgbus.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import net.hanggok.dgbus.BranchChip
import net.hanggok.dgbus.RouteStopRow
import net.hanggok.dgbus.RouteStore
import net.hanggok.dgbus.StopSummary
import net.hanggok.dgbus.VehicleView
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.EmptyHint
import net.hanggok.dgbus.android.ui.GlassPanel
import net.hanggok.dgbus.android.ui.IconButtonGlass
import net.hanggok.dgbus.android.ui.LowFloorMark
import net.hanggok.dgbus.android.ui.RouteSign
import net.hanggok.dgbus.android.ui.glass
import net.hanggok.dgbus.android.ui.regionColor

private class AutoScrollFlag(var done: Boolean = false)

@Immutable
private data class StopVehicles(val items: List<VehicleView>)

private val EmptyStopVehicles = StopVehicles(emptyList())

internal fun selectedBranchKey(branches: List<BranchChip>): String? =
    branches.firstOrNull { it.selected }?.let { it.routeTCd ?: "all:${it.label}" }

internal fun autoScrollTarget(
    stops: List<RouteStopRow>,
    vehicles: List<VehicleView>,
): Int {
    if (stops.isEmpty()) return 0
    val vehicleStopIndices = vehicles.mapNotNullTo(HashSet()) { it.stopIndex }
    val hasVehicle: (RouteStopRow) -> Boolean = { stop ->
        stop.index in vehicleStopIndices || stop.vehicleIds.isNotEmpty()
    }
    val firstActiveVehicleStop = stops.indexOfFirst { !it.passed && hasVehicle(it) }
    if (firstActiveVehicleStop >= 0) return firstActiveVehicleStop
    val firstAnyVehicleStop = stops.indexOfFirst(hasVehicle)
    if (firstAnyVehicleStop >= 0) return firstAnyVehicleStop
    val firstNotPassed = stops.indexOfFirst { !it.passed }
    return if (firstNotPassed >= 0) firstNotPassed else 0
}

internal fun groupVehiclesByStopIndex(
    vehicles: List<VehicleView>,
): Map<Int, List<VehicleView>> {
    if (vehicles.isEmpty()) return emptyMap()
    val grouped = LinkedHashMap<Int, MutableList<VehicleView>>()
    for (vehicle in vehicles) {
        val stopIndex = vehicle.stopIndex ?: continue
        grouped.getOrPut(stopIndex) { ArrayList() }.add(vehicle)
    }
    return grouped
}

internal fun routeMapCenter(
    stops: List<RouteStopRow>,
    vehicles: List<VehicleView>,
): LatLngD? {
    val firstVehicle = vehicles.firstOrNull { it.lat.isFinite() && it.lng.isFinite() }
    if (firstVehicle != null) {
        return LatLngD(firstVehicle.lat, firstVehicle.lng)
    }
    if (stops.isNotEmpty()) {
        val mid = stops[stops.size / 2]
        if (mid.lat.isFinite() && mid.lng.isFinite()) {
            return LatLngD(mid.lat, mid.lng)
        }
    }
    return null
}

internal fun routeStopsToSummaries(stops: List<RouteStopRow>): List<StopSummary> =
    stops.distinctBy { it.bsId }.map { stop ->
        StopSummary(
            bsId = stop.bsId,
            name = stop.name,
            lat = stop.lat,
            lng = stop.lng,
            distanceM = null,
            sub = null,
        )
    }

@Composable
fun RouteScreen(
    store: RouteStore,
    onOpenStop: (String) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val state by store.state.collectAsStateWithLifecycle()
    val colors = Dg.colors
    val listState = rememberLazyListState()
    val selectedBranch = remember(state.branches) { selectedBranchKey(state.branches) }
    val latestState by rememberUpdatedState(state)
    val autoScrollFlag = remember(state.routeId, selectedBranch) { AutoScrollFlag() }
    val initialMapCenter = remember(state.routeId, selectedBranch) {
        mutableStateOf(routeMapCenter(state.stops, state.vehicles))
    }

    val vehiclesByStopIndex = remember(state.vehicles) {
        groupVehiclesByStopIndex(state.vehicles)
    }
    val mapStops = remember(state.stops) {
        routeStopsToSummaries(state.stops)
    }

    LaunchedEffect(state.routeId, selectedBranch) {
        if (autoScrollFlag.done) return@LaunchedEffect
        snapshotFlow { latestState.stops }.first { it.isNotEmpty() }
        val current = latestState
        if (initialMapCenter.value == null) {
            initialMapCenter.value = routeMapCenter(current.stops, current.vehicles)
        }
        val target = autoScrollTarget(current.stops, current.vehicles)
        listState.animateScrollToItem(target)
        autoScrollFlag.done = true
    }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val mapShape = RoundedCornerShape(DgTokens.Radius.block)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding(),
    ) {
        GlassPanel(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            shape = RoundedCornerShape(DgTokens.Radius.panel),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (onBack != null) {
                    IconButtonGlass(
                        icon = DgIcons.Back,
                        onClick = onBack,
                        contentDescription = "뒤로",
                    )
                }
                if (state.routeNo.isNotBlank()) {
                    RouteSign(
                        routeNo = state.routeNo,
                        region = state.region,
                        express = state.express,
                    )
                }
                if (state.headsign.isNotBlank()) {
                    Text(
                        text = state.headsign,
                        modifier = Modifier.weight(1f),
                        color = colors.fg,
                        fontSize = DgTokens.Type.bodySize,
                        fontWeight = DgTokens.Type.strongWeight,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        if (state.branches.size > 1) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    items = state.branches,
                    key = { it.routeTCd ?: "all:${it.label}" },
                ) { chip ->
                    BranchChipItem(
                        chip = chip,
                        onClick = { store.selectBranch(chip.routeTCd) },
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .height(220.dp)
                .clip(mapShape)
                .border(0.5.dp, colors.line, mapShape),
        ) {
            NaverMapView(
                modifier = Modifier.fillMaxSize(),
                center = initialMapCenter.value,
                buses = state.vehicles,
                stops = mapStops,
                polyline = state.polyline,
                onStopTap = onOpenStop,
            )
        }

        when {
            state.loading && state.stops.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = colors.accent,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            state.stops.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyHint("정류장 정보 없음")
                }
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 4.dp,
                        bottom = navBottom + 16.dp,
                    ),
                ) {
                    itemsIndexed(
                        items = state.stops,
                        key = { idx, stop -> "${stop.bsId}_$idx" },
                    ) { idx, stop ->
                        val vehiclesAtStop = vehiclesByStopIndex[stop.index]
                        RouteStopListRow(
                            bsId = stop.bsId,
                            stopName = stop.name,
                            passed = stop.passed,
                            isFirst = idx == 0,
                            isLast = idx == state.stops.lastIndex,
                            vehiclesAtStop = if (vehiclesAtStop.isNullOrEmpty()) {
                                EmptyStopVehicles
                            } else {
                                StopVehicles(vehiclesAtStop)
                            },
                            onOpenStop = onOpenStop,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BranchChipItem(
    chip: BranchChip,
    onClick: () -> Unit,
) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.pill)
    val chipModifier = if (chip.selected) {
        Modifier
            .clip(shape)
            .background(colors.accentSoft)
            .border(1.dp, colors.accent, shape)
    } else {
        Modifier
            .glass(shape = shape, strong = false)
    }

    Box(
        modifier = chipModifier
            .heightIn(min = DgTokens.Size.chip)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = chip.label,
            color = if (chip.selected) colors.accent else colors.fg,
            fontSize = DgTokens.Type.chipSize,
            fontWeight = if (chip.selected) DgTokens.Type.strongWeight else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteStopListRow(
    bsId: String,
    stopName: String,
    passed: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    vehiclesAtStop: StopVehicles,
    onOpenStop: (String) -> Unit,
) {
    val colors = Dg.colors
    val trackColor = if (passed) colors.passed else colors.fg.copy(alpha = 0.8f)
    val dotStrokeColor = if (passed) colors.passed else colors.fg
    val isEndpoint = isFirst || isLast
    val dotFillColor = if (isEndpoint && !passed) colors.fg else colors.bg
    val vehicles = vehiclesAtStop.items
    val hasVehicle = vehicles.isNotEmpty()
    val nameColor = if (passed) colors.passed else colors.fg

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .heightIn(min = DgTokens.Size.touch)
            .clip(RoundedCornerShape(DgTokens.Radius.control))
            .clickable { onOpenStop(bsId) }
            .padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(
            modifier = Modifier
                .width(32.dp)
                .fillMaxHeight(),
        ) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val lineWidth = 3.dp.toPx()

            if (!isFirst) {
                drawLine(
                    color = trackColor,
                    start = Offset(cx, 0f),
                    end = Offset(cx, cy),
                    strokeWidth = lineWidth,
                )
            }
            if (!isLast) {
                drawLine(
                    color = trackColor,
                    start = Offset(cx, cy),
                    end = Offset(cx, size.height),
                    strokeWidth = lineWidth,
                )
            }

            val radius = if (hasVehicle) 6.5.dp.toPx() else 5.5.dp.toPx()
            drawCircle(
                color = if (hasVehicle) colors.accent else dotFillColor,
                radius = radius,
                center = Offset(cx, cy),
            )
            drawCircle(
                color = if (hasVehicle) colors.bg else dotStrokeColor,
                radius = radius,
                center = Offset(cx, cy),
                style = Stroke(width = 2.dp.toPx()),
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stopName,
                color = nameColor,
                fontSize = DgTokens.Type.bodySize,
                fontWeight = if (hasVehicle) DgTokens.Type.strongWeight else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (hasVehicle) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    vehicles.forEach { vehicle ->
                        InlineVehicleBadge(vehicle = vehicle)
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineVehicleBadge(vehicle: VehicleView) {
    val colors = Dg.colors
    val dotColor = regionColor(
        region = vehicle.region,
        express = vehicle.express,
        colors = colors,
    )
    val badgeShape = RoundedCornerShape(DgTokens.Radius.sign)

    Row(
        modifier = Modifier
            .clip(badgeShape)
            .background(colors.bg2)
            .border(0.5.dp, colors.line, badgeShape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        val plateText = vehicle.plate?.takeIf { it.isNotBlank() } ?: vehicle.routeNo
        Text(
            text = plateText,
            color = colors.fg,
            fontSize = DgTokens.Type.chipSize,
            fontWeight = DgTokens.Type.strongWeight,
            maxLines = 1,
        )
        LowFloorMark(lowFloor = vehicle.lowFloor)
    }
}
