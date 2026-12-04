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
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.store.Favorite
import net.hanggok.dgbus.store.FavoriteKind
import net.hanggok.dgbus.store.FavoritesStore
import net.hanggok.dgbus.store.StopStore
import net.hanggok.dgbus.store.StopUiState
import net.hanggok.dgbus.android.ui.ArrivalLine
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.EmptyHint
import net.hanggok.dgbus.android.ui.FavoriteIds
import net.hanggok.dgbus.android.ui.GlassPanel
import net.hanggok.dgbus.android.ui.IconButtonGlass

internal fun stopMapPoint(state: StopUiState): Pair<LatLngD, MapStop>? {
    val lat = state.lat ?: return null
    val lng = state.lng ?: return null
    val label = state.name?.takeIf { it.isNotBlank() } ?: state.bsId
    return LatLngD(lat, lng) to MapStop(
        bsId = state.bsId,
        name = label,
        lat = lat,
        lng = lng,
    )
}

@Composable
fun StopScreen(
    store: StopStore,
    favorites: FavoritesStore,
    onOpenRoute: (routeId: String, routeNo: String?) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val state by store.state.collectAsStateWithLifecycle()
    val favItems by favorites.items.collectAsStateWithLifecycle()
    val colors = Dg.colors

    val favId = remember(state.bsId) { FavoriteIds.stop(state.bsId) }
    val isFavorited = remember(favItems, favId) { favItems.any { it.id == favId } }
    val title = state.name?.takeIf { it.isNotBlank() } ?: state.bsId

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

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
                    text = title,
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
                        if (isFavorited) {
                            favorites.remove(favId)
                        } else if (state.bsId.isNotBlank()) {
                            favorites.add(
                                Favorite(
                                    id = favId,
                                    kind = FavoriteKind.Stop,
                                    title = title,
                                    region = Region.Unknown,
                                ),
                            )
                        }
                    },
                    contentDescription = if (isFavorited) "즐겨찾기 해제" else "즐겨찾기",
                    tint = if (isFavorited) colors.warn else colors.fg,
                )
            }
        }

        val stopPoint = remember(state.bsId, state.name, state.lat, state.lng) { stopMapPoint(state) }
        if (stopPoint != null) {
            val (center, marker) = stopPoint
            val mapShape = RoundedCornerShape(DgTokens.Radius.block)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .height(160.dp)
                    .clip(mapShape)
                    .border(0.5.dp, colors.line, mapShape),
            ) {
                NaverMapView(
                    modifier = Modifier.fillMaxSize(),
                    center = center,
                    stops = listOf(marker),
                    selectedBsId = state.bsId,
                    minimal = true,
                )
            }
        }

        when {
            !state.loaded && state.arrivals.isEmpty() && state.arrivalError == null -> {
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
                    EmptyHint(state.arrivalError ?: "도착 예정 버스 없음")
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
                        key = { idx, row -> "${row.routeId}_${row.direction.orEmpty()}_$idx" },
                    ) { _, row ->
                        GlassPanel(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(DgTokens.Radius.block),
                        ) {
                            ArrivalLine(
                                row = row,
                                onClick = row.routeId?.let { id ->
                                    { onOpenRoute(id, row.routeLabel.takeIf { it.isNotBlank() }) }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
