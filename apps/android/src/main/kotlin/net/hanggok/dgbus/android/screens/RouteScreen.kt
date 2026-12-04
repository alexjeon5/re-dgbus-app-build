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
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.RouteStore
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.VehicleUi
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt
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
private data class StopVehicles(val items: List<VehicleUi>)

private val EmptyStopVehicles = StopVehicles(emptyList())

/** A branch chip: [routeTCd] null = all branches. */
internal data class BranchChipUi(val routeTCd: String?, val label: String, val selected: Boolean)

/** Vehicles farther than this from every stop of the direction are not listed inline. */
internal const val INLINE_MAX_DIST_M = 400.0

private fun distM(aLat: Double, aLng: Double, bLat: Double, bLng: Double): Double {
    val dy = (aLat - bLat) * 111_320.0
    val dx = (aLng - bLng) * 111_320.0 * cos((aLat + bLat) / 2 * PI / 180)
    return sqrt(dx * dx + dy * dy)
}

/** Direction keys that have stops, in key order. */
internal fun routeDirections(stops: Map<String, List<RouteStopUi>>): List<String> =
    stops.filterValues { it.isNotEmpty() }.keys.sorted()

/** Stops of one direction in route order. */
internal fun directionStops(stops: Map<String, List<RouteStopUi>>, dir: String?): List<RouteStopUi> =
    stops[dir].orEmpty().sortedBy { it.seq }

/** Short text of a direction: where it ends. */
internal fun directionLabel(stops: List<RouteStopUi>): String =
    stops.lastOrNull()?.name?.takeIf { it.isNotBlank() }?.let { "$it 방면" } ?: ""

/**
 * Assigns every positioned vehicle to the nearest stop (index in [stops]) when one lies within
 * [maxDistM]. The server gives no stop index, so this is a distance guess.
 */
internal fun assignVehiclesToStops(
    stops: List<RouteStopUi>,
    vehicles: List<VehicleUi>,
    maxDistM: Double = INLINE_MAX_DIST_M,
): Map<Int, List<VehicleUi>> {
    if (stops.isEmpty() || vehicles.isEmpty()) return emptyMap()
    val out = LinkedHashMap<Int, MutableList<VehicleUi>>()
    for (v in vehicles) {
        val lat = v.lat ?: continue
        val lng = v.lng ?: continue
        var best = -1
        var bestD = Double.MAX_VALUE
        for ((i, s) in stops.withIndex()) {
            val d = distM(lat, lng, s.lat, s.lng)
            if (d < bestD) { bestD = d; best = i }
        }
        if (best >= 0 && bestD <= maxDistM) out.getOrPut(best) { ArrayList() }.add(v)
    }
    return out
}

/** List position to scroll to: the first stop with a vehicle, else the top. */
internal fun autoScrollTarget(stops: List<RouteStopUi>, vehicles: List<VehicleUi>): Int =
    assignVehiclesToStops(stops, vehicles).keys.minOrNull() ?: 0

internal fun routeMapCenter(stops: List<RouteStopUi>, vehicles: List<VehicleUi>): LatLngD? {
    val v = vehicles.firstOrNull { it.lat != null && it.lng != null }
    if (v != null) return LatLngD(v.lat!!, v.lng!!)
    val mid = stops.getOrNull(stops.size / 2) ?: return null
    return LatLngD(mid.lat, mid.lng)
}

/** The server sends no line: connect the direction's stops in order. */
internal fun routePolyline(stops: List<RouteStopUi>): List<Pair<Double, Double>> =
    stops.map { it.lat to it.lng }

internal fun routeMapStops(stops: List<RouteStopUi>): List<MapStop> =
    stops.filter { it.bsId != null }.distinctBy { it.bsId }
        .map { MapStop(it.bsId!!, it.name, it.lat, it.lng) }

internal fun routeMapBuses(vehicles: List<VehicleUi>): List<MapBus> = vehicles.mapNotNull { v ->
    MapBus(
        id = v.id, routeId = v.routeId, routeNo = v.routeNo, region = v.region,
        express = v.express, lat = v.lat ?: return@mapNotNull null,
        lng = v.lng ?: return@mapNotNull null, plate = v.plate.takeIf { it.isNotBlank() },
        stopLevel = v.basis == PositionBasis.StopLevel,
    )
}

/** Branch codes seen so far: they must stay selectable after a branch filter hides the others. */
internal fun mergeBranchCodes(known: List<String>, vehicles: List<VehicleUi>): List<String> {
    val extra = vehicles.mapNotNull { it.routeTCd }.filter { it !in known }.distinct()
    return if (extra.isEmpty()) known else (known + extra).sorted()
}

internal fun branchChips(codes: List<String>, selected: String?, vehicles: List<VehicleUi>): List<BranchChipUi> {
    if (codes.size < 2) return emptyList()
    val labels = codes.associateWith { c -> vehicles.firstOrNull { it.routeTCd == c }?.routeNo }
    return listOf(BranchChipUi(null, "전체", selected == null)) +
        codes.map { BranchChipUi(it, labels[it] ?: it, selected == it) }
}

/** Banner text for a degraded live state; null when the list is fine. */
internal fun routeBanner(mode: LiveMode, message: String): String? =
    if ((mode == LiveMode.Error || mode == LiveMode.Partial || mode == LiveMode.Starting) && message.isNotBlank()) message else null

