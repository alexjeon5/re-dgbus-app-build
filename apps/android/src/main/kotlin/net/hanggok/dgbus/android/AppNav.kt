package net.hanggok.dgbus.android

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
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
import net.hanggok.dgbus.store.FavoritesStore
import net.hanggok.dgbus.android.nav.Dest
import net.hanggok.dgbus.android.nav.NavViewModel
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg),
    ) {
        when {
            connection is ConnectionState.UpdateRequired -> {
                UpdateRequiredScreen()
            }
            authState is AuthState.NeedsLogin || authState is AuthState.Expired -> {
                LoginScreen(
                    auth = dgbus.auth,
                    state = authState,
                    onDone = {},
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
    }
}

@Composable
private fun MainAppShell(dgbus: Dgbus) {
    val factory = remember(dgbus) { NavViewModel.factory(dgbus) }
    val vm: NavViewModel = viewModel(factory = factory)
    val navState by vm.nav.collectAsStateWithLifecycle()

    BackHandler(enabled = !navState.isHome) {
        vm.pop()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val panes = navState.panes(maxWidth.value)
        if (panes.size == 2) {
            val isHomeLeft = panes[0] is Pane.Home
            TwoPaneSplit(
                leftWeight = if (isHomeLeft) 0.4f else 0.5f,
                rightWeight = if (isHomeLeft) 0.6f else 0.5f,
                leftPane = {
                    PaneContent(
                        pane = panes[0],
                        dgbus = dgbus,
                        vm = vm,
                        isTwoPane = true,
                    )
                },
                rightPane = {
                    PaneContent(
                        pane = panes[1],
                        dgbus = dgbus,
                        vm = vm,
                        isTwoPane = true,
                    )
                },
            )
        } else {
            Crossfade(
                targetState = panes[0],
                label = "singlePane",
                modifier = Modifier.fillMaxSize(),
            ) { pane ->
                PaneContent(
                    pane = pane,
                    dgbus = dgbus,
                    vm = vm,
                    isTwoPane = false,
                )
            }
        }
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
                HomeDestination(
                    vm = vm,
                    favorites = dgbus.favorites,
                    onOpenRoute = { routeId, routeNo -> vm.push(Dest.Route(routeId, routeNo)) },
                    onOpenStop = { bsId -> vm.push(Dest.Stop(bsId)) },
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
                            onOpenRoute = { routeId, routeNo -> vm.push(Dest.Route(routeId, routeNo)) },
                            onBack = onBack,
                        )
                    }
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
                        )
                    }
                    Dest.Settings -> {
                        SettingsScreen(
                            settings = dgbus.settings,
                            auth = dgbus.auth,
                            onBack = onBack,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeDestination(
    vm: NavViewModel,
    favorites: FavoritesStore,
    onOpenRoute: (String, String?) -> Unit,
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
    )
}

@Composable
private fun StopDestination(
    vm: NavViewModel,
    bsId: String,
    favorites: FavoritesStore,
    onOpenRoute: (String, String?) -> Unit,
    onBack: (() -> Unit)?,
) {
    val stopStore = remember(vm, bsId) { vm.stopStore(bsId) }
    LifecycleStartEffect(vm, bsId) {
        vm.acquireStop(bsId)
        onStopOrDispose {
            vm.releaseStop(bsId)
        }
    }
    StopScreen(
        store = stopStore,
        favorites = favorites,
        onOpenRoute = onOpenRoute,
        onBack = onBack,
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
                .clickable(role = Role.Button, onClick = onRetry)
                .padding(horizontal = 14.dp, vertical = 7.dp),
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
private fun UpdateRequiredScreen() {
    val colors = Dg.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "앱을 업데이트해주세요",
            color = colors.fg,
            fontSize = 16.sp,
            fontWeight = DgTokens.Type.strongWeight,
        )
    }
}
