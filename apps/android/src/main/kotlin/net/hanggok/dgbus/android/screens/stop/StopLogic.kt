package net.hanggok.dgbus.android.screens.stop

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.store.ArrivalGroupUi
import net.hanggok.dgbus.store.ArrivalRowUi
import net.hanggok.dgbus.store.BusLineUi
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.store.CurRouteBlockUi
import net.hanggok.dgbus.store.Favorite
import net.hanggok.dgbus.store.FavoriteKind
import net.hanggok.dgbus.store.StopUiState
import net.hanggok.dgbus.store.TimeCellUi

/** One row of the stop screen list. [key] is stable across refreshes so scrolling survives the 20 s poll. */
internal sealed interface StopItem {
    val key: String

    /** Centered status text: loading, error, empty. */
    data class Note(val text: String, val loading: Boolean = false) : StopItem {
        override val key get() = "note"
    }

    data class Block(val block: CurRouteBlockUi) : StopItem {
        override val key get() = "block"
    }

    /** List title ("빠른 순 · N개 노선") with the two column titles. */
    data class ListHead(val label: String) : StopItem {
        override val key get() = "list-head"
    }

    /** Head row of a route number. [open] is null when the group has a single row (nothing to open). */
    data class Group(val group: ArrivalGroupUi, val open: Boolean?, val soon: Boolean) : StopItem {
        override val key get() = "g:${group.routeNo}"
    }

    data class Child(val group: ArrivalGroupUi, val row: ArrivalRowUi, val index: Int) : StopItem {
        override val key get() = "c:${group.routeNo}:$index:${row.routeId.orEmpty()}:${row.moveDir.orEmpty()}"
    }

    data class Foot(val lines: List<String>) : StopItem {
        override val key get() = "foot"
    }
}

internal const val MSG_LOADING = "불러오는 중…"
internal const val MSG_NO_ROUTES = "정차 노선 없음"
internal const val MSG_INDEX_BUILDING = "노선 정보 준비 중"
internal const val MSG_FETCH_FAILED_PREFIX = "정류장 정보 불러오기 실패"

/** Message of the empty list: a failed lookup, the index still building, else no route at all. */
internal fun emptyMessage(state: StopUiState): String =
    state.footer.firstOrNull { it.startsWith(MSG_FETCH_FAILED_PREFIX) }
        ?: if (MSG_INDEX_BUILDING in state.footer) MSG_INDEX_BUILDING else MSG_NO_ROUTES

private fun isLiveTimeLine(line: String) = line.endsWith(" 기준")

/** Footer lines the screen shows: the clock only with the 갱신 시각 setting, and not what the empty message already says. */
internal fun footerLines(footer: List<String>, showLiveTime: Boolean, skip: String? = null): List<String> =
    footer.filter { line -> line != skip && (showLiveTime || !isLiveTimeLine(line)) }

/** A cell that shows a running bus time (not a departure, not "—", not an ended/closed text). */
internal fun isRunningCell(cell: TimeCellUi, row: ArrivalRowUi): Boolean =
    !row.ended && !row.closed && !cell.preDeparture && !cell.estimated && cell.text.isNotBlank() && cell.text != "—"

/**
 * Flat list of the screen: current-route block, list head, group heads with their opened rows, footer.
 * The first running arrival gets the accent ("soon"), like the web.
 */
internal fun stopItems(state: StopUiState, showLiveTime: Boolean): List<StopItem> {
    if (!state.loaded && state.groups.isEmpty() && state.footer.none { it.startsWith(MSG_FETCH_FAILED_PREFIX) }) {
        return listOf(StopItem.Note(MSG_LOADING, loading = true))
    }
    val out = ArrayList<StopItem>()
    state.currentBlock?.let { out += StopItem.Block(it) }
    var skip: String? = null
    if (state.groups.isEmpty()) {
        val text = emptyMessage(state)
        skip = text
        out += StopItem.Note(text)
    } else {
        out += StopItem.ListHead(state.listLabel)
        var accented = false
        for (g in state.groups) {
            val soon = !accented && isRunningCell(g.head.t1, g.head)
            if (soon) accented = true
            out += StopItem.Group(g, open = if (g.children.isEmpty()) null else g.open, soon = soon)
            if (g.open) g.children.forEachIndexed { i, row -> out += StopItem.Child(g, row, i) }
        }
    }
    val foot = footerLines(state.footer, showLiveTime, skip)
    if (foot.isNotEmpty()) out += StopItem.Foot(foot)
    return out
}

