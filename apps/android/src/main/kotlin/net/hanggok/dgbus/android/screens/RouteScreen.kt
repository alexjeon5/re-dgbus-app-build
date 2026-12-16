package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.ui.DgHaptic
import net.hanggok.dgbus.android.ui.rememberDgHaptics
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import net.hanggok.dgbus.android.location.LocationHub
import net.hanggok.dgbus.android.nav.LocalDgbus
import net.hanggok.dgbus.android.nav.RideNotifier
import net.hanggok.dgbus.android.nav.RouteFollow
import net.hanggok.dgbus.android.nav.StopFocus
import net.hanggok.dgbus.android.ride.KeepScreenOn
import net.hanggok.dgbus.android.ride.RideSession
import net.hanggok.dgbus.android.ride.RIDE_ALERT_TITLE
import net.hanggok.dgbus.android.ride.hasNotificationPermission
import net.hanggok.dgbus.android.ride.needsNotificationPermission
import net.hanggok.dgbus.android.ride.rideAlertSub
import net.hanggok.dgbus.android.ride.rideControllerFor
import net.hanggok.dgbus.android.ride.ridePickStops
import net.hanggok.dgbus.android.ride.shouldNotifyRide
import net.hanggok.dgbus.android.ride.vibrateRideAlert
import net.hanggok.dgbus.android.screens.ride.RidePickBlock
import net.hanggok.dgbus.android.screens.ride.RidePickRow
import net.hanggok.dgbus.android.screens.ride.RidePromptCard
import net.hanggok.dgbus.android.screens.ride.RideRidingBlock
import net.hanggok.dgbus.android.screens.ride.rideBusLine
import net.hanggok.dgbus.android.screens.route.BranchChips
import net.hanggok.dgbus.android.screens.route.DirTabs
import net.hanggok.dgbus.android.screens.route.FollowBar
import net.hanggok.dgbus.android.screens.route.GapStrip
import net.hanggok.dgbus.android.screens.route.NearPinCard
import net.hanggok.dgbus.android.screens.route.REFOLLOW_MS
import net.hanggok.dgbus.android.screens.route.ROUTE_SNAP_FRACTIONS
import net.hanggok.dgbus.android.screens.route.RideMode
import net.hanggok.dgbus.android.screens.route.RouteBusRow
import net.hanggok.dgbus.android.screens.route.RouteForkBranch
import net.hanggok.dgbus.android.screens.route.RouteForkHead
import net.hanggok.dgbus.android.screens.route.RouteHeadRow
import net.hanggok.dgbus.android.screens.route.RouteNotes
import net.hanggok.dgbus.android.screens.route.RouteStopRow
import net.hanggok.dgbus.android.screens.route.SNAP_INFO
import net.hanggok.dgbus.android.screens.route.activeDir
import net.hanggok.dgbus.android.screens.route.autoScrollIndex
import net.hanggok.dgbus.android.screens.route.branchChips
import net.hanggok.dgbus.android.screens.route.buildRouteScene
import net.hanggok.dgbus.android.screens.route.desiredSnap
import net.hanggok.dgbus.android.screens.route.favoriteRouteId
import net.hanggok.dgbus.android.screens.route.favoriteRouteTCd
import net.hanggok.dgbus.android.screens.route.refollowOffered
import net.hanggok.dgbus.android.screens.route.routeBanner
import net.hanggok.dgbus.android.screens.route.routeRowKeys
import net.hanggok.dgbus.android.screens.route.toggleFollowId
import net.hanggok.dgbus.android.screens.route.trackSlots
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.EmptyHint
import net.hanggok.dgbus.android.ui.ScreenFrame
import net.hanggok.dgbus.store.FavoriteKind
import net.hanggok.dgbus.store.LiveMode
import net.hanggok.dgbus.store.RidePhase
import net.hanggok.dgbus.store.RouteListRowUi

