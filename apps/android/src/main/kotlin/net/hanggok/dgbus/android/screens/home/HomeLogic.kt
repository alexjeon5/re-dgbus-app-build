package net.hanggok.dgbus.android

import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.AroundSource
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.store.FavSort
import net.hanggok.dgbus.store.Favorite
import net.hanggok.dgbus.store.FavoriteKind
import net.hanggok.dgbus.store.RecentItem
import net.hanggok.dgbus.store.StopCardUi
import net.hanggok.dgbus.store.VehicleUi
import net.hanggok.dgbus.store.shouldResort
import net.hanggok.dgbus.store.sortStopFavs
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Pure helpers of the home screen (web home.js / locate.js / follow.js rules). No Android types,
 * so HomeLogicTest covers them on the JVM.
 */

/** Longest alias of a stop favourite. */
internal const val HOME_ALIAS_MAX = 12

/** The map is "away" from the own position beyond this distance (web `locate-btn` handler). */
internal const val HOME_AWAY_M = 60.0

/** A hub fix older than this (relative to the locate request) is stale. */
internal const val HOME_FIX_MAX_AGE_MS = 30_000L

/** The web gives up a locate request after this long. */
internal const val HOME_LOCATE_TIMEOUT_MS = 20_000L

/** Fallback scan radius around the start position before the map reported its visible area. */
internal const val HOME_START_SCAN_R = 1500.0

/** Smallest own-position move that is forwarded to the store (m). */
internal const val HOME_ME_STEP_M = 3.0

internal const val HOME_LOCATE_DENIED_TEXT = "위치 권한이 꺼져 있어요. 앱 설정에서 허용해 주세요"
internal const val HOME_LOCATE_TIMEOUT_TEXT = "위치 확인 시간이 초과됐어요. 잠시 뒤 다시 눌러 주세요"
internal const val HOME_LOCATE_UNAVAILABLE_TEXT = "현재 위치를 확인할 수 없어요"
internal const val HOME_FAV_HINT = "정류장 ☆로 즐겨찾기 추가"
internal const val HOME_NEAR_NOTE_WAITING = "가까운 정류장 확인 중"
internal const val HOME_NEAR_NOTE_NO_FIX = "내 위치를 켜서 주변 정류장 확인"
internal const val HOME_CARD_LOADING = "불러오는 중…"
internal const val HOME_CARD_EMPTY = "도착 정보 없음"
internal const val HOME_BACK_CHIP_FOLLOW = "내 위치 따라가기"
internal const val HOME_BACK_CHIP_ME = "내 주변으로"

/** Look of the locate button. */
internal enum class HomeLocateUi { Off, Busy, On, Tracking }

internal enum class HomeLocateFailure { Denied, Timeout, Unavailable }

internal fun homeLocateFailureText(f: HomeLocateFailure): String = when (f) {
    HomeLocateFailure.Denied -> HOME_LOCATE_DENIED_TEXT
    HomeLocateFailure.Timeout -> HOME_LOCATE_TIMEOUT_TEXT
    HomeLocateFailure.Unavailable -> HOME_LOCATE_UNAVAILABLE_TEXT
}

/** Web `trackingMe`: the camera follows the own position. */
internal fun homeIsTrackingMe(
    followMe: Boolean,
    located: Boolean,
    source: AroundSource,
    trackPaused: Boolean,
    routeOpen: Boolean = false,
): Boolean = followMe && located && source == AroundSource.Me && !trackPaused && !routeOpen

internal fun homeLocateUi(requested: Boolean, located: Boolean, tracking: Boolean): HomeLocateUi = when {
    !requested -> HomeLocateUi.Off
    !located -> HomeLocateUi.Busy
    tracking -> HomeLocateUi.Tracking
    else -> HomeLocateUi.On
}

/** Web `updateBackChip`: text of the chip that brings the map back to the own position, null when hidden. */
internal fun homeBackChipText(
    followMe: Boolean,
    located: Boolean,
    source: AroundSource,
    trackPaused: Boolean,
): String? = when {
    !located -> null
    followMe && trackPaused && source == AroundSource.Me -> HOME_BACK_CHIP_FOLLOW
    source == AroundSource.Map -> HOME_BACK_CHIP_ME
    else -> null
}

/** Web locate-button handler: with a position, a tap first brings the map back when it is away. */
internal fun homeIsAwayFromMe(
    centerLat: Double?,
    centerLng: Double?,
    meLat: Double,
    meLng: Double,
    trackPaused: Boolean,
    storePaused: Boolean,
): Boolean {
    if (trackPaused || storePaused) return true
    if (centerLat == null || centerLng == null) return false
    return homeDistanceM(centerLat, centerLng, meLat, meLng) > HOME_AWAY_M
}

