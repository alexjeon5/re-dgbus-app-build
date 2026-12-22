package net.hanggok.dgbus.android

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import net.hanggok.dgbus.android.ui.SolidSheet
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import net.hanggok.dgbus.auth.AuthState
import net.hanggok.dgbus.ConnectionState
import net.hanggok.dgbus.Dgbus
import net.hanggok.dgbus.ServerId
import net.hanggok.dgbus.android.update.UpdateScreen
import net.hanggok.dgbus.store.FavoritesStore
import net.hanggok.dgbus.android.nav.DeepLinkInbox
import net.hanggok.dgbus.android.nav.Dest
import net.hanggok.dgbus.android.nav.LocalDgbus
import net.hanggok.dgbus.android.nav.oneShotLocation
import net.hanggok.dgbus.android.nav.stopRouteContext
import net.hanggok.dgbus.android.ui.LocalNoticeActions
import net.hanggok.dgbus.android.ui.NoticeActions
import net.hanggok.dgbus.android.ui.NoticeHost
import net.hanggok.dgbus.android.nav.ModalOverlay
import net.hanggok.dgbus.android.nav.NavViewModel
import net.hanggok.dgbus.android.nav.recentRouteOf
import net.hanggok.dgbus.android.nav.recentStopOf
import net.hanggok.dgbus.android.nav.recentUnlessNewest
import net.hanggok.dgbus.android.nav.Pane
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.EmptyHint
import net.hanggok.dgbus.android.ui.GlassPanel

@Composable
fun AppRoot(dgbus: Dgbus) {
    val connection by dgbus.connection.collectAsStateWithLifecycle()
    val authState by dgbus.auth.state.collectAsStateWithLifecycle()
    val colors = Dg.colors
    val noticeActions = remember { NoticeActions() }
    val app = LocalContext.current.applicationContext as DgbusApp
    val update = dgbus.updates?.prompt?.collectAsStateWithLifecycle()?.value

    CompositionLocalProvider(LocalDgbus provides dgbus, LocalNoticeActions provides noticeActions) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg),
    ) {
        when {
            connection is ConnectionState.UpdateRequired -> {
                UpdateRequiredScreen(onUpdate = dgbus.updates?.takeIf { it.enabled }?.let { u -> { u.checkNow() } })
            }
            authState is AuthState.NeedsLogin || authState is AuthState.Expired -> {
                LoginScreen(
                    login = app.login,
                    state = authState,
                    onUseTestServer = { dgbus.servers.select(ServerId.Test) },
                )
            }
            else -> {
                MainAppShell(dgbus = dgbus)
            }
        }

        AnimatedVisibility(
            visible = connection is ConnectionState.Offline,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp, start = 16.dp, end = 16.dp),
        ) {
            ReconnectBanner(onRetry = { dgbus.retryNow() })
        }

        if (update != null) {
            UpdateScreen(update = update, installer = app.updateInstaller, onLater = { dgbus.updates?.later() })
        }
    }
    }
}