@Composable
fun RouteScreen(
    store: net.hanggok.dgbus.store.RouteStore,
    onOpenStop: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    /** Takes a hold on the route store for the ride session (so it keeps updating after the screen is gone) and returns how to let it go. */
    holdStore: () -> (() -> Unit) = { {} },
    /** A stop to scroll to and centre on (from the stop screen's "반대 방향"); null when there is none. */
    focusStop: StopFocus? = null,
    onFocusConsumed: () -> Unit = {},
    /** A bus to follow (keeping the zoom) once the route shows it: the route was opened from that bus on home. */
    followRequest: RouteFollow? = null,
    onFollowConsumed: (seq: Int) -> Unit = {},
) {
    val dgbus = LocalDgbus.current
    val context = LocalContext.current
    val colors = Dg.colors
    val state by store.state.collectAsStateWithLifecycle()
    val layers by dgbus.settings.layers.collectAsStateWithLifecycle()
    val favItems by dgbus.favorites.items.collectAsStateWithLifecycle()
    val fix by LocationHub.fix.collectAsStateWithLifecycle()
    val latestState by rememberUpdatedState(state)
    val haptics = rememberDgHaptics()
    LaunchedEffect(state.mode == LiveMode.Error) {
        if (state.mode == LiveMode.Error) haptics.perform(DgHaptic.Error)
    }

    // ---- ride ----
    val rc = remember(store) { rideControllerFor(dgbus, store) }
    val ride by rc.state.collectAsStateWithLifecycle()
    val latestRide by rememberUpdatedState(ride)
    val riding = ride.phase == RidePhase.Riding
    // While a ride session runs it feeds fixes and ticks into the controller (also with the screen gone or off).
    val session by RideSession.current.collectAsStateWithLifecycle()
    val sessionFeeds by rememberUpdatedState(session?.rc === rc)
    val latestHold by rememberUpdatedState(holdStore)

    DisposableEffect(riding) {
        LocationHub.acquire(context, highAccuracy = riding)
        onDispose { LocationHub.release() }
    }
    LaunchedEffect(fix) {
        val f = fix
        store.updateMe(f?.lat, f?.lng)
        if (f != null && !sessionFeeds) rc.onFix(f.lat, f.lng, f.accM, f.atMs)
    }
    LaunchedEffect(rc) {
        while (true) {
            delay(1_000)
            if (!sessionFeeds) rc.tick(System.currentTimeMillis())
        }
    }
    // Picking a stop or riding: the session (GPS, ticks, store, foreground service) takes over from the screen.
    LaunchedEffect(rc, ride.phase) {
        if (ride.phase == RidePhase.Pick || ride.phase == RidePhase.Riding) {
            RideSession.begin(context, store, rc) { latestHold() }
        }
    }
    LaunchedEffect(ride.phase, ride.vehicleId) {
        when (ride.phase) {
            RidePhase.Pick, RidePhase.Riding -> store.startRide(ride.vehicleId)
            RidePhase.Idle, RidePhase.Prompt -> if (store.rideVehicle.value != null) store.endRide()
        }
    }
    LaunchedEffect(ride.phase, ride.targetBsId) {
        store.setRideTarget(ride.targetBsId.takeIf { ride.phase == RidePhase.Pick || ride.phase == RidePhase.Riding })
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ride.vibrate, ride.phase) {
        val s = ride
        // With a session running, it already vibrated and notified.
        if (s.phase == RidePhase.Riding && s.vibrate && !sessionFeeds) {
            vibrateRideAlert(context)
            if (shouldNotifyRide(s, lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))) {
                RideNotifier.notify(context, RIDE_ALERT_TITLE, rideAlertSub(s))
            }
        }
    }
    KeepScreenOn(riding)
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val askNotifications = {
        if (needsNotificationPermission(Build.VERSION.SDK_INT, hasNotificationPermission(context))) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val acceptRide = {
        rc.accept()
        askNotifications()
    }

    // ---- follow camera ----
    var camFollowing by remember(state.followedId) { mutableStateOf(true) }
    var releasedAt by remember(state.followedId) { mutableStateOf<Long?>(null) }
    var refollowNow by remember(state.followedId) { mutableLongStateOf(0L) }
    LaunchedEffect(releasedAt) {
        val t = releasedAt ?: return@LaunchedEffect
        refollowNow = t
        delay(REFOLLOW_MS + 50)
        refollowNow = System.currentTimeMillis()
    }
    val refollow = refollowOffered(state.followedId, camFollowing, releasedAt, refollowNow)
    // The bus whose follow start keeps the zoom (route opened from that bus on home); any other follow zooms in.
    var keepZoomFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.followedId) {
        if (keepZoomFor != null && state.followedId != keepZoomFor) keepZoomFor = null
    }
    val follow = { id: String ->
        camFollowing = true
        releasedAt = null
        keepZoomFor = null
        store.follow(toggleFollowId(latestState.followedId, id))
    }
    val latestFollowRequest by rememberUpdatedState(followRequest)

    // ---- map layer ----
    val scene = LocalMapScene.current
    val panelMode = LocalPanelMode.current
    var sheetPx by remember { mutableIntStateOf(0) }
    var fit by remember(store) { mutableIntStateOf(0) }
    val dirKey = activeDir(state)
    val hasStops = state.stops.isNotEmpty()
    // The route fit waits while a bus from home is still to be followed (web: follow, not fit).
    LaunchedEffect(dirKey, hasStops) {
        if (hasStops && latestState.followedId == null && latestFollowRequest == null) fit += 1
    }
    // Route opened from a bus on home (web `goRoute(r, followVehicleId)`): follow it once it is in the data (<= 10 s).
    LaunchedEffect(followRequest?.seq) {
        val req = followRequest ?: return@LaunchedEffect
        try {
            val found = withTimeoutOrNull(FOLLOW_KICK_WAIT_MS) {
                store.state.first { s -> s.vehicles.any { it.id == req.vehicleId } }
            }
            if (found != null) {
                camFollowing = true
                releasedAt = null
                keepZoomFor = req.vehicleId
                store.follow(req.vehicleId)
            } else if (latestState.stops.isNotEmpty() && latestState.followedId == null) {
                fit += 1
            }
        } finally {
            onFollowConsumed(req.seq)
        }
    }
    val tapStop by rememberUpdatedState(onOpenStop)
    // Web `focusStop`: opening a stop from the route ends the follow (not during a ride, which owns it).
    val openStop: (String) -> Unit = { id ->
        val phase = latestRide.phase
        if (latestState.followedId != null && (phase == RidePhase.Idle || phase == RidePhase.Prompt)) store.follow(null)
        tapStop(id)
    }
    LaunchedEffect(state, layers, fix, ride.targetBsId, ride.phase, fit, camFollowing, keepZoomFor, sheetPx, panelMode) {
        val picking = ride.phase == RidePhase.Pick
        scene.route = buildRouteScene(
            state = state,
            layers = layers,
            me = fix,
            rideTargetBsId = ride.targetBsId.takeIf { picking || ride.phase == RidePhase.Riding },
            fitRequest = fit,
            followCamera = camFollowing,
            followKeepZoom = keepZoomFor != null && keepZoomFor == state.followedId,
            insets = if (panelMode) MapInsetsPx.Zero else MapInsetsPx(bottom = sheetPx),
            onVehicleTap = { v -> follow(v.id) },
            onStopTap = { id -> if (latestRide.phase == RidePhase.Pick) rc.pick(id) else openStop(id) },
            onUserMove = {
                if (camFollowing && latestState.followedId != null) {
                    camFollowing = false
                    releasedAt = System.currentTimeMillis()
                }
            },
        )
    }
    DisposableEffect(scene) { onDispose { scene.route = null } }

    // ---- list ----
    val rows = state.rows
    val keys = remember(rows) { routeRowKeys(rows) }
    val slots = remember(rows) { trackSlots(rows) }
    val endSeqs = remember(rows) { rows.filterIsInstance<RouteListRowUi.Stop>().let { l -> setOfNotNull(l.firstOrNull()?.stop?.seq, l.lastOrNull()?.stop?.seq) } }
    val chips = remember(state.branches, state.branchAll, state.listBranchId, state.routeNo) { branchChips(state) }
    val listState = rememberLazyListState()
    val picking = ride.phase == RidePhase.Pick
    val tabsInHeader = state.follow == null && ride.phase == RidePhase.Idle
    val otherNotes = remember(state.closedLine, state.repNote) {
        listOf(state.closedLine, state.repNote).filter { it.isNotBlank() }
    }
    val hasNotes = state.serviceLine.isNotBlank() || otherNotes.isNotEmpty()
    // The expanded service line is remembered per branch (web `S.serviceOpen`: "all" or the branch id).
    var serviceOpenKey by remember(store) { mutableStateOf<String?>(null) }
    val serviceKey = if (state.branchAll) "all" else state.listBranchId.toString()
    val serviceOpen = state.serviceRows.isNotEmpty() && serviceOpenKey == serviceKey
    val banner = routeBanner(state.mode, state.message)
    val showTabs = !tabsInHeader && state.dirTabs.size > 1
    val showStrip = layers.strip && state.gapStrip != null
    val leading = listOf(showTabs, chips.isNotEmpty(), banner != null, state.nearPin != null, showStrip, hasNotes).count { it }

    // Open on the followed bus or the stop nearest to me; once per direction/follow, never on a plain refresh.
    var scrolledFor by remember(store) { mutableStateOf<Pair<String?, String?>?>(null) }
    LaunchedEffect(dirKey, state.followedId, rows.isNotEmpty(), picking) {
        val key = dirKey to state.followedId
        if (picking || rows.isEmpty() || scrolledFor == key) return@LaunchedEffect
        scrolledFor = key
        listState.scrollToItem(leading + autoScrollIndex(latestState.rows))
    }

    // "반대 방향" from the stop screen: show the stop in the new direction, in the list and on the map.
    val latestLeading by rememberUpdatedState(leading)
    LaunchedEffect(focusStop, rows.isNotEmpty()) {
        val f = focusStop ?: return@LaunchedEffect
        val at = latestState.rows.indexOfFirst { it is RouteListRowUi.Stop && it.stop.bsId == f.bsId }
        if (at < 0) return@LaunchedEffect
        scrolledFor = dirKey to latestState.followedId
        listState.scrollToItem(latestLeading + at)
        if (f.lat != null && f.lng != null) {
            delay(320)
            scene.focus(f.lat, f.lng, minZoom = FocusZooms.ROUTE_STOP)
        }
        onFocusConsumed()
    }

    val mode = when (ride.phase) {
        RidePhase.Idle -> RideMode.None
        RidePhase.Prompt -> RideMode.Prompt
        RidePhase.Pick -> RideMode.Pick
        RidePhase.Riding -> RideMode.Riding
    }
    val snap = desiredSnap(mode, state.follow != null)
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val isFav = favItems.any { it.kind == FavoriteKind.Route && it.routeNo == state.routeNo }
    val vehicleOfRide = state.vehicles.firstOrNull { it.id == ride.vehicleId }

    ScreenFrame(
        snapFractions = ROUTE_SNAP_FRACTIONS,
        initialIndex = SNAP_INFO,
        minPeekDp = 180,
        onSettledHeight = { sheetPx = it },
        requestSnap = snap,
        header = {
            RouteHeadRow(
                state = state,
                favorite = isFav,
                onBack = onBack,
                onToggleFavorite = {
                    val on = dgbus.favorites.toggleRoute(state.routeNo, favoriteRouteId(state), favoriteRouteTCd(state), state.dir)
                    if (on) haptics.perform(DgHaptic.FavoriteOn)
                },
            )
            if (ride.phase == RidePhase.Prompt) {
                RidePromptCard(ride, onAccept = acceptRide, onDismiss = rc::dismiss)
            }
            when (ride.phase) {
                RidePhase.Pick -> RidePickBlock(
                    s = ride,
                    onPickRecent = rc::pick,
                    onConfirm = { rc.confirm(); if (layers.rideAlert) haptics.perform(DgHaptic.AlarmSet) },
                    onCancel = { rc.end() },
                )
                RidePhase.Riding -> RideRidingBlock(
                    s = ride,
                    busLine = rideBusLine(ride, vehicleOfRide),
                    onChangeTarget = rc::changeTarget,
                    onEnd = { rc.end("탑승을 종료했어요") },
                )
                else -> state.follow?.let { bar ->
                    FollowBar(
                        bar = bar,
                        state = state,
                        refollow = refollow,
                        onRide = {
                            state.followedId?.let { id ->
                                // Ride start follows the bus like a tap (web ride.js): back to it if the camera was released.
                                camFollowing = true
                                releasedAt = null
                                keepZoomFor = null
                                rc.start(id)
                                askNotifications()
                            }
                        },
                        onStop = { store.follow(null) },
                        onRefollow = { camFollowing = true; releasedAt = null; keepZoomFor = null },
                    )
                }
            }
            if (tabsInHeader) DirTabs(state.dirTabs, state.dir, onPick = store::setDir)
        },
    ) {
        when {
            !hasStops && state.infoError != null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyHint(state.infoError ?: "")
            }
            !hasStops -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (banner != null) EmptyHint(banner)
                else CircularProgressIndicator(color = colors.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
            }
            picking -> LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = navBottom + 16.dp),
            ) {
                val pickStops = ridePickStops(ride)
                itemsIndexed(items = pickStops, key = { _, p -> "pick:${p.second.bsId}:${p.first}" }) { _, (_, stop) ->
                    RidePickRow(stop, selected = stop.bsId == ride.targetBsId, onClick = { stop.bsId?.let(rc::pick) })
                }
            }
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 0.dp, end = 0.dp, top = 4.dp, bottom = navBottom + 16.dp),
            ) {
                if (showTabs) item(key = "tabs") { DirTabs(state.dirTabs, state.dir, onPick = store::setDir) }
                if (chips.isNotEmpty()) item(key = "chips") {
                    BranchChips(chips, onPick = { id -> store.setBranch(id) })
                }
                if (banner != null) item(key = "banner") {
                    Text(
                        text = banner,
                        color = if (state.mode == LiveMode.Error) colors.err else colors.muted,
                        fontSize = DgTokens.Type.smallSize,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                state.nearPin?.let { pin -> item(key = "pin") { NearPinCard(pin, onClick = { openStop(pin.bsId) }) } }
                if (showStrip) state.gapStrip?.let { strip -> item(key = "strip") { GapStrip(strip) } }
                if (hasNotes) item(key = "notes") {
                    RouteNotes(
                        serviceLine = state.serviceLine,
                        serviceRows = state.serviceRows,
                        open = serviceOpen,
                        onToggle = { serviceOpenKey = if (serviceOpen) null else serviceKey },
                        others = otherNotes,
                    )
                }
                if (rows.isEmpty()) item(key = "empty") {
                    EmptyHint(if (state.mode == LiveMode.Starting) "조회 중…" else "정류장 정보 없음")
                }
                itemsIndexed(
                    items = rows,
                    key = { i, _ -> keys[i] },
                    contentType = { _, row -> row::class },
                ) { i, row ->
                    val slot = slots[i]
                    val rowMod = Modifier.padding(horizontal = 12.dp)
                    when (row) {
                        is RouteListRowUi.Stop -> RouteStopRow(
                            row = row,
                            slot = slot,
                            endpoint = row.stop.seq in endSeqs,
                            hasBus = row.stop.vehicleHere,
                            onClick = { row.stop.bsId?.let(openStop) },
                            modifier = rowMod,
                        )
                        is RouteListRowUi.Bus -> RouteBusRow(
                            row = row,
                            slot = slot,
                            showModel = layers.vehType,
                            onClick = { follow(row.vehicle.id) },
                            modifier = rowMod,
                        )
                        is RouteListRowUi.ForkHead -> RouteForkHead(row, onClick = { store.toggleFork(row.key) }, modifier = rowMod)
                        is RouteListRowUi.ForkBranch -> RouteForkBranch(row, modifier = rowMod)
                    }
                }
            }
        }
    }
}