/** A hub fix counts for this locate request when it is not older than [HOME_FIX_MAX_AGE_MS] before the request. */
internal fun homeIsFreshFix(fixAtMs: Long?, requestedAtMs: Long): Boolean =
    fixAtMs != null && fixAtMs >= requestedAtMs - HOME_FIX_MAX_AGE_MS

/** Whether a new fix is worth forwarding to the store (first fix, or moved at least [HOME_ME_STEP_M]). */
internal fun homeShouldForwardFix(prev: LatLng?, lat: Double, lng: Double): Boolean =
    prev == null || homeDistanceM(prev.lat, prev.lng, lat, lng) >= HOME_ME_STEP_M

/** Position the favourite sort uses: GPS first, else the start position; changes only after a >100 m move (web `shouldResort`). */
internal fun homeSortAnchor(prev: LatLng?, meLat: Double?, meLng: Double?, start: LatLng?): LatLng? {
    val next = if (meLat != null && meLng != null) LatLng(meLat, meLng) else start
    return if (shouldResort(prev, next)) next else prev
}

/** Stop favourites in display order; each one is paired with its card (a loading placeholder until the store published it). */
internal fun homeOrderedStopCards(
    cards: List<StopCardUi>,
    favs: List<Favorite>,
    sort: FavSort,
    anchor: LatLng?,
): List<Pair<Favorite, StopCardUi>> {
    val byId = cards.associateBy { it.favoriteId }
    val stops = favs.filter { it.kind == FavoriteKind.Stop }
    return sortStopFavs(stops, anchor?.lat, anchor?.lng, sort).map { f ->
        f to (byId[f.id] ?: StopCardUi(
            favoriteId = f.id,
            bsId = f.bsId ?: f.id,
            title = f.alias.ifEmpty { f.title },
            subtitle = if (f.routes.isEmpty()) "전체 노선" else f.routes.joinToString(" · "),
            arrivals = emptyList(),
            loading = true,
            error = null,
        ))
    }
}

/** Route numbers a favourite card can filter by: the ones the stop serves plus the current filter, numeric-aware. */
internal fun homeRouteOptions(card: StopCardUi, favorite: Favorite): List<String> =
    (card.arrivals.map { it.routeLabel } + favorite.routes)
        .filter { it.isNotBlank() }
        .distinct()
        .sortedWith(::homeCompareRouteNo)

internal fun homeCompareRouteNo(a: String, b: String): Int {
    val na = leadingNumber(a)
    val nb = leadingNumber(b)
    return when {
        na != null && nb != null && na != nb -> na.compareTo(nb)
        na != null && nb == null -> -1
        na == null && nb != null -> 1
        else -> a.compareTo(b)
    }
}

private fun leadingNumber(s: String): Int? = s.takeWhile { it.isDigit() }.toIntOrNull()

/** [current] with [routeNo] added or removed. */
internal fun homeToggledRoutes(current: List<String>, routeNo: String, checked: Boolean): List<String> =
    if (checked) (current + routeNo).distinct() else current.filterNot { it == routeNo }

internal fun homeClampAlias(raw: String): String = raw.take(HOME_ALIAS_MAX)

/** Web `editActions`: stop favourites show up/down only with the manual sort, route favourites always. */
internal fun homeShowMoveButtons(kind: FavoriteKind, sort: FavSort): Boolean = kind == FavoriteKind.Route || sort == FavSort.Custom

/** Position of [id] among the favourites of its own kind: (index, count), null when absent. */
internal fun homePeerPosition(favs: List<Favorite>, id: String): Pair<Int, Int>? {
    val me = favs.firstOrNull { it.id == id } ?: return null
    val peers = favs.filter { it.kind == me.kind }
    return peers.indexOfFirst { it.id == id } to peers.size
}

/**
 * Absolute indexes (from, to) for [FavoritesStore.move] that put favourite [id] one place up ([step] < 0) or down
 * among the favourites of its own kind (a favourite never crosses kinds); null at either end or for an unknown id.
 */
internal fun homeMoveTarget(favs: List<Favorite>, id: String, step: Int): Pair<Int, Int>? {
    val from = favs.indexOfFirst { it.id == id }
    if (from < 0 || step == 0) return null
    val dir = if (step < 0) -1 else 1
    var to = from + dir
    while (to in favs.indices && favs[to].kind != favs[from].kind) to += dir
    return if (to in favs.indices) from to to else null
}

/** One reorder decision while a favourite is dragged: [step] places to move (-1, 0, +1) and the offset that stays. */
internal data class HomeDragStep(val step: Int, val offsetPx: Float)

/**
 * The dragged row follows the finger by [offsetPx]; once it covers more than half of the neighbour in its drag
 * direction (heights [prevSizePx] above, [nextSizePx] below, null at an end) it swaps with it and the offset is
 * reduced by that neighbour's height, so the row stays under the finger.
 */
