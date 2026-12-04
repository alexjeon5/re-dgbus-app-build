package net.hanggok.dgbus.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.hanggok.dgbus.FavKind
import net.hanggok.dgbus.Favorite
import net.hanggok.dgbus.FavoritesStore
import net.hanggok.dgbus.StopStore
import net.hanggok.dgbus.StopSummary
import net.hanggok.dgbus.StopUiState
import net.hanggok.dgbus.android.ui.ArrivalLine
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.EmptyHint
import net.hanggok.dgbus.android.ui.GlassPanel
import net.hanggok.dgbus.android.ui.IconButtonGlass

internal fun stopMapData(state: StopUiState): Pair<LatLngD?, List<StopSummary>> {
    val hasCoords = state.lat.isFinite() && state.lng.isFinite() &&
        (state.lat != 0.0 || state.lng != 0.0)
    if (!hasCoords) return null to emptyList()
    val center = LatLngD(state.lat, state.lng)
    val stops = if (state.bsId.isNotBlank()) {
        listOf(
            StopSummary(
                bsId = state.bsId,
                name = state.name.ifBlank { state.bsId },
                lat = state.lat,
                lng = state.lng,
                distanceM = null,
                sub = null,
            ),
        )
    } else {
        emptyList()
    }
    return center to stops
}

@Composable
fun StopScreen(
    store: StopStore,
    favorites: FavoritesStore,
    onOpenRoute: (String) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val state by store.state.collectAsStateWithLifecycle()
    val favItems by favorites.items.collectAsStateWithLifecycle()
    val colors = Dg.colors

    val existingFav = remember(favItems, state.bsId) {
        favItems.firstOrNull {
            it.kind == FavKind.Stop &&
                (it.bsId == state.bsId || it.id == state.bsId || it.id == "stop:${state.bsId}")
        }
    }
    val isFavorited = if (state.bsId.isNotBlank()) {
        existingFav != null
    } else {
        state.favorited
    }

    val (mapCenter, mapStops) = remember(state.bsId, state.name, state.lat, state.lng) {
        stopMapData(state)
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
                Text(
                    text = state.name.ifBlank { state.bsId },
                    modifier = Modifier.weight(1f),
                    color = colors.fg,
                    fontSize = 18.sp,
                    fontWeight = DgTokens.Type.strongWeight,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButtonGlass(
                    icon = if (isFavorited) DgIcons.StarFilled else DgIcons.Star,
                    onClick = {
                        if (existingFav != null) {
                            favorites.remove(existingFav.id)
                        } else if (state.bsId.isNotBlank()) {
                            favorites.add(
                                Favorite(
                                    id = "stop:${state.bsId}",
                                    kind = FavKind.Stop,
                                    title = state.name.ifBlank { state.bsId },
                                    subtitle = state.bsId,
                                    bsId = state.bsId,
                                    routeId = null,
                                ),
                            )
                        }
                    },
                    contentDescription = if (isFavorited) "즐겨찾기 해제" else "즐겨찾기",
                    tint = if (isFavorited) colors.warn else colors.fg,
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .height(200.dp)
                .clip(mapShape)
                .border(0.5.dp, colors.line, mapShape),
        ) {
            NaverMapView(
                modifier = Modifier.fillMaxSize(),
                center = mapCenter,
                stops = mapStops,
                selectedBsId = state.bsId.takeIf { it.isNotBlank() },
            )
        }

        when {
            state.loading && state.arrivals.isEmpty() -> {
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
            state.arrivals.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    EmptyHint("도착 예정 버스 없음")
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 4.dp,
                        bottom = navBottom + 16.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(
                        items = state.arrivals,
                        key = { idx, row -> "${row.routeId}_${row.dirLabel.orEmpty()}_$idx" },
                    ) { _, row ->
                        GlassPanel(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(DgTokens.Radius.block),
                        ) {
                            ArrivalLine(
                                row = row,
                                onClick = { onOpenRoute(row.routeId) },
                            )
                        }
                    }
                }
            }
        }
    }
}
