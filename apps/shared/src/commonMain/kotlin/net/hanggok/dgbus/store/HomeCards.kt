package net.hanggok.dgbus.store

import net.hanggok.dgbus.model.StopInfoResponse

/** Home extras next to [HomeUiState] (the state class is frozen): list header count, away note, empty text, selected near stop. */
data class HomeExtras(
    /** "N대" after the list title; counts hidden away buses too (like the web). */
    val countText: String = "",
    /** "멀어지는 버스 N대 숨김" when every bus is moving away and they are hidden. */
    val awayNote: String = "",
    /** "운행 버스 없음" when nothing runs and there is no status message. */
    val emptyText: String = "",
    /** Arrival card (at most 5 rows) of the selected 내 근처 정류장 chip. */
    val nearCard: StopCardUi? = null,
)

internal const val CARD_ERROR = "도착 정보 불러오기 실패"
internal const val CARD_ERROR_RETRY = "도착 정보 불러오기 실패 · 다시 누르기"
internal const val NEAR_CARD_ROWS = 5

internal class CardData(
    val data: StopInfoResponse? = null,
    val error: String = "",
    val loading: Boolean = false,
    val attempt: Long? = null,
)

/** Arrivals of a stop card: filtered by the favourite's route numbers, same buses merged, soonest first. */
internal fun cardArrivals(data: StopInfoResponse?, routes: List<String>, nowMs: Long, limit: Int = Int.MAX_VALUE): List<ArrivalUi> {
    if (data == null) return emptyList()
    val tcd = HashMap<String, String?>()
    for (r in data.routes) if (tcd[r.routeId] == null) tcd[r.routeId] = r.routeTCd
    val minute = ((nowMs / 1000 + KST_SEC) % 86_400 / 60).toInt()
    val seen = HashSet<String>()
    val rows = ArrayList<ArrivalUi>()
    for (a in data.arrivals) {
        if (routes.isNotEmpty() && a.routeNo !in routes) continue
        if (!a.vhcNo2.isNullOrEmpty() && !seen.add("${a.routeNo}|${a.vhcNo2}|${a.arrTime}")) continue
        rows += a.toUi(a.routeId?.let(tcd::get), minute)
    }
    rows.sortWith(compareBy({ it.serviceEnded }, { it.preDeparture }, { it.minutes ?: Int.MAX_VALUE }))
    return rows.take(limit)
}

private const val KST_SEC = 9 * 3600L