@Composable
private fun MainAppShell(dgbus: Dgbus) {
    val factory = remember(dgbus) { NavViewModel.factory(dgbus) }
    val vm: NavViewModel = viewModel(factory = factory)
    val navState by vm.nav.collectAsStateWithLifecycle()
    val noticeActions = LocalNoticeActions.current
    val context = LocalContext.current

    // Predictive back: the screen slides right following the gesture; commit pops, cancel springs back.
    val backProgress = remember { Animatable(0f) }
    val backScope = rememberCoroutineScope()
    PredictiveBackHandler(enabled = !navState.isHome) { events ->
        try {
            events.collect { backProgress.snapTo(it.progress) }
            backProgress.animateTo(1f, tween(durationMillis = 120))
            vm.pop()
            backProgress.snapTo(0f)
        } catch (e: CancellationException) {
            // The handler's coroutine is cancelled here, so suspending calls would throw: spring back on another scope.
            backScope.launch { backProgress.animateTo(0f, spring(dampingRatio = 1f, stiffness = 322f)) }
            throw e
        }
    }
    val backShift = Modifier.graphicsLayer { translationX = backProgress.value * size.width }

    val scene = remember { MapScene() }
    val density = LocalDensity.current

    // dgbus://route/<id|no> and dgbus://stop/<bsId>: open once, whether the app was cold-started or already running.
    val pendingLink by DeepLinkInbox.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingLink) {
        pendingLink?.let { link ->
            vm.openDeepLink(link)
            DeepLinkInbox.consume(link)
        }
    }

    // First launch: centre the map on the GPS fix, else the IP lookup, unless a screen already moved the camera.
    val startPos by vm.startPos.collectAsStateWithLifecycle()
    LaunchedEffect(vm) {
        val gps = oneShotLocation(context)
        vm.resolveStartPosition(gps?.first, gps?.second)
    }
    LaunchedEffect(startPos) {
        val p = startPos ?: return@LaunchedEffect
        if (scene.recenterRequest == 0 && vm.mapFocus.value == null) {
            scene.focus(p.lat, p.lng, minZoom = startZoomOf(p.source))
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val panes = navState.panes(maxWidth.value)
        val tier = layoutTier(maxWidth.value)
        val twoPane = tier == LayoutTier.TwoPane
        val widths = twoPaneWidths(secondPaneEmpty = panes.getOrNull(1) is Pane.Empty)
        val coveredDp = when (tier) {
            LayoutTier.TwoPane -> widths.coveredDp
            LayoutTier.TabletPanel -> tabletPanelCoveredDp()
            LayoutTier.Phone -> 0.dp
        }
        val coveredPx = with(density) { coveredDp.roundToPx() }
        SideEffect { scene.panelLeftPx = coveredPx }

        CompositionLocalProvider(LocalMapScene provides scene) {
            SharedMap(scene, catalog = dgbus.stopCatalog())
            if (twoPane) {
                CompositionLocalProvider(LocalPanelMode provides true) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .width(widths.first)
                                .fillMaxHeight()
                                .background(Dg.colors.bg),
                        ) {
                            PaneContent(pane = panes[0], dgbus = dgbus, vm = vm, isTwoPane = true)
                        }
                        Box(modifier = Modifier.fillMaxHeight().width(1.dp).background(Dg.colors.line))
                        if (panes[1] !is Pane.Empty) {
                            Box(
                                modifier = Modifier
                                    .width(widths.second)
                                    .fillMaxHeight()
                                    .background(Dg.colors.bg),
                            ) {
                                PaneContent(pane = panes[1], dgbus = dgbus, vm = vm, isTwoPane = true)
                            }
                            Box(modifier = Modifier.fillMaxHeight().width(1.dp).background(Dg.colors.line))
                        }
                    }
                }
            } else if (tier == LayoutTier.TabletPanel) {
                // One floating panel; screens stack in it like on the phone, search and settings included.
                CompositionLocalProvider(LocalPanelMode provides true) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.systemBars)
                            .padding(TABLET_PANEL_MARGIN),
                    ) {
                        SolidSheet(
                            modifier = Modifier
                                .width(TABLET_PANEL_WIDTH)
                                .fillMaxHeight(),
                            shape = RoundedCornerShape(DgTokens.Radius.panel),
                        ) {
                            Crossfade(targetState = panes[0], label = "tabletPanel", modifier = Modifier.fillMaxSize().then(backShift)) { pane ->
                                PaneContent(pane = pane, dgbus = dgbus, vm = vm, isTwoPane = false)
                            }
                        }
                    }
                }
            } else {
                // Search and settings are a sheet over the home screen and its map, not a screen of their own.
                val phone = navState.phoneScene()
                val modal = phone.overlay
                Crossfade(
                    targetState = phone.base,
                    label = "singlePane",
                    modifier = Modifier.fillMaxSize().then(if (modal == null) backShift else Modifier),
                ) { pane ->
                    PaneContent(pane = pane, dgbus = dgbus, vm = vm, isTwoPane = false)
                }
                if (modal != null) {
                    key(modal) {
                        ModalOverlay(onDismiss = { vm.pop() }) {
                            ModalContent(dest = modal, dgbus = dgbus, vm = vm, onBack = { vm.pop() }, overlay = true)
                        }
                    }
                }
            }
        }

        NoticeHost(
            notices = dgbus.notices(),
            leftInsetDp = coveredDp,
            onAction = { key, action ->
                // A screen owning the state behind the notice answers; otherwise the notice is just dismissed.
                if (!noticeActions.dispatch(key, action)) dgbus.notices().clear(key)
            },
        )
    }
}