/** Region of a stop row sign, from the official `routeTCd` only (never from the number's shape). */
internal fun signRegion(routeTCd: String?): Region = when (routeTCd) {
    "G", "91" -> Region.Gyeongsan
    "Y", "93" -> Region.Yeongcheon
    "1", "2", "3", "4", "6", "7" -> Region.Daegu
    else -> Region.Unknown
}

/** What a time column shows: small gap text above, the big text, and the departure clock under a pre-departure text. */
internal data class CellView(
    val gap: String,
    val main: String,
    val clock: String?,
    val none: Boolean,
    val pre: Boolean,
    val estimated: Boolean,
)

internal fun cellView(cell: TimeCellUi): CellView = CellView(
    gap = cell.gapText,
    main = cell.text,
    clock = cell.departClock?.takeIf { it.isNotBlank() },
    none = cell.text == "—" || cell.text.isBlank(),
    pre = cell.preDeparture,
    estimated = cell.estimated,
)

/** "{where · detail}" plus the vehicle number when the 차량 번호 setting is on. */
internal fun busLineText(line: BusLineUi, showVno: Boolean): String =
    listOf(line.text, if (showVno) line.vehicleNo.orEmpty() else "").filter { it.isNotBlank() }.joinToString(" · ")

internal fun BusLineUi.isEmpty(): Boolean = gapText.isBlank() && text.isBlank()

/** The two buttons under the current-route block. */
internal enum class BlockAction { Follow, Reverse }

internal data class BlockButton(val action: BlockAction, val label: String, val primary: Boolean)

/** "이 버스 따라가기" (primary) when the first arrival's bus is on the route map, "반대 방향" unless the route is circular. */
internal fun blockButtons(block: CurRouteBlockUi): List<BlockButton> = buildList {
    if (!block.followVehicleId.isNullOrEmpty()) add(BlockButton(BlockAction.Follow, "이 버스 따라가기", primary = true))
    if (!block.reverseDir.isNullOrEmpty()) add(BlockButton(BlockAction.Reverse, "반대 방향", primary = false))
}

/** Label of the back chip: the caller's label, else the route number the stop was opened from. */
internal fun crumbLabel(explicit: String?, block: CurRouteBlockUi?): String? =
    explicit?.takeIf { it.isNotBlank() }
        ?: block?.title?.substringBefore(" · ")?.trim()?.takeIf { it.isNotEmpty() }

/** "정류장 · {wincId}" under the name, only with the 정류장 번호 setting. */
internal fun stopNumberLine(wincId: String?, show: Boolean): String? =
    if (show && !wincId.isNullOrBlank()) "정류장 · $wincId" else null

internal fun oppositeLabel(opposite: CatalogStopUi): String = "건너편 ${opposite.name}"

/** Position of the bus on the 5-dot track: dot index 0..length, [far] when it is still farther than the track. */
internal data class TrackBus(val fraction: Float, val far: Boolean, val passedDots: Int)

internal fun trackBus(index: Int?, length: Int): TrackBus? {
    if (index == null || length <= 0) return null
    val far = index < 0
    val at = index.coerceIn(0, length)
    return TrackBus(fraction = at.toFloat() / length, far = far, passedDots = if (far) 0 else at)
}

internal fun isStopFavorite(items: List<Favorite>, bsId: String): Boolean =
    items.any { it.kind == FavoriteKind.Stop && (it.bsId ?: it.id) == bsId }

/** Favourite stops with a position, drawn as star markers behind the stop. */
internal fun starStopsOf(items: List<Favorite>): List<CatalogStopUi> =
    items.mapNotNull { f ->
        if (f.kind != FavoriteKind.Stop) return@mapNotNull null
        val id = f.bsId ?: f.id
        val lat = f.lat ?: return@mapNotNull null
        val lng = f.lng ?: return@mapNotNull null
        CatalogStopUi(id, f.title, lat, lng)
    }
