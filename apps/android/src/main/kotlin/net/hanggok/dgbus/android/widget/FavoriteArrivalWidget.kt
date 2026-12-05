package net.hanggok.dgbus.android.widget

import android.content.Context
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.material3.ColorProviders
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider as FixedColorProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.DgbusApp
import net.hanggok.dgbus.android.MainActivity
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.FavoriteIds
import net.hanggok.dgbus.auth.AuthState
import net.hanggok.dgbus.store.ArrivalUi
import net.hanggok.dgbus.store.Favorite
import net.hanggok.dgbus.store.FavoriteKind

private const val FAVORITES_HYDRATION_TIMEOUT_MS = 2_000L
private const val STOP_LOAD_TIMEOUT_MS = 8_000L

internal enum class WidgetKind {
    Login,
    NoFavorites,
    Arrivals,
    Loading,
}

internal fun widgetContentKind(
    authIsLoginState: Boolean,
    favoritesCount: Int,
    loaded: Boolean,
): WidgetKind = when {
    authIsLoginState -> WidgetKind.Login
    !loaded -> WidgetKind.Loading
    favoritesCount <= 0 -> WidgetKind.NoFavorites
    else -> WidgetKind.Arrivals
}

internal fun isLoginRequired(authState: AuthState): Boolean =
    authState is AuthState.NeedsLogin || authState is AuthState.Expired

internal fun badgeTextIsDark(region: Region): Boolean = when (region) {
    Region.Gyeongsan, Region.Yeongcheon -> true
    Region.Daegu, Region.Unknown -> false
}

/** One widget row, already reduced to what the widget shows. */
internal data class WidgetArrival(
    val routeLabel: String,
    val etaText: String,
    val stopsLeftText: String,
    val region: Region,
    val express: Boolean,
    val lowFloor: Boolean,
    val estimated: Boolean,
    val serviceEnded: Boolean,
)

internal fun ArrivalUi.toWidgetArrival() = WidgetArrival(
    routeLabel = routeLabel,
    etaText = etaText,
    stopsLeftText = stopsLeftText,
    region = region,
    express = express,
    lowFloor = lowFloor == true,
    estimated = estimated,
    serviceEnded = serviceEnded,
)

/** An estimated arrival is marked with a leading "~" so it never reads as an official value. */
internal fun widgetEtaText(a: WidgetArrival): String =
    if (a.estimated && !a.serviceEnded) "~" + a.etaText else a.etaText

/** Running buses first (stable order kept), ended services last, at most [max] rows. */
internal fun pickWidgetArrivals(arrivals: List<ArrivalUi>, max: Int): List<WidgetArrival> =
    arrivals.map { it.toWidgetArrival() }
        .sortedBy { it.serviceEnded }
        .take(max)

internal suspend fun awaitHydratedFavorites(
    favoritesFlow: Flow<List<Favorite>>,
    currentValue: () -> List<Favorite>,
    timeoutMs: Long = FAVORITES_HYDRATION_TIMEOUT_MS,
): List<Favorite> = withTimeoutOrNull(timeoutMs) {
    favoritesFlow.first { it.isNotEmpty() }
} ?: currentValue()

private data class WidgetStopEntry(
    val bsId: String,
    val name: String,
    val arrivals: List<WidgetArrival>,
)

private data class WidgetSnapshot(
    val kind: WidgetKind,
    val entries: List<WidgetStopEntry>,
)

private val WidgetLightColors = lightColorScheme(
    primary = DgTokens.light.accent,
    onPrimary = DgTokens.light.onAccent,
    surface = DgTokens.light.bg,
    onSurface = DgTokens.light.fg,
    surfaceVariant = DgTokens.light.bg2,
    onSurfaceVariant = DgTokens.light.muted,
    outline = DgTokens.light.line,
    outlineVariant = DgTokens.light.line,
    error = DgTokens.light.err,
)

private val WidgetDarkColors = darkColorScheme(
    primary = DgTokens.dark.accent,
    onPrimary = DgTokens.dark.onAccent,
    surface = DgTokens.dark.bg,
    onSurface = DgTokens.dark.fg,
    surfaceVariant = DgTokens.dark.bg2,
    onSurfaceVariant = DgTokens.dark.muted,
    outline = DgTokens.dark.line,
    outlineVariant = DgTokens.dark.line,
    error = DgTokens.dark.err,
)

private val WidgetColorProviders = ColorProviders(
    light = WidgetLightColors,
    dark = WidgetDarkColors,
)

private val SignColor = ColorProvider(day = DgTokens.light.sign, night = DgTokens.dark.sign)
private val ExpColor = ColorProvider(day = DgTokens.light.exp, night = DgTokens.dark.exp)
private val GsColor = FixedColorProvider(DgTokens.light.gs)
private val YcColor = FixedColorProvider(DgTokens.light.yc)
private val SignFgLight = FixedColorProvider(DgTokens.light.signFg)
private val SignFgDark = FixedColorProvider(DgTokens.light.fg)

private fun badgeColorFor(region: Region, express: Boolean) = when {
    express -> ExpColor
    region == Region.Gyeongsan -> GsColor
    region == Region.Yeongcheon -> YcColor
    else -> SignColor
}

private fun badgeTextColorFor(region: Region, express: Boolean) =
    if (!express && badgeTextIsDark(region)) SignFgDark else SignFgLight

class FavoriteArrivalWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = loadWidgetSnapshot(context)
        provideContent {
            GlanceTheme(colors = WidgetColorProviders) {
                FavoriteArrivalContent(
                    kind = snapshot.kind,
                    entries = snapshot.entries,
                )
            }
        }
    }

    private suspend fun loadWidgetSnapshot(context: Context): WidgetSnapshot {
        val app = context.applicationContext as? DgbusApp
            ?: return WidgetSnapshot(
                kind = widgetContentKind(authIsLoginState = false, favoritesCount = 0, loaded = true),
                entries = emptyList(),
            )
        val dgbus = app.dgbus
        if (isLoginRequired(dgbus.auth.state.value)) {
            return WidgetSnapshot(
                kind = widgetContentKind(authIsLoginState = true, favoritesCount = 0, loaded = true),
                entries = emptyList(),
            )
        }

        val allFavorites = awaitHydratedFavorites(
            favoritesFlow = dgbus.favorites.items,
            currentValue = { dgbus.favorites.items.value },
        )
        val favoriteStops = allFavorites
            .filter { it.kind == FavoriteKind.Stop && !FavoriteIds.bsIdOf(it).isNullOrBlank() }
            .take(3)

        val kind = widgetContentKind(
            authIsLoginState = isLoginRequired(dgbus.auth.state.value),
            favoritesCount = favoriteStops.size,
            loaded = true,
        )
        if (kind != WidgetKind.Arrivals) {
            return WidgetSnapshot(kind = kind, entries = emptyList())
        }

        val maxArrivalsPerStop = if (favoriteStops.size <= 2) 2 else 1
        val entries = coroutineScope {
            favoriteStops.map { fav ->
                async {
                    val bsId = FavoriteIds.bsIdOf(fav)!!
                    val store = dgbus.stopStore(bsId)
                    val snapshot = try {
                        store.start()
                        withTimeoutOrNull(STOP_LOAD_TIMEOUT_MS) {
                            store.state.first { it.loaded }
                        } ?: store.state.value
                    } finally {
                        store.stop()
                    }
                    WidgetStopEntry(
                        bsId = bsId,
                        name = snapshot.name?.takeIf { it.isNotBlank() } ?: fav.title,
                        arrivals = pickWidgetArrivals(snapshot.arrivals, maxArrivalsPerStop),
                    )
                }
            }.awaitAll()
        }

        val finalKind = widgetContentKind(
            authIsLoginState = isLoginRequired(dgbus.auth.state.value),
            favoritesCount = entries.size,
            loaded = true,
        )
        return WidgetSnapshot(
            kind = finalKind,
            entries = if (finalKind == WidgetKind.Arrivals) entries else emptyList(),
        )
    }
}

@Composable
private fun FavoriteArrivalContent(
    kind: WidgetKind,
    entries: List<WidgetStopEntry>,
) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(GlanceTheme.colors.surface)
            .cornerRadius(16.dp)
            .padding(12.dp)
            .clickable(actionStartActivity<MainActivity>()),
    ) {
        when (kind) {
            WidgetKind.Login -> CenteredWidgetMessage("로그인 필요")
            WidgetKind.Loading -> CenteredWidgetMessage("불러오는 중")
            WidgetKind.NoFavorites -> CenteredWidgetMessage("즐겨찾기 정류장 없음")
            WidgetKind.Arrivals -> {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) {
                        Spacer(modifier = GlanceModifier.height(6.dp))
                        Box(
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(GlanceTheme.colors.outline),
                        ) {}
                        Spacer(modifier = GlanceModifier.height(6.dp))
                    }
                    StopSnapshotBlock(entry = entry)
                }
            }
        }
    }
}

@Composable
private fun CenteredWidgetMessage(message: String) {
    Box(
        modifier = GlanceModifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            maxLines = 1,
            style = TextStyle(
                color = GlanceTheme.colors.onSurfaceVariant,
                fontSize = 13.sp,
            ),
        )
    }
}

@Composable
private fun StopSnapshotBlock(entry: WidgetStopEntry) {
    Column(modifier = GlanceModifier.fillMaxWidth()) {
        Text(
            text = entry.name,
            maxLines = 1,
            style = TextStyle(
                color = GlanceTheme.colors.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            ),
        )
        Spacer(modifier = GlanceModifier.height(4.dp))
        if (entry.arrivals.isEmpty()) {
            Text(
                text = "도착 예정 없음",
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp,
                ),
            )
        } else {
            entry.arrivals.forEachIndexed { i, row ->
                if (i > 0) Spacer(modifier = GlanceModifier.height(3.dp))
                ArrivalSnapshotRow(row = row)
            }
        }
    }
}

@Composable
private fun ArrivalSnapshotRow(row: WidgetArrival) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = GlanceModifier
                .background(badgeColorFor(row.region, row.express))
                .cornerRadius(6.dp)
                .padding(horizontal = 6.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = row.routeLabel,
                maxLines = 1,
                style = TextStyle(
                    color = badgeTextColorFor(row.region, row.express),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
            )
        }
        Spacer(modifier = GlanceModifier.width(8.dp))
        Text(
            text = widgetEtaText(row),
            maxLines = 1,
            style = TextStyle(
                color = if (row.estimated || row.serviceEnded) {
                    GlanceTheme.colors.onSurfaceVariant
                } else {
                    GlanceTheme.colors.onSurface
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            ),
        )
        val stopsLeft = row.stopsLeftText
        if (stopsLeft.isNotBlank()) {
            Spacer(modifier = GlanceModifier.width(6.dp))
            Text(
                text = stopsLeft,
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp,
                ),
            )
        }
        if (row.lowFloor) {
            Spacer(modifier = GlanceModifier.width(6.dp))
            Box(
                modifier = GlanceModifier
                    .background(GlanceTheme.colors.outline)
                    .cornerRadius(4.dp)
                    .padding(1.dp),
            ) {
                Box(
                    modifier = GlanceModifier
                        .background(GlanceTheme.colors.surface)
                        .cornerRadius(3.dp)
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "저상",
                        maxLines = 1,
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                }
            }
        }
    }
}
