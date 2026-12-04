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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import net.hanggok.dgbus.store.BranchUi
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.RouteStore
import net.hanggok.dgbus.store.VehicleUi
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

/** A branch chip: [routeTCd] null = all branches. */
internal data class BranchChipUi(
    val key: String,
    val routeTCd: String?,
    val label: String,
    val selected: Boolean,
)

/** One row in the route's vertical stop-and-vehicle list. */
internal sealed interface RouteListRow {
    val key: String
    val passed: Boolean

    /** A vehicle running toward [targetStopIdx] (seqKind Next), placed before that stop. */
    data class BetweenStops(
        override val key: String,
        val targetStopIdx: Int,
        val vehicle: VehicleUi,
        override val passed: Boolean,
        val isFollowed: Boolean,
    ) : RouteListRow

    /** A stop row, optionally carrying vehicles standing at it (seqKind At). */
    data class Stop(
        override val key: String,
        val stopIndex: Int,
        val stop: RouteStopUi,
        val hereVehicles: List<VehicleUi>,
        override val passed: Boolean,
    ) : RouteListRow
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

/** Vehicles shown on the map for [dir]: those matching [dir] or with unknown moveDir. */
internal fun vehiclesForMapDirection(vehicles: List<VehicleUi>, dir: String?): List<VehicleUi> =
    if (dir == null) vehicles else vehicles.filter { it.moveDir == null || it.moveDir == dir }

/** Toggles vehicle follow: tapping the followed vehicle clears follow. */
internal fun toggleFollowId(currentFollowedId: String?, tappedId: String): String? =
    if (currentFollowedId == tappedId) null else tappedId

/** Whether a between-stop vehicle row sits behind the followed vehicle and should be dimmed. */
internal fun isBetweenVehiclePassed(
    stopPassed: Boolean,
    prevStopPassed: Boolean,
    isFollowed: Boolean,
    followedInSameGap: Boolean,
    seenFollowedInSameGap: Boolean,
): Boolean = when {
    isFollowed -> false
    stopPassed -> true
    !prevStopPassed -> false
    followedInSameGap -> !seenFollowedInSameGap
    else -> true
}

private fun resolveDirectionVehicles(
    ids: List<String>,
    vehiclesById: Map<String, VehicleUi>,
    dir: String?,
): List<VehicleUi> {
    if (dir == null || ids.isEmpty()) return emptyList()
    return ids.distinct().mapNotNull { id ->
        vehiclesById[id]?.takeIf { it.moveDir == dir }
    }
}

/**
 * Builds the flat stop-and-vehicle list for [dir] from the store's `nextIds` / `hereIds`.
 * Vehicles with a different `moveDir` (or null `moveDir`) are excluded from this list.
 */
internal fun buildRouteListRows(
    stops: List<RouteStopUi>,
    vehicles: List<VehicleUi>,
    dir: String?,
    followedId: String?,
): List<RouteListRow> {
    if (stops.isEmpty()) return emptyList()
    val vehiclesById = vehicles.associateBy { it.id }
    val rows = ArrayList<RouteListRow>(stops.size + vehicles.size)
    for ((idx, stop) in stops.withIndex()) {
        val nextVehicles = resolveDirectionVehicles(stop.nextIds, vehiclesById, dir)
        val prevPassed = idx > 0 && stops[idx - 1].passed
        val followedInNext = followedId != null && nextVehicles.any { it.id == followedId }
        var seenFollowedInNext = false
        for (v in nextVehicles) {
            val isFollowed = v.id == followedId
            val rowPassed = isBetweenVehiclePassed(
                stopPassed = stop.passed,
                prevStopPassed = prevPassed,
                isFollowed = isFollowed,
                followedInSameGap = followedInNext,
                seenFollowedInSameGap = seenFollowedInNext,
            )
            rows.add(
                RouteListRow.BetweenStops(
                    key = "next_${idx}_${v.id}",
                    targetStopIdx = idx,
                    vehicle = v,
                    passed = rowPassed,
                    isFollowed = isFollowed,
                ),
            )
            if (isFollowed) seenFollowedInNext = true
        }
        val hereVehicles = resolveDirectionVehicles(stop.hereIds, vehiclesById, dir)
        rows.add(
            RouteListRow.Stop(
                key = "stop_${stop.bsId}_${idx}",
                stopIndex = idx,
                stop = stop,
                hereVehicles = hereVehicles,
                passed = stop.passed,
            ),
        )
    }
    return rows
}

/** List row index to scroll to: the first row carrying a vehicle, else the top. */
internal fun autoScrollTarget(rows: List<RouteListRow>): Int {
    val idx = rows.indexOfFirst { row ->
        when (row) {
            is RouteListRow.BetweenStops -> true
            is RouteListRow.Stop -> row.hereVehicles.isNotEmpty()
        }
    }
    return if (idx >= 0) idx else 0
}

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

/** Branch chips from [branches] plus an "all" chip; hidden when fewer than 2 branches exist. */
internal fun branchChips(
    branches: List<BranchUi>,
    selectedRouteTCd: String?,
    routeNo: String,
): List<BranchChipUi> {
    if (branches.size < 2) return emptyList()
    val fallback = routeNo.takeIf { it.isNotBlank() }
    val allChip = BranchChipUi(
        key = "all",
        routeTCd = null,
        label = "전체",
        selected = selectedRouteTCd == null,
    )
    return listOf(allChip) + branches.mapIndexed { idx, branch ->
        BranchChipUi(
            key = "branch:${branch.routeId}_$idx",
            routeTCd = branch.routeTCd,
            label = branch.label.takeIf { it.isNotBlank() } ?: fallback ?: branch.routeId,
            selected = branch.routeTCd != null && branch.routeTCd == selectedRouteTCd,
        )
    }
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

    val chips = remember(state.branches, state.routeTCd, state.routeNo) {
        branchChips(state.branches, state.routeTCd, state.routeNo)
    }

    val mapVehicles = remember(state.vehicles, dir) { vehiclesForMapDirection(state.vehicles, dir) }
    val listRows = remember(stops, state.vehicles, dir, state.followedId) {
        buildRouteListRows(stops, state.vehicles, dir, state.followedId)
    }

    val autoScrollFlag = remember(state.routeId, dir, state.routeTCd) { AutoScrollFlag() }
    val initialMapCenter = remember(state.routeId, dir) {
        mutableStateOf(routeMapCenter(stops, mapVehicles))
    }

    val mapStops = remember(stops) { routeMapStops(stops) }
    val mapBuses = remember(mapVehicles) { routeMapBuses(mapVehicles) }
    val polyline = remember(stops) { routePolyline(stops) }
    val banner = routeBanner(state.mode, state.message)

    LaunchedEffect(state.routeId, dir, state.routeTCd) {
        if (autoScrollFlag.done) return@LaunchedEffect
        snapshotFlow { latestState.stops }.first { it.isNotEmpty() }
        val current = latestState
        val curDir = dir ?: routeDirections(current.stops).firstOrNull()
        val curStops = directionStops(current.stops, curDir)
        val curMapVehicles = vehiclesForMapDirection(current.vehicles, curDir)
        if (initialMapCenter.value == null) {
            initialMapCenter.value = routeMapCenter(curStops, curMapVehicles)
        }
        val curRows = buildRouteListRows(curStops, current.vehicles, curDir, current.followedId)
        listState.animateScrollToItem(autoScrollTarget(curRows))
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
                Spacer(modifier = Modifier.weight(1f))
            }
        }