@Composable
private fun PaneContent(
    pane: Pane,
    dgbus: Dgbus,
    vm: NavViewModel,
    isTwoPane: Boolean,
) {
    key(pane) {
        when (pane) {
            Pane.Home -> {
                // What home opens (cards, buses, favourites, a tapped or picked stop on the map) becomes a recent
                // unless the list that knew more (alias, route type) just pushed it.
                val recents = remember(dgbus) { dgbus.recents() }
                val catalog = remember(dgbus) { dgbus.stopCatalog() }
                val pushRoute = { routeId: String, routeNo: String? ->
                    recentUnlessNewest(recents.items.value, recentRouteOf(routeNo, routeId))?.let(recents::push)
                }
                HomeDestination(
                    vm = vm,
                    favorites = dgbus.favorites,
                    onOpenRoute = { routeId, routeNo ->
                        pushRoute(routeId, routeNo)
                        vm.push(Dest.Route(routeId, routeNo))
                    },
                    onOpenVehicleRoute = { routeId, routeNo, vehicleId ->
                        pushRoute(routeId, routeNo)
                        vm.push(Dest.Route(routeId, routeNo, followVehicleId = vehicleId))
                    },
                    onOpenRouteAtStop = { routeId, routeNo, bsId, moveDir ->
                        pushRoute(routeId, routeNo)
                        vm.openRouteAtStop(routeId, routeNo, bsId, moveDir, catalog.entries.value.firstOrNull { it.bsId == bsId })
                    },
                    onOpenStop = { bsId ->
                        val name = catalog.entries.value.firstOrNull { it.bsId == bsId }?.name
                        recentUnlessNewest(recents.items.value, recentStopOf(bsId, name))?.let(recents::push)
                        vm.push(Dest.Stop(bsId))
                    },
                    onOpenSearch = { vm.push(Dest.Search) },
                    onOpenSettings = { vm.push(Dest.Settings) },
                )
            }
            Pane.Empty -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Dg.colors.bg),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyHint("노선 또는 정류장 선택")
                }
            }
            is Pane.Detail -> {
                val onBack: () -> Unit = if (isTwoPane) {
                    { vm.remove(pane.dest) }
                } else {
                    { vm.pop() }
                }
                when (val dest = pane.dest) {
                    is Dest.Route -> {
                        RouteDestination(
                            vm = vm,
                            routeId = dest.id,
                            routeNo = dest.routeNo,
                            onOpenStop = { bsId -> vm.push(Dest.Stop(bsId)) },
                            onBack = onBack,
                        )
                    }
                    is Dest.Stop -> {
                        StopDestination(
                            vm = vm,
                            bsId = dest.id,
                            favorites = dgbus.favorites,
                            onOpenRoute = { routeId, routeNo, moveDir ->
                                vm.openRouteAtStop(routeId, routeNo, dest.id, moveDir, dgbus.stopCatalog().entries.value.firstOrNull { it.bsId == dest.id })
                            },
                            onBack = onBack,
                        )
                    }
                    Dest.Search, Dest.Settings -> {
                        ModalContent(dest = dest, dgbus = dgbus, vm = vm, onBack = onBack, overlay = false)
                    }
                }
            }
        }
    }
}

/** Search or settings: in a sheet over the map ([overlay]) on a phone, a panel of its own on a tablet. */
@Composable
private fun ModalContent(dest: Dest, dgbus: Dgbus, vm: NavViewModel, onBack: () -> Unit, overlay: Boolean) {
    when (dest) {
        Dest.Search -> {
            val searchStore = remember(vm) { vm.searchStore() }
            SearchScreen(
                store = searchStore,
                onOpenRoute = { routeId, routeNo -> vm.push(Dest.Route(routeId, routeNo)) },
                onOpenStop = { bsId, lat, lng ->
                    if (lat != null && lng != null) {
                        vm.focusMap(lat, lng)
                    }
                    vm.push(Dest.Stop(bsId))
                },
                onBack = onBack,
                overlay = overlay,
            )
        }
        Dest.Settings -> {
            SettingsScreen(
                settings = dgbus.settings,
                auth = dgbus.auth,
                servers = dgbus.servers,
                updates = dgbus.updates,
                onBack = onBack,
                overlay = overlay,
            )
        }
        else -> Unit
    }
}

@Composable
private fun HomeDestination(
    vm: NavViewModel,
    favorites: FavoritesStore,
    onOpenRoute: (String, String?) -> Unit,
    onOpenVehicleRoute: (String, String?, String) -> Unit,
    onOpenRouteAtStop: (String, String?, String, String?) -> Unit,
    onOpenStop: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val homeStore = remember(vm) { vm.homeStore() }
    val mapFocus by vm.mapFocus.collectAsStateWithLifecycle()
    LifecycleStartEffect(vm) {
        vm.acquireHome()
        onStopOrDispose {
            vm.releaseHome()
        }
    }
    HomeScreen(
        store = homeStore,
        favorites = favorites,
        onOpenRoute = onOpenRoute,
        onOpenVehicleRoute = onOpenVehicleRoute,
        onOpenRouteAtStop = onOpenRouteAtStop,
        onOpenStop = onOpenStop,
        onOpenSearch = onOpenSearch,
        onOpenSettings = onOpenSettings,
        mapFocus = mapFocus,
        onClearMapFocus = { vm.clearMapFocus() },
    )
}

