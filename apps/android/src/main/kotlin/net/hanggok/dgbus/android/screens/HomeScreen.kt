package net.hanggok.dgbus.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.hanggok.dgbus.android.location.LocationHub
import net.hanggok.dgbus.android.nav.LocalDgbus
import net.hanggok.dgbus.android.nav.MapFocus
import net.hanggok.dgbus.android.ui.ScreenFrame
import net.hanggok.dgbus.map.MapDefaults
import net.hanggok.dgbus.map.VisibleArea
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.FavoritesStore
import net.hanggok.dgbus.store.HomeStore
import net.hanggok.dgbus.store.Notice
import net.hanggok.dgbus.store.NoticeKind
import net.hanggok.dgbus.store.SearchAction
import net.hanggok.dgbus.store.VehicleUi

/** Sheet snaps of the phone layout: peek (around cards), half, tall. */
private val HomeSnaps = listOf(0f, 0.5f, 0.88f)
private const val HomeInitialSnap = 1
private const val HomePeekDp = 190

internal fun isLocationPermissionGranted(results: Map<String, Boolean>): Boolean =
    results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
        results[Manifest.permission.ACCESS_COARSE_LOCATION] == true

private fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
    return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
}

private fun locationServiceOn(context: Context): Boolean = runCatching {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
    LocationManagerCompat.isLocationEnabled(manager)
}.getOrDefault(true)

/** Last position forwarded to the store; a plain holder, never read during composition. */
private class SentFix {
    var at: LatLng? = null
}