internal fun homeDragStep(offsetPx: Float, prevSizePx: Int?, nextSizePx: Int?): HomeDragStep {
    if (offsetPx > 0f && nextSizePx != null && nextSizePx > 0 && offsetPx > nextSizePx / 2f) {
        return HomeDragStep(1, offsetPx - nextSizePx)
    }
    if (offsetPx < 0f && prevSizePx != null && prevSizePx > 0 && -offsetPx > prevSizePx / 2f) {
        return HomeDragStep(-1, offsetPx + prevSizePx)
    }
    return HomeDragStep(0, offsetPx)
}

/**
 * Per-frame scroll amount (px, signed: negative scrolls towards the start) while a row is dragged: 0 while the row
 * ([itemTopPx], [itemSizePx], in the list's own coordinates) stays clear of the [edgePx] zones inside the viewport
 * [viewportStartPx]..[viewportEndPx], growing in proportion to how far it reaches into a zone, at most [maxStepPx].
 */
internal fun homeDragAutoScroll(
    itemTopPx: Float,
    itemSizePx: Int,
    viewportStartPx: Int,
    viewportEndPx: Int,
    edgePx: Float,
    maxStepPx: Float,
): Float {
    if (edgePx <= 0f || maxStepPx <= 0f) return 0f
    val up = ((viewportStartPx + edgePx) - itemTopPx) / edgePx
    val down = ((itemTopPx + itemSizePx) - (viewportEndPx - edgePx)) / edgePx
    val toStart = up.coerceIn(0f, 1f)
    val toEnd = down.coerceIn(0f, 1f)
    return (toEnd - toStart) * maxStepPx
}

/** Favourite stops with a position (own or from the catalog) for the map's star markers. */
internal fun homeStarStops(favs: List<Favorite>, catalog: List<CatalogStopUi>): List<CatalogStopUi> {
    val byId = if (catalog.isEmpty()) emptyMap() else catalog.associateBy { it.bsId }
    return favs.filter { it.kind == FavoriteKind.Stop }.mapNotNull { f ->
        val id = f.bsId ?: f.id
        val lat = f.lat ?: byId[id]?.lat ?: return@mapNotNull null
        val lng = f.lng ?: byId[id]?.lng ?: return@mapNotNull null
        CatalogStopUi(id, f.alias.ifEmpty { f.title }, lat, lng)
    }.distinctBy { it.bsId }
}

/** Route favourite id for the open-route callback; null when the favourite carries none (looked up by number then). */
internal fun homeFavoriteRouteId(f: Favorite): String? =
    f.routeId?.takeIf { it.isNotBlank() }
        ?: if (f.routeNo == null) f.id.removePrefix("route:").takeIf { it.isNotBlank() } else null

internal fun homeFavoriteRouteNo(f: Favorite): String = f.routeNo?.takeIf { it.isNotBlank() } ?: f.title

/** Several buses on the map are drawn as number pills (web `pill`). */
internal fun homeUsePills(vehicles: List<VehicleUi>): Boolean = vehicles.size > 1

/** Recent search row label (web: stop name, route number + "번"). */
internal fun homeRecentLabel(item: RecentItem): String = when (item) {
    is RecentItem.Stop -> item.bsNm
    is RecentItem.Route -> item.routeNo + "번"
}

internal fun homeRecentKey(item: RecentItem): String = when (item) {
    is RecentItem.Stop -> "s:" + item.bsId
    is RecentItem.Route -> "r:" + item.routeNo
}

/** Note under the near-stop chips when no stop is selected. */
internal fun homeNearNote(located: Boolean): String = if (located) HOME_NEAR_NOTE_WAITING else HOME_NEAR_NOTE_NO_FIX

/** Text of a stop card without arrivals (loading, error, empty), null when the arrivals are shown. */
internal fun homeCardNote(card: StopCardUi): String? = when {
    card.arrivals.isNotEmpty() -> null
    card.error != null -> card.error
    card.loading -> HOME_CARD_LOADING
    else -> HOME_CARD_EMPTY
}

/** The card error invites a retry tap (web "… · 다시 누르기"). */
internal fun homeCardRetryable(card: StopCardUi): Boolean = card.error?.contains("다시 누르기") == true

internal fun homeDistanceM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val r = 6_371_000.0
    val p1 = lat1 * PI / 180
    val p2 = lat2 * PI / 180
    val dp = p2 - p1
    val dl = (lng2 - lng1) * PI / 180
    val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
    return 2 * r * asin(sqrt(a))
}

/** Which page of the peek cards is selected, clamped to the list (rows change under the pager). */
internal fun homeSelectedAroundId(rowIds: List<String>, page: Int): String? = rowIds.getOrNull(page.coerceIn(0, (rowIds.size - 1).coerceAtLeast(0)))