@Composable
private fun RouteDestination(
    vm: NavViewModel,
    routeId: String,
    routeNo: String?,
    onOpenStop: (String) -> Unit,
    onBack: (() -> Unit)?,
) {
    val routeStore = remember(vm, routeId) { vm.routeStore(routeId, routeNo) }
    val focus by vm.routeFocus.collectAsStateWithLifecycle()
    val follow by vm.routeFollow.collectAsStateWithLifecycle()
    LifecycleStartEffect(vm, routeId) {
        vm.acquireRoute(routeId, routeNo)
        onStopOrDispose {
            vm.releaseRoute(routeId)
        }
    }
    RouteScreen(
        store = routeStore,
        onOpenStop = onOpenStop,
        onBack = onBack,
        holdStore = {
            vm.acquireRoute(routeId, routeNo)
            val release: () -> Unit = { vm.releaseRoute(routeId) }
            release
        },
        focusStop = focus?.takeIf { it.routeId == routeId },
        onFocusConsumed = { focus?.let { vm.clearRouteFocus(it.seq) } },
        followRequest = follow?.takeIf { it.routeId == routeId },
        onFollowConsumed = { seq -> vm.clearRouteFollow(seq) },
    )
}

@Composable
private fun StopDestination(
    vm: NavViewModel,
    bsId: String,
    favorites: FavoritesStore,
    onOpenRoute: (String, String?, String?) -> Unit,
    onBack: (() -> Unit)?,
) {
    val stopStore = remember(vm, bsId) { vm.stopStore(bsId) }
    LifecycleStartEffect(vm, bsId) {
        vm.acquireStop(bsId)
        onStopOrDispose {
            vm.releaseStop(bsId)
        }
    }
    // The route screen this stop was opened from gives it the "current route" block; its store stays live meanwhile.
    val navState by vm.nav.collectAsStateWithLifecycle()
    val routeDest = remember(navState.stack, bsId) { stopRouteContext(navState.stack, bsId) }
    val routeStore = remember(vm, routeDest?.id) { routeDest?.let { vm.routeStore(it.id, it.routeNo) } }
    LifecycleStartEffect(vm, routeDest?.id) {
        routeDest?.let { vm.acquireRoute(it.id, it.routeNo) }
        onStopOrDispose {
            routeDest?.let { vm.releaseRoute(it.id) }
        }
    }
    DisposableEffect(stopStore, routeStore) {
        stopStore.setRouteContext(routeStore)
        onDispose { stopStore.setRouteContext(null) }
    }
    StopScreen(
        store = stopStore,
        favorites = favorites,
        onOpenRoute = onOpenRoute,
        onBack = onBack,
        onFollowBus = if (routeDest == null || routeStore == null) null else { vehicleId ->
            vm.popTo(routeDest)
            routeStore.follow(vehicleId)
        },
        onReverseDir = if (routeDest == null || routeStore == null) null else { dir ->
            vm.popTo(routeDest)
            routeStore.setDir(dir)
            val s = stopStore.state.value
            vm.focusRouteStop(routeDest.id, bsId, s.lat, s.lng)
        },
    )
}

@Composable
private fun ReconnectBanner(onRetry: () -> Unit) {
    val colors = Dg.colors
    GlassPanel(
        modifier = Modifier,
        shape = RoundedCornerShape(DgTokens.Radius.pill),
        strong = true,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = DgTokens.Size.touch)
                .dgClickable(role = Role.Button, onClick = onRetry)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(colors.warn),
            )
            Text(
                text = "연결 끊김, 다시 연결하는 중",
                color = colors.fg,
                fontSize = DgTokens.Type.chipSize,
                fontWeight = DgTokens.Type.strongWeight,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun UpdateRequiredScreen(onUpdate: (suspend () -> Unit)?) {
    val colors = Dg.colors
    val scope = rememberCoroutineScope()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "앱을 업데이트해주세요",
            modifier = if (onUpdate == null) Modifier else Modifier
                .dgClickable(role = Role.Button) { scope.launch { onUpdate() } }
                .padding(16.dp),
            color = if (onUpdate == null) colors.fg else colors.accent,
            fontSize = 16.sp,
            fontWeight = DgTokens.Type.strongWeight,
        )
    }
}