@Composable
fun HomeScreen(
    store: HomeStore,
    favorites: FavoritesStore,
    onOpenRoute: (routeId: String, routeNo: String?) -> Unit,
    onOpenStop: (bsId: String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    /** A bus tapped on home: open its route and follow that bus (keeping the zoom). */
    onOpenVehicleRoute: (routeId: String, routeNo: String?, vehicleId: String) -> Unit = { id, no, _ -> onOpenRoute(id, no) },
    onOpenRouteAtStop: (routeId: String, routeNo: String?, bsId: String, moveDir: String?) -> Unit = { id, no, _, _ -> onOpenRoute(id, no) },
    mapFocus: MapFocus? = null,
    onClearMapFocus: () -> Unit = {},
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dgbus = LocalDgbus.current
    val scene = LocalMapScene.current
    val panelMode = LocalPanelMode.current

    val state by store.state.collectAsStateWithLifecycle()
    val extras by store.extras.collectAsStateWithLifecycle()
    val favItems by favorites.items.collectAsStateWithLifecycle()
    val sort by favorites.sort.collectAsStateWithLifecycle()
    val layers by dgbus.settings.layers.collectAsStateWithLifecycle()
    val recentStore = remember(dgbus) { dgbus.recents() }
    val recents by recentStore.items.collectAsStateWithLifecycle()
    val catalog = remember(dgbus) { dgbus.stopCatalog() }
    val catalogEntries by catalog.entries.collectAsStateWithLifecycle()
    LaunchedEffect(catalog) {
        try {
            catalog.ensure()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The catalog only adds star positions and recent-stop coordinates.
        }
    }

    fun toast(text: String) = dgbus.notices().show(Notice(NoticeKind.Toast, "locate", text))

    // ---- own position (LocationHub) -----------------------------------------------------------
    var locating by remember { mutableStateOf(false) }
    var requestedAt by remember { mutableLongStateOf(0L) }
    var announce by remember { mutableStateOf(false) }
    var trackPaused by remember { mutableStateOf(false) }
    var focusPending by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    var center by remember { mutableStateOf<LatLng?>(null) }
    var startPos by remember { mutableStateOf<LatLng?>(null) }
    val sent = remember { SentFix() }

    val hubFix by LocationHub.fix.collectAsStateWithLifecycle()
    val fix = if (locating && homeIsFreshFix(hubFix?.atMs, requestedAt)) hubFix else null
    val located = fix != null

    DisposableEffect(Unit) {
        onDispose {
            if (held) {
                held = false
                LocationHub.release()
            }
        }
    }

    fun stopLocate() {
        locating = false
        trackPaused = false
        focusPending = false
        sent.at = null
        if (held) {
            held = false
            LocationHub.release()
        }
        store.clearMe()
    }

    fun fail(f: HomeLocateFailure) {
        if (announce) toast(homeLocateFailureText(f))
        stopLocate()
    }

    fun startLocate() {
        if (!locationServiceOn(context)) {
            if (announce) toast(homeLocateFailureText(HomeLocateFailure.Unavailable))
            return
        }
        requestedAt = System.currentTimeMillis()
        locating = true
        trackPaused = false
        focusPending = true
        if (!held) {
            held = true
            LocationHub.acquire(context, highAccuracy = true)
        }
    }

    val permissions = remember {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        if (isLocationPermissionGranted(results)) {
            startLocate()
        } else {
            toast(homeLocateFailureText(HomeLocateFailure.Denied))
        }
    }

    val locatedNow by rememberUpdatedState(located)
    LaunchedEffect(locating, requestedAt) {
        if (!locating) return@LaunchedEffect
        delay(HOME_LOCATE_TIMEOUT_MS)
        if (!locatedNow) fail(HomeLocateFailure.Timeout)
    }

    val tracking = homeIsTrackingMe(layers.followMe, located, state.aroundSource, trackPaused)
    val trackingNow by rememberUpdatedState(tracking)
    val focusNow by rememberUpdatedState(mapFocus)
    LaunchedEffect(fix?.atMs) {
        val f = fix ?: return@LaunchedEffect
        if (homeShouldForwardFix(sent.at, f.lat, f.lng)) {
            sent.at = LatLng(f.lat, f.lng)
            store.setMe(f.lat, f.lng, f.accM)
        }
        if (focusPending) {
            focusPending = false
            // The silent start must not pull the map away from a stop the user just opened from search.
            if (announce || focusNow == null) {
                onClearMapFocus()
                scene.focus(f.lat, f.lng, minZoom = FocusZooms.ME)
            }
        } else if (trackingNow) {
            // Web `onFix`: a plain pan to me (500 ms ease-out), the zoom stays.
            scene.focus(f.lat, f.lng, keepZoom = true, animMs = ME_PAN_MS)
        }
    }

    fun backToMe() {
        val f = fix ?: return
        trackPaused = false
        onClearMapFocus()
        store.backToMe()
        scene.focus(f.lat, f.lng, minZoom = FocusZooms.ME)
    }

    fun onLocateClick() {
        val f = fix
        when {
            locating && f != null -> {
                if (homeIsAwayFromMe(center?.lat, center?.lng, f.lat, f.lng, trackPaused, state.paused)) backToMe() else stopLocate()
            }
            locating -> stopLocate()
            else -> {
                announce = true
                if (hasLocationPermission(context)) startLocate() else permissionLauncher.launch(permissions)
            }
        }
    }

    // ---- first position of the map ------------------------------------------------------------
    val initialFocus = remember { mapFocus }
    LaunchedEffect(Unit) {
        if (initialFocus != null) {
            scene.focus(initialFocus.lat, initialFocus.lng, minZoom = FocusZooms.CATALOG_STOP)
            store.setVisibleArea(VisibleArea(initialFocus.lat, initialFocus.lng, HOME_START_SCAN_R))
        } else {
            val start = try {
                dgbus.startPosition(LocationHub.fix.value?.lat, LocationHub.fix.value?.lng)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val lat = start?.lat ?: MapDefaults.CENTER_LAT
            val lng = start?.lng ?: MapDefaults.CENTER_LNG
            if (start != null) startPos = LatLng(lat, lng)
            scene.focus(lat, lng, minZoom = startZoomOf(start?.source))
            store.setVisibleArea(VisibleArea(lat, lng, HOME_START_SCAN_R))
        }
        if (hasLocationPermission(context)) {
            announce = false
            startLocate()
        }
    }
    var appliedFocusSeq by remember { mutableIntStateOf(mapFocus?.seq ?: 0) }
    LaunchedEffect(mapFocus?.seq) {
        val focus = mapFocus ?: return@LaunchedEffect
        if (focus.seq != appliedFocusSeq) {
            appliedFocusSeq = focus.seq
            scene.focus(focus.lat, focus.lng, minZoom = FocusZooms.CATALOG_STOP)
            store.setVisibleArea(VisibleArea(focus.lat, focus.lng, HOME_START_SCAN_R))
        }
    }

    // ---- opening things ------------------------------------------------------------------------
    val routeByNo: (String) -> Unit = { routeNo ->
        scope.launch {
            val search = dgbus.searchStore()
            try {
                val action = search.submitNow(routeNo)
                if (action is SearchAction.OpenRoute) action.branches.firstOrNull()?.let { onOpenRoute(it.id, routeNo) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // No route found: the tap does nothing, like the web.
            } finally {
                search.close()
            }
        }
    }
    val openers = HomeOpeners(route = onOpenRoute, routeByNo = routeByNo, stop = onOpenStop, routeAtStop = onOpenRouteAtStop)
    val openVehicle: (VehicleUi) -> Unit = { v ->
        v.routeId?.let { onOpenVehicleRoute(it, v.routeNo.takeIf { no -> no.isNotBlank() }, v.id) }
    }

    // ---- sheet state ---------------------------------------------------------------------------
    var snapIndex by remember { mutableIntStateOf(HomeInitialSnap) }
    var sheetPx by remember { mutableIntStateOf(0) }
    var topBarBottomPx by remember { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableStateOf(0) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val peeking = !panelMode && snapIndex == 0

    val rows = state.rows
    val rowsNow by rememberUpdatedState(rows)
    val pager = rememberPagerState { rowsNow.size }
    val selectedBusId = if (peeking) homeSelectedAroundId(rows.map { it.vehicle.id }, pager.currentPage) else null

    // Favourite order follows the own position (else the start position), re-sorted only after a >100 m move.
    val anchorHolder = remember { arrayOfNulls<LatLng>(1) }
    val sortAnchor = homeSortAnchor(anchorHolder[0], fix?.lat, fix?.lng, startPos).also { anchorHolder[0] = it }

    // ---- map layer -----------------------------------------------------------------------------
    val insetTop = with(density) { 8.dp.roundToPx() }
    val insets = if (panelMode) MapInsetsPx.Zero else MapInsetsPx(top = topBarBottomPx + insetTop, bottom = sheetPx)
    val stars = remember(favItems, catalogEntries) { homeStarStops(favItems, catalogEntries) }
    val latestIdle = rememberUpdatedState(
        newValue = { lat: Double, lng: Double, r: Double ->
            center = LatLng(lat, lng)
            onClearMapFocus()
            store.setVisibleArea(VisibleArea(lat, lng, r))
        },
    )
    val latestUserMove = rememberUpdatedState(newValue = { if (trackingNow) trackPaused = true })
    val latestVehicleTap = rememberUpdatedState(openVehicle)
    val latestStopTap = rememberUpdatedState(onOpenStop)
    val onIdle = remember { { lat: Double, lng: Double, r: Double -> latestIdle.value(lat, lng, r) } }
    val onUserMove = remember { { latestUserMove.value() } }
    val onVehicleTap = remember { { v: VehicleUi -> latestVehicleTap.value(v) } }
    val onStopTap = remember { { id: String -> latestStopTap.value(id) } }
    val layer = remember(state.vehicles, fix?.lat, fix?.lng, fix?.accM, stars, layers, insets, selectedBusId) {
        SceneLayer(
            vehicles = state.vehicles,
            me = fix?.let { LatLngD(it.lat, it.lng) },
            meAccM = fix?.accM,
            starStops = stars,
            pill = homeUsePills(state.vehicles),
            layers = layers,
            insets = insets,
            followedId = selectedBusId,
            followCamera = false,
            onVehicleTap = onVehicleTap,
            onStopTap = onStopTap,
            onCameraIdle = onIdle,
            onUserMove = onUserMove,
        )
    }
    SideEffect { scene.home = layer }
    DisposableEffect(scene) { onDispose { scene.home = null } }

    // ---- layout ---------------------------------------------------------------------------------
    val locateUi = homeLocateUi(locating, located, tracking)
    val backText = homeBackChipText(layers.followMe, located, state.aroundSource, trackPaused)
    val aroundLabel = state.title.ifEmpty { "내 주변" } + extras.countText.let { if (it.isEmpty()) "" else " $it" }

    val peekHeader: (@Composable ColumnScope.() -> Unit)? = if (peeking) {
        {
            HomeAroundCards(
                rows = rows,
                pagerState = pager,
                emptyText = state.aroundMessage.ifEmpty { extras.emptyText },
                onOpen = openVehicle,
            )
        }
    } else {
        null
    }

    Box(modifier = Modifier.fillMaxSize()) {
        ScreenFrame(
            snapFractions = HomeSnaps,
            initialIndex = HomeInitialSnap,
            minPeekDp = HomePeekDp,
            onSettledHeight = { sheetPx = it },
            onSnapChanged = { snapIndex = it },
            header = peekHeader,
        ) {
            if (panelMode) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    HomeSearchField(onOpenSearch, flat = true, modifier = Modifier.weight(1f))
                    HomeLocateButton(locateUi, ::onLocateClick, flat = true)
                    HomeSettingsButton(onOpenSettings, flat = true)
                }
                if (backText != null) {
                    HomeBackChip(backText, ::backToMe, flat = true, modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
            HomeSegment(
                labels = listOf("즐겨찾기", aroundLabel),
                selectedIndex = tab,
                onSelect = { tab = it },
            )
            if (tab == 0) {
                HomeFavoritesList(
                    state = state,
                    extras = extras,
                    favs = favItems,
                    sort = sort,
                    anchor = sortAnchor,
                    editing = editing,
                    onEditing = { editing = it },
                    located = located,
                    recents = recents,
                    catalog = catalog,
                    store = store,
                    favorites = favorites,
                    recentStore = recentStore,
                    open = openers,
                    modifier = Modifier.weight(1f),
                )
            } else {
                HomeAroundList(state = state, extras = extras, onOpen = openVehicle, modifier = Modifier.weight(1f))
            }
        }

        if (!panelMode) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { topBarBottomPx = (it.positionInRoot().y + it.size.height).toInt() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HomeSearchField(onOpenSearch, flat = false, modifier = Modifier.weight(1f))
                    HomeSettingsButton(onOpenSettings, flat = false)
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (backText != null) HomeBackChip(backText, ::backToMe, flat = false)
                    Spacer(Modifier.weight(1f))
                    HomeLocateButton(locateUi, ::onLocateClick, flat = false)
                }
            }
        }
    }
}