        if (chips.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items = chips, key = { it.key }) { chip ->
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
                onBusTap = { bus -> store.follow(toggleFollowId(state.followedId, bus.id)) },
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
                        items = listRows,
                        key = { _, row -> row.key },
                    ) { rowIdx, row ->
                        val isFirstRow = rowIdx == 0
                        val isLastRow = rowIdx == listRows.lastIndex
                        val lineAbovePassed = rowIdx > 0 && listRows[rowIdx - 1].passed
                        val lineBelowPassed = row.passed
                        when (row) {
                            is RouteListRow.BetweenStops -> {
                                RouteBetweenVehicleRow(
                                    vehicle = row.vehicle,
                                    isFollowed = row.isFollowed,
                                    passed = row.passed,
                                    isFirstRow = isFirstRow,
                                    isLastRow = isLastRow,
                                    lineAbovePassed = lineAbovePassed,
                                    lineBelowPassed = lineBelowPassed,
                                    onFollow = { store.follow(toggleFollowId(state.followedId, row.vehicle.id)) },
                                )
                            }
                            is RouteListRow.Stop -> {
                                RouteStopListRow(
                                    bsId = row.stop.bsId,
                                    stopName = row.stop.name,
                                    isEndpoint = row.stopIndex == 0 || row.stopIndex == stops.lastIndex,
                                    isFirstRow = isFirstRow,
                                    isLastRow = isLastRow,
                                    passed = row.passed,
                                    lineAbovePassed = lineAbovePassed,
                                    lineBelowPassed = lineBelowPassed,
                                    hereVehicles = row.hereVehicles,
                                    followedId = state.followedId,
                                    onOpenStop = onOpenStop,
                                    onFollowVehicle = { id -> store.follow(toggleFollowId(state.followedId, id)) },
                                )
                            }
                        }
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

@Composable
private fun RouteBetweenVehicleRow(
    vehicle: VehicleUi,
    isFollowed: Boolean,
    passed: Boolean,
    isFirstRow: Boolean,
    isLastRow: Boolean,
    lineAbovePassed: Boolean,
    lineBelowPassed: Boolean,
    onFollow: () -> Unit,
) {
    val colors = Dg.colors
    val normalTrack = colors.fg.copy(alpha = 0.8f)
    val trackAboveColor = if (lineAbovePassed) colors.passed else normalTrack
    val trackBelowColor = if (lineBelowPassed) colors.passed else normalTrack
    val estimate = vehicle.basis == PositionBasis.StopLevel
    val dotColor = when {
        isFollowed -> colors.accent
        passed -> colors.passed
        else -> regionColor(vehicle.region, vehicle.express, colors)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(DgTokens.Radius.control))
            .then(if (isFollowed) Modifier.background(colors.accentSoft) else Modifier)
            .clickable(onClick = onFollow)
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

            if (!isFirstRow) {
                drawLine(
                    color = trackAboveColor,
                    start = Offset(cx, 0f),
                    end = Offset(cx, cy),
                    strokeWidth = lineWidth,
                )
            }
            if (!isLastRow) {
                drawLine(
                    color = trackBelowColor,
                    start = Offset(cx, cy),
                    end = Offset(cx, size.height),
                    strokeWidth = lineWidth,
                )
            }

            val radius = if (isFollowed) 7.dp.toPx() else 6.dp.toPx()
            if (estimate) {
                drawCircle(
                    color = colors.bg,
                    radius = radius,
                    center = Offset(cx, cy),
                )
                drawCircle(
                    color = dotColor,
                    radius = radius,
                    center = Offset(cx, cy),
                    style = Stroke(width = 2.dp.toPx()),
                )
            } else {
                drawCircle(
                    color = dotColor,
                    radius = radius,
                    center = Offset(cx, cy),
                )
                drawCircle(
                    color = colors.bg,
                    radius = radius,
                    center = Offset(cx, cy),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 5.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            InlineVehicleBadge(
                vehicle = vehicle,
                isFollowed = isFollowed,
                passed = passed,
                onClick = null,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteStopListRow(
    bsId: String?,
    stopName: String,
    isEndpoint: Boolean,
    isFirstRow: Boolean,
    isLastRow: Boolean,
    passed: Boolean,
    lineAbovePassed: Boolean,
    lineBelowPassed: Boolean,
    hereVehicles: List<VehicleUi>,
    followedId: String?,
    onOpenStop: (String) -> Unit,
    onFollowVehicle: (String) -> Unit,
) {
    val colors = Dg.colors
    val normalTrack = colors.fg.copy(alpha = 0.8f)
    val trackAboveColor = if (lineAbovePassed) colors.passed else normalTrack
    val trackBelowColor = if (lineBelowPassed) colors.passed else normalTrack
    val hasVehicle = hereVehicles.isNotEmpty()
    val hasFollowed = followedId != null && hereVehicles.any { it.id == followedId }
    val dotFillColor = when {
        hasFollowed -> colors.accent
        hasVehicle && !passed -> colors.accent
        hasVehicle -> colors.passed
        passed -> colors.bg
        isEndpoint -> colors.fg
        else -> colors.bg
    }
    val dotStrokeColor = when {
        hasVehicle -> colors.bg
        passed -> colors.passed
        else -> colors.fg
    }
    val nameColor = if (passed) colors.muted.copy(alpha = 0.7f) else colors.fg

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

            if (!isFirstRow) {
                drawLine(
                    color = trackAboveColor,
                    start = Offset(cx, 0f),
                    end = Offset(cx, cy),
                    strokeWidth = lineWidth,
                )
            }
            if (!isLastRow) {
                drawLine(
                    color = trackBelowColor,
                    start = Offset(cx, cy),
                    end = Offset(cx, size.height),
                    strokeWidth = lineWidth,
                )
            }

            val radius = if (hasVehicle) 6.5.dp.toPx() else 5.5.dp.toPx()
            drawCircle(
                color = dotFillColor,
                radius = radius,
                center = Offset(cx, cy),
            )
            drawCircle(
                color = dotStrokeColor,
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
                fontWeight = if (hasVehicle && !passed) DgTokens.Type.strongWeight else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (hasVehicle) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    hereVehicles.forEach { vehicle ->
                        InlineVehicleBadge(
                            vehicle = vehicle,
                            isFollowed = vehicle.id == followedId,
                            passed = passed,
                            onClick = { onFollowVehicle(vehicle.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineVehicleBadge(
    vehicle: VehicleUi,
    isFollowed: Boolean,
    passed: Boolean,
    onClick: (() -> Unit)?,
) {
    val colors = Dg.colors
    val dotColor = if (isFollowed) {
        colors.accent
    } else {
        regionColor(
            region = vehicle.region,
            express = vehicle.express,
            colors = colors,
        )
    }
    val badgeShape = RoundedCornerShape(DgTokens.Radius.sign)
    val bgColor = if (isFollowed) colors.accentSoft else colors.bg2
    val borderWidth = if (isFollowed) 1.5.dp else 0.5.dp
    val borderColor = if (isFollowed) colors.accent else colors.line

    Row(
        modifier = Modifier
            .clip(badgeShape)
            .then(if (passed && !isFollowed) Modifier.alpha(0.55f) else Modifier)
            .background(bgColor)
            .border(borderWidth, borderColor, badgeShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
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
            color = when {
                isFollowed -> colors.accent
                estimate -> colors.muted
                else -> colors.fg
            },
            fontSize = DgTokens.Type.chipSize,
            fontWeight = DgTokens.Type.strongWeight,
            maxLines = 1,
        )
        LowFloorMark(lowFloor = vehicle.lowFloor)
    }
}