@Composable
fun RouteScreen(
    store: RouteStore,
    onOpenStop: (String) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val state by store.state.collectAsStateWithLifecycle()
    val colors = Dg.colors
    val listState = rememberLazyListState()
    val latestState by rememberUpdatedState(state)

    val directions = remember(state.stops) { routeDirections(state.stops) }
    var pickedDir by remember(state.routeId) { mutableStateOf<String?>(null) }
    val dir = pickedDir?.takeIf { it in directions } ?: directions.firstOrNull()
    val stops = remember(state.stops, dir) { directionStops(state.stops, dir) }

    val knownCodes = remember(state.routeId) { mutableStateListOf<String>() }
    val merged = mergeBranchCodes(knownCodes.toList(), state.vehicles)
    if (merged.size != knownCodes.size) { knownCodes.clear(); knownCodes.addAll(merged) }
    val chips = remember(merged, state.routeTCd, state.vehicles) {
        branchChips(merged, state.routeTCd, state.vehicles)
    }

    val autoScrollFlag = remember(state.routeId, dir, state.routeTCd) { AutoScrollFlag() }
    val initialMapCenter = remember(state.routeId, dir) {
        mutableStateOf(routeMapCenter(stops, state.vehicles))
    }

    val byStop = remember(stops, state.vehicles) { assignVehiclesToStops(stops, state.vehicles) }
    val mapStops = remember(stops) { routeMapStops(stops) }
    val mapBuses = remember(state.vehicles) { routeMapBuses(state.vehicles) }
    val polyline = remember(stops) { routePolyline(stops) }
    val banner = routeBanner(state.mode, state.message)
    val headVehicle = state.vehicles.firstOrNull()

    LaunchedEffect(state.routeId, dir, state.routeTCd) {
        if (autoScrollFlag.done) return@LaunchedEffect
        snapshotFlow { latestState.stops }.first { it.isNotEmpty() }
        val current = latestState
        val cur = directionStops(current.stops, dir ?: routeDirections(current.stops).firstOrNull())
        if (initialMapCenter.value == null) {
            initialMapCenter.value = routeMapCenter(cur, current.vehicles)
        }
        listState.animateScrollToItem(autoScrollTarget(cur, current.vehicles))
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
                if (headVehicle != null && headVehicle.routeNo.isNotBlank()) {
                    RouteSign(
                        routeNo = headVehicle.routeNo,
                        region = headVehicle.region.takeIf { it != Region.Unknown },
                        express = headVehicle.express,
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
            }
        }

        if (chips.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items = chips, key = { it.routeTCd ?: "all" }) { chip ->
                    ChipItem(
                        label = chip.label,
                        selected = chip.selected,
                        onClick = { store.selectBranch(chip.routeTCd) },
                    )
                }
            }
        }

        if (directions.size > 1) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items = directions, key = { it }) { d ->
                    ChipItem(
                        label = directionLabel(directionStops(state.stops, d)).ifBlank { d },
                        selected = d == dir,
                        onClick = { pickedDir = d },
                    )
                }
            }
        }

        if (banner != null) {
            Text(
                text = banner,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                color = if (state.mode == LiveMode.Error) colors.accent else colors.muted,
                fontSize = DgTokens.Type.smallSize,
            )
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
                buses = mapBuses,
                stops = mapStops,
                polyline = polyline,
                onStopTap = onOpenStop,
            )
        }

        when {
            stops.isEmpty() && state.infoError != null -> {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyHint(state.infoError ?: "")
                }
            }
            stops.isEmpty() -> {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = colors.accent,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 4.dp,
                        bottom = navBottom + 16.dp,
                    ),
                ) {
                    itemsIndexed(
                        items = stops,
                        key = { idx, stop -> "${stop.bsId}_$idx" },
                    ) { idx, stop ->
                        RouteStopListRow(
                            bsId = stop.bsId,
                            stopName = stop.name,
                            isFirst = idx == 0,
                            isLast = idx == stops.lastIndex,
                            vehiclesAtStop = byStop[idx]?.let { StopVehicles(it) } ?: EmptyStopVehicles,
                            onOpenStop = onOpenStop,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChipItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.pill)
    val chipModifier = if (selected) {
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
            text = label,
            color = if (selected) colors.accent else colors.fg,
            fontSize = DgTokens.Type.chipSize,
            fontWeight = if (selected) DgTokens.Type.strongWeight else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteStopListRow(
    bsId: String?,
    stopName: String,
    isFirst: Boolean,
    isLast: Boolean,
    vehiclesAtStop: StopVehicles,
    onOpenStop: (String) -> Unit,
) {
    val colors = Dg.colors
    val trackColor = colors.fg.copy(alpha = 0.8f)
    val dotStrokeColor = colors.fg
    val isEndpoint = isFirst || isLast
    val dotFillColor = if (isEndpoint) colors.fg else colors.bg
    val vehicles = vehiclesAtStop.items
    val hasVehicle = vehicles.isNotEmpty()
    val nameColor = colors.fg

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .heightIn(min = DgTokens.Size.touch)
            .clip(RoundedCornerShape(DgTokens.Radius.control))
            .clickable(enabled = bsId != null) { bsId?.let(onOpenStop) }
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
private fun InlineVehicleBadge(vehicle: VehicleUi) {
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
        // Stop-level position is an estimate: hollow dot and muted text.
        val estimate = vehicle.basis == PositionBasis.StopLevel
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .then(
                    if (estimate) Modifier.border(1.5.dp, dotColor, CircleShape)
                    else Modifier.background(dotColor),
                ),
        )
        val plateText = vehicle.plate.takeIf { it.isNotBlank() } ?: vehicle.routeNo
        Text(
            text = plateText,
            color = if (estimate) colors.muted else colors.fg,
            fontSize = DgTokens.Type.chipSize,
            fontWeight = DgTokens.Type.strongWeight,
            maxLines = 1,
        )
        LowFloorMark(lowFloor = vehicle.lowFloor)
    }
}
