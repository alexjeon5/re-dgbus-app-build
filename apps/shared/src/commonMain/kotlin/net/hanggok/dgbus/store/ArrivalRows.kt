package net.hanggok.dgbus.store

import net.hanggok.dgbus.model.StopArrival
import net.hanggok.dgbus.model.StopInfoResponse
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/** A bus candidate for the grouped arrival row (front/rear bus). */
data class GroupCandidate(val arrival: StopArrival, val rank: Int)

private const val ARR_NIGHT_START = 40            // 00:40
private const val ARR_NIGHT_END = 5 * 60 + 20     // 05:20
private const val ARR_NIGHT_FAR_SEC = 7200
private const val ARR_DEPART_CLOCK_SEC = 1800     // from 30 min on the clock replaces the minutes
private const val ARR_TRACK_SPAN = 5
private val ARR_CLOCK = Regex("""(\d{1,2}:\d{2})""")
private val ARR_PRE = Regex("""기점|출발\s*예정""")
private val ARR_CLOCK_SHAPE = Regex("""^\d{1,2}:[0-5]\d$""")

/** Stop arrival helpers, ports of the helpers of `stop-card.js` (all times KST, epoch ms in). */
object Arrivals {
    /** The official API says "운행종료", or at night (KST 00:40-05:20) only a first bus more than 2 h away is left. */
    fun isServiceEnded(a: StopArrival, nowMs: Long): Boolean {
        if (a.bsNm == "운행종료" || a.arrState == "운행종료") return true
        val min = ((nowMs + 9 * ServiceDay.HOUR_MS).mod(ServiceDay.DAY_MS) / 60_000).toInt()
        val gap = a.bsGap
        return min >= ARR_NIGHT_START && min < ARR_NIGHT_END && !(gap != null && gap > 0) &&
            (a.arrTime == null || a.arrTime >= ARR_NIGHT_FAR_SEC)
    }

    /** A bus that has not left the origin yet ("기점출발예정" or "출발예정"). */
    fun isPreDeparture(a: StopArrival, nowMs: Long): Boolean =
        !isServiceEnded(a, nowMs) && !(a.bsGap != null && a.bsGap > 0) && ARR_PRE.containsMatchIn(a.arrState.orEmpty())

    /** Official departure clock of a pre-departure bus ("14:34" from bsNm "14:34 기점출발예정"), else "". */
    fun departClock(a: StopArrival, nowMs: Long): String =
        if (isPreDeparture(a, nowMs)) ARR_CLOCK.find(a.bsNm.orEmpty())?.groupValues?.get(1).orEmpty() else ""

    /** Big text: "곧 도착", "N분", "곧 출발", "N분 후 출발", "14:34 출발", "운행종료", "—". */
    fun etaText(a: StopArrival, nowMs: Long): String {
        if (isServiceEnded(a, nowMs)) return "운행종료"
        val sec = a.arrTime
        if (isPreDeparture(a, nowMs) && sec != null) {
            val clock = departClock(a, nowMs)
            return when {
                sec >= ARR_DEPART_CLOCK_SEC && clock.isNotEmpty() -> "$clock 출발"
                sec < 60 -> "곧 출발"
                else -> "${(sec + 59) / 60}분 후 출발"
            }
        }
        if (a.arrState == "전" || a.arrState == "도착" || (sec != null && sec < 60)) return "곧 도착"
        if (sec != null) return "${(sec + 59) / 60}분"
        return a.arrState?.takeIf { it.isNotEmpty() } ?: "—"
    }

    /**
     * Live buses first (soonest first), pre-departure buses after them; a bus listed twice and a
     * departure clock listed twice count once. [GroupCandidate.rank] is the position in that order.
     */
    fun groupBuses(arrivals: List<StopArrival>, nowMs: Long): List<GroupCandidate> {
        val row = StopRow(mutableSetOf(), arrivals.firstOrNull()?.routeId, "", null, arrivals.firstOrNull()?.moveDir, null, null, null, null, null, arrivals.toMutableList())
        return groupCandidates(listOf(row), nowMs, { TimetableRepository.Dep.None }, { _, _ -> null })
            .mapIndexedNotNull { i, c -> c.arrival?.let { GroupCandidate(it, i) } }
    }
}

/** "relative" ("곧", "18분 뒤") and "clock" ("10:28") of a departure (web `dep-cell.js departureTexts`). */
data class DepartureTexts(val relative: String, val clock: String)

object DepCell {
    /** Epoch ms of [time] on the KST service day of [nowMs] (00:xx-02:xx = next calendar day), null for a bad clock. */
    fun departureEpoch(time: String?, nowMs: Long): Long? {
        if (time == null || !ARR_CLOCK_SHAPE.matches(time)) return null
        return ServiceDay.clockEpoch(ServiceDay.epochDay(nowMs), time)
    }

    /**
     * [seconds] is the upstream countdown (null when unknown), [clock] the official departure clock.
     * An upstream countdown that is off by more than a minute is ignored in favour of the clock.
     */
    fun departureTexts(seconds: Double?, clock: String?, nowMs: Long): DepartureTexts {
        var at = seconds?.takeIf { it.isFinite() }?.let { nowMs + (it * 1000).toLong() }
        val official = departureEpoch(clock, nowMs)
        if (official != null && (at == null || abs(official - at) > 60_000)) at = official
        if (at == null) return DepartureTexts("", clock.orEmpty())
        val left = max(0.0, (at - nowMs) / 1000.0)
        return DepartureTexts(
            relative = if (left < 60) "곧" else "${ceil(left / 60).toInt()}분 뒤",
            clock = if (official != null) clock!! else ServiceDay.kstClock(at),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// row building
// ---------------------------------------------------------------------------------------------

/** One route direction of the stop with its arrivals (web `renderStop` row). */
internal class StopRow(
    val routeIds: MutableSet<String>,
    var routeId: String?,
    val routeNo: String,
    val routeTCd: String?,
    var moveDir: String?,
    val note: String?,
    val origin: String?,
    val dest: String?,
    val via: String?,
    var label: String?,
    val arrivals: MutableList<StopArrival>,
)

internal class BusCandidate(
    val departure: Boolean,
    val at: Long,
    val row: StopRow,
    val arrival: StopArrival?,
    val clock: String?,
    val routeId: String?,
    val dir: String?,
    val vehicle: String?,
)

private fun groupDepartureEpoch(time: String, nowMs: Long): Long? =
    ServiceDay.clockEpoch(ServiceDay.epochDay(nowMs), time)

/** Pure candidate ranking (web `groupBuses`); timetable lookups are supplied by the caller. */
internal fun groupCandidates(
    rows: List<StopRow>,
    nowMs: Long,
    stateFor: (StopRow) -> TimetableRepository.Dep,
    nextFor: (StopRow, StopArrival) -> String?,
): List<BusCandidate> {
    val out = ArrayList<BusCandidate>()
    for (row in rows) {
        for (a in row.arrivals) {
            val sec = a.arrTime
            if (Arrivals.isServiceEnded(a, nowMs) || sec == null) continue
            val at = nowMs + sec * 1000L
            val pre = Arrivals.isPreDeparture(a, nowMs)
            out += BusCandidate(
                departure = pre, at = at, row = row, arrival = a,
                clock = if (pre) Arrivals.departClock(a, nowMs).ifEmpty { ServiceDay.kstClock(at) } else null,
                routeId = a.routeId ?: row.routeId, dir = a.moveDir ?: row.moveDir,
                vehicle = a.vhcNo2?.takeIf { it.isNotEmpty() },
            )
        }
        val first = row.arrivals.firstOrNull()
        val time = when {
            first != null -> if (!Arrivals.isServiceEnded(first, nowMs) && first.arrTime != null &&
                (Arrivals.isPreDeparture(first, nowMs) || row.arrivals.getOrNull(1) == null)
            ) nextFor(row, first) else null
            else -> (stateFor(row) as? TimetableRepository.Dep.Upcoming)?.time
        }
        val at = time?.let { groupDepartureEpoch(it, nowMs) }
        if (time != null && at != null) {
            out += BusCandidate(true, at, row, null, time, first?.routeId ?: row.routeId, first?.moveDir ?: row.moveDir, null)
        }
    }
    val sorted = out.sortedWith(compareBy<BusCandidate>({ it.departure }, { it.at }))
    val vehicles = HashSet<String>()
    val departures = HashSet<String>()
    return sorted.filter { c ->
        val clockKey = if (c.departure) listOf(c.routeId, c.dir, groupDepartureEpoch(c.clock.orEmpty(), nowMs)).joinToString("|") else null
        if ((c.vehicle != null && c.vehicle in vehicles) || (clockKey != null && clockKey in departures)) return@filter false
        c.vehicle?.let(vehicles::add)
        clockKey?.let(departures::add)
        true
    }
}

private fun expressByNo(routeNo: String): Boolean {
    val n = routeNo.trim()
    return n.startsWith("급") || n.startsWith("직행")
}

private fun nextDepartureText(time: String?): String {
    if (time == null) return ""
    val (hour, minute) = ServiceDay.parseClock(time) ?: return ""
    return "${hour % 24}시" + (if (minute != 0) " ${minute}분" else "") + "에 기점 출발 예정"
}

private const val INF = Long.MAX_VALUE
private const val NO_ARRIVAL_SEC = 1_000_000_000L

/** Result of [StopRowsBuilder.build]. */
internal class BuiltRows(
    val groups: List<ArrivalGroupUi>,
    /** Distinct route numbers listed. */
    val routeCount: Int,
    /** The row of the current route (route context), null without one. */
    val currentRow: StopRow?,
    /** Timetables the rows would like to know that are not loaded yet: (routeNo, routeId, dir). */
    val wanted: Set<Triple<String, String, String>>,
)

/**
 * Port of `stop-card.js renderStop`: merges the routes and arrivals of a stop response into rows,
 * sorts them and groups the same route number. [currentIds] are the routeIds of the route screen
 * the stop was opened from (null without one). Reads the timetable cache only.
 */
internal class StopRowsBuilder(
    private val info: StopInfoResponse,
    private val nowMs: Long,
    private val tt: TimetableRepository?,
    private val vehType: Boolean,
    private val currentIds: Set<String>?,
    private val groupOpen: Map<String, Boolean>,
) {
    private val wanted = LinkedHashSet<Triple<String, String, String>>()
    private val deps = HashMap<StopRow, TimetableRepository.Dep>()

    private fun ended(a: StopArrival) = Arrivals.isServiceEnded(a, nowMs)
    private fun pre(a: StopArrival) = Arrivals.isPreDeparture(a, nowMs)
    private fun gapOf(a: StopArrival) = a.bsGap?.takeIf { it > 0 }

    private fun isCur(r: StopRow) = currentIds != null && r.routeIds.any { it in currentIds }

    private fun depOf(routeNo: String, routeId: String?, dir: String?): TimetableRepository.Dep {
        if (tt == null || routeId == null || dir == null) return TimetableRepository.Dep.None
        val dep = tt.depState(routeId, dir, nowMs)
        if (dep === TimetableRepository.Dep.Pending) wanted += Triple(routeNo, routeId, dir)
        return dep
    }

    private fun stateFor(r: StopRow) = deps.getOrPut(r) { depOf(r.routeNo, r.routeId, r.moveDir) }

    private fun peek(routeNo: String, routeId: String?, dir: String?, afterMs: Long): String? {
        if (tt == null || routeId == null || dir == null) return null
        val entry = tt.cached(routeId, dir, nowMs)
        if (entry == null) {
            wanted += Triple(routeNo, routeId, dir)
            return null
        }
        return tt.departureAfter(entry, afterMs, 60_000)
    }

    private fun lastShortTag(routeNo: String, routeId: String?, dir: String?, clock: String, tolerance: Int): String {
        if (tt == null || routeId == null || dir == null) return ""
        val tag = tt.lastBusTag(routeNo, routeId, dir, clock, tolerance)
        return if (tag.isNotEmpty()) "막차 · $tag" else ""
    }

    private fun nextAfterMs(a: StopArrival): Long =
        if (pre(a) && a.arrTime != null) nowMs + a.arrTime * 1000L else nowMs

    private fun nextCarText(routeNo: String, routeId: String?, dir: String?, afterMs: Long?): String =
        if (afterMs == null) "" else nextDepartureText(peek(routeNo, routeId, dir, afterMs))

    private fun vehicleDetails(a: StopArrival): String {
        val type = if (vehType) when (a.lowFloor) { true -> "저상"; false -> "일반"; null -> "" } else if (a.lowFloor == true) "저상" else ""
        val model = if (vehType) {
            val year = a.modelYear?.takeIf { it in 1900..2099 }?.let { (it % 100).toString().padStart(2, '0') + "년식" }.orEmpty()
            listOf(year, a.model.orEmpty().trim()).filter { it.isNotEmpty() }.joinToString(" · ")
        } else ""
        return listOf(type, model).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    private fun directionLabel(r: StopRow): String {
        r.label?.takeIf { it.isNotBlank() }?.let { return it }
        r.dest?.takeIf { it.isNotEmpty() }?.let { return it + (if (it.contains("방면")) "" else " 방면") + (r.via?.takeIf { v -> v.isNotEmpty() }?.let { v -> " ($v)" } ?: "") }
        val name = r.note.orEmpty().split('→', '↔').last().trim()
        return if (name.isNotEmpty()) name + (if (name.contains("방면")) "" else " 방면") else "방면 정보 없음"
    }

    private fun busLine(a: StopArrival?, front: Boolean, fallback: String, clock: String = ""): BusLineUi? {
        if (!front && clock.isEmpty() && fallback.isEmpty() && (a == null || ended(a))) return null
        if (a == null && clock.isEmpty()) return BusLineUi("", fallback, null, null)
        if (clock.isNotEmpty() || (a != null && pre(a))) {
            val text = listOf("기점 출발 전", if (clock.isNotEmpty()) "$clock 출발" else "", fallback).filter { it.isNotEmpty() }.joinToString(" · ")
            return BusLineUi("", text, null, null)
        }
        a!!
        if (ended(a)) return BusLineUi("", fallback, null, null)
        val gapText = gapOf(a)?.let { "${it}정거장 전" } ?: if (Arrivals.etaText(a, nowMs) == "곧 도착") "곧 도착" else "이번 정류장"
        val where = listOf(a.bsNm.orEmpty(), vehicleDetails(a), fallback).filter { it.isNotEmpty() }.joinToString(" · ")
        return BusLineUi(gapText, where, a.lowFloor, a.vhcNo2)
    }

    private fun preCell(relative: String, clock: String): TimeCellUi {
        if (relative.isEmpty() || clock.isEmpty()) {
            return TimeCellUi("", (relative.ifEmpty { clock }.ifEmpty { "기점" }) + " 출발", false, true)
        }
        return TimeCellUi("", "$relative 출발", false, true, clock)
    }

    private val noCell = TimeCellUi("", "—", false, false)

    /** "이번 차" (first = true) or "다음 차" cell of one arrival. */
    private fun arrivalCell(a: StopArrival?, first: Boolean): TimeCellUi {
        if (a == null) return noCell
        if (pre(a)) {
            if (first) {
                val t = DepCell.departureTexts(a.arrTime?.toDouble(), Arrivals.departClock(a, nowMs), nowMs)
                return preCell(t.relative, t.clock).copy(estimated = a.estimated == true)
            }
            val sec = a.arrTime
            val clock = if (sec != null && sec >= ARR_DEPART_CLOCK_SEC) Arrivals.departClock(a, nowMs) else ""
            val text = clock.ifEmpty { if (sec == null) "기점" else if (sec < 60) "곧" else "${(sec + 59) / 60}분 뒤" }
            return TimeCellUi("", "$text 출발", a.estimated == true, true)
        }
        val gap = if (!ended(a)) gapOf(a)?.let { "${it}정거장 전" }.orEmpty() else ""
        return TimeCellUi(gap, Arrivals.etaText(a, nowMs), a.estimated == true, false)
    }

    private fun candidateCell(c: BusCandidate?, first: Boolean): TimeCellUi {
        if (c == null) return noCell
        if (!c.departure && c.arrival != null) return arrivalCell(c.arrival, first)
        val clock = c.clock.orEmpty()
        if (first) {
            val t = DepCell.departureTexts((c.at - nowMs) / 1000.0, clock, nowMs)
            return preCell(t.relative, t.clock).copy(estimated = c.arrival?.estimated == true)
        }
        return TimeCellUi("", "$clock 출발", c.arrival?.estimated == true, true)
    }

    private fun renderRow(r: StopRow, origin: Boolean = false, lastTag: String? = null): ArrivalRowUi {
        val a = r.arrivals.getOrNull(0)
        val b = r.arrivals.getOrNull(1)
        val departure = if (a == null) stateFor(r) else null
        val afterMs = when {
            a != null -> nextAfterMs(a)
            departure is TimetableRepository.Dep.Upcoming -> groupDepartureEpoch(departure.time, nowMs)
            else -> null
        }
        var tag = lastTag
        if (tag == null) {
            tag = ""
            if (departure is TimetableRepository.Dep.Upcoming) tag = lastShortTag(r.routeNo, r.routeId, r.moveDir, departure.time, 0)
            else if (a != null && pre(a) && a.arrTime != null) {
                tag = lastShortTag(r.routeNo, a.routeId, a.moveDir, DepCell.departureTexts(a.arrTime.toDouble(), Arrivals.departClock(a, nowMs), nowMs).clock, 1)
            }
        }
        val parts = ArrayList<String>()
        if (a == null) {
            when (departure) {
                is TimetableRepository.Dep.Ended -> {
                    parts += "마지막 출발 ${departure.last}"
                    val lb = departure.lastBus
                    if (lb != null && lb.short && lb.time == departure.last && lb.endAt != null) parts += "막차 ${lb.endAt}까지 운행"
                }
                is TimetableRepository.Dep.Upcoming -> {
                    parts += "기점 출발 전"
                    if (tag.isNotEmpty()) parts += tag
                }
                is TimetableRepository.Dep.Closed -> parts += departure.text
                else -> if (info.arrivalError.isNullOrEmpty()) parts += "도착 정보 없음"
            }
        } else if (!ended(a) && tag.isNotEmpty()) parts += tag
        if (origin && !r.origin.isNullOrEmpty()) parts += r.origin + " 출발"
        val front = busLine(a, true, parts.joinToString(" · "))
        val rearFallback = if (b != null || (a != null && ended(a)) || departure is TimetableRepository.Dep.Ended || departure is TimetableRepository.Dep.Closed) ""
        else nextCarText(r.routeNo, if (a != null) a.routeId else r.routeId, if (a != null) a.moveDir else r.moveDir, afterMs)
        val rear = busLine(b, false, rearFallback)

        var t1 = arrivalCell(a, true)
        var isEnded = false
        var isClosed = false
        when (departure) {
            is TimetableRepository.Dep.Ended -> { isEnded = true; t1 = TimeCellUi("", "운행 종료", false, false) }
            is TimetableRepository.Dep.Closed -> { isEnded = true; isClosed = true; t1 = TimeCellUi("", "운행 안 함", false, false) }
            is TimetableRepository.Dep.Upcoming -> {
                val t = DepCell.departureTexts(null, departure.time, nowMs)
                t1 = preCell(t.relative, t.clock)
            }
            else -> Unit
        }
        val t2 = if (a != null && pre(a) || (b == null && ((a != null && !ended(a)) || departure is TimetableRepository.Dep.Upcoming))) {
            val time = peek(r.routeNo, if (a != null) a.routeId else r.routeId, if (a != null) a.moveDir else r.moveDir, afterMs ?: nowMs)
            if (time != null) TimeCellUi("", "$time 출발", false, true) else noCell
        } else arrivalCell(b, false)
        return ArrivalRowUi(r.routeId, r.moveDir, directionLabel(r), front, rear, t1, t2, isEnded, isClosed)
    }

    private fun soonest(r: StopRow): Long {
        val a = r.arrivals.firstOrNull() ?: return INF
        return if (!ended(a)) (a.arrTime?.toLong() ?: NO_ARRIVAL_SEC) else INF
    }

    private fun byArrival(): Comparator<StopArrival> =
        compareBy<StopArrival>({ pre(it) }, { it.arrTime?.toLong() ?: NO_ARRIVAL_SEC })

    private fun clockMinutes(time: String) = ServiceDay.serviceMinutes(time) ?: 0

    private fun compareRows(a: StopRow, b: StopRow): Int {
        if (a.arrivals.isNotEmpty() && b.arrivals.isNotEmpty()) return byArrival().compare(a.arrivals[0], b.arrivals[0])
        if (a.arrivals.isNotEmpty() || b.arrivals.isNotEmpty()) return if (a.arrivals.isNotEmpty()) -1 else 1
        val x = stateFor(a)
        val y = stateFor(b)
        fun rank(d: TimetableRepository.Dep) = when (d) {
            is TimetableRepository.Dep.Upcoming -> 0
            is TimetableRepository.Dep.Ended -> 2
            is TimetableRepository.Dep.Closed -> 3
            else -> 1
        }
        val byRank = rank(x).compareTo(rank(y))
        if (byRank != 0) return byRank
        return if (x is TimetableRepository.Dep.Upcoming && y is TimetableRepository.Dep.Upcoming) clockMinutes(x.time) - clockMinutes(y.time) else 0
    }

    private val numeric = Comparator<String> { x, y -> compareNumeric(x, y) }

    fun build(): BuiltRows {
        val rows = ArrayList<StopRow>()
        val byKey = HashMap<String, StopRow>()
        val byDirection = HashMap<String, StopRow>()
        fun keyOf(routeId: String?, moveDir: String?, leg: String?) = "$routeId|$moveDir|${leg.orEmpty()}"
        for (r in info.routes) {
            val nk = if (r.dest != null) listOf(r.routeNo.orEmpty(), r.origin.orEmpty(), r.dest, r.via.orEmpty()).joinToString("|")
            else r.routeNo.orEmpty() + "|" + r.note.orEmpty()
            val row = byDirection.getOrPut(nk) {
                StopRow(mutableSetOf(), r.routeId, r.routeNo.orEmpty(), r.routeTCd, r.moveDir, r.note, r.origin, r.dest, r.via, r.label, mutableListOf()).also { rows += it }
            }
            row.routeIds += r.routeId
            byKey[keyOf(r.routeId, r.moveDir, r.leg)] = row
        }
        for (a in info.arrivals) {
            val row = byKey[keyOf(a.routeId, a.moveDir, a.leg)]
                ?: rows.firstOrNull { it.routeNo == a.routeNo.orEmpty() && a.routeId != null && a.routeId in it.routeIds }
                ?: StopRow(
                    a.routeId?.let { mutableSetOf(it) } ?: mutableSetOf(), a.routeId, a.routeNo.orEmpty(), null, a.moveDir, "",
                    a.origin, a.dest, a.via, a.label, mutableListOf(),
                ).also { rows += it; byKey[keyOf(a.routeId, a.moveDir, a.leg)] = it }
            if (row.label.isNullOrEmpty() && !a.label.isNullOrEmpty()) row.label = a.label
            if (row.arrivals.none { it.vhcNo2 == a.vhcNo2 && it.arrTime == a.arrTime }) row.arrivals += a
        }
        for (r in rows) {
            r.arrivals.sortWith(byArrival())
            r.arrivals.firstOrNull()?.let { r.routeId = it.routeId; r.moveDir = it.moveDir }
        }
        // A branch row without arrivals is hidden when another row of the same number and direction has some.
        val counts = rows.groupingBy { it.routeNo }.eachCount()
        val list = rows.filter { r ->
            (counts[r.routeNo] ?: 0) >= 2 || r.arrivals.isNotEmpty() ||
                rows.none { o -> o !== r && o.arrivals.isNotEmpty() && o.routeNo == r.routeNo && o.moveDir == r.moveDir }
        }.sortedWith(
            compareByDescending<StopRow> { isCur(it) }.thenBy { soonest(it) }.thenComparator { x, y -> numeric.compare(x.routeNo, y.routeNo) },
        )

        val currentRow = if (currentIds != null) list.filter(::isCur).let { cur ->
            cur.sortedWith(compareByDescending<StopRow> { preferred(it) }.thenBy { soonest(it) }).firstOrNull()
        } else null

        val byNo = LinkedHashMap<String, MutableList<StopRow>>()
        for (r in list) byNo.getOrPut(r.routeNo) { mutableListOf() } += r
        for (same in byNo.values) same.sortWith(Comparator { x, y -> compareRows(x, y) })
        fun bestOf(r: StopRow) = byNo.getValue(r.routeNo)[0]
        // Current route first, then the soonest bus, then the route number.
        val listed = list.sortedWith(
            compareByDescending<StopRow> { byNo.getValue(it.routeNo).any(::isCur) }
                .thenBy { soonest(bestOf(it)) }
                .thenComparator { x, y -> compareRows(bestOf(x), bestOf(y)) }
                .thenComparator { x, y -> numeric.compare(x.routeNo, y.routeNo) },
        )
        val groups = ArrayList<ArrivalGroupUi>()
        val done = HashSet<String>()
        for (r in listed) {
            val same = byNo.getValue(r.routeNo)
            val express = same[0].routeTCd?.let(::isExpressCode) ?: expressByNo(r.routeNo)
            if (same.size < 2) {
                groups += ArrivalGroupUi(r.routeNo, r.routeTCd, express, renderRow(r), emptyList(), false)
                continue
            }
            if (!done.add(r.routeNo)) continue
            val open = groupOpen[r.routeNo] ?: same.any(::isCur)
            val differentOrigins = same.map { it.origin.orEmpty() }.toSet().size > 1
            groups += ArrivalGroupUi(r.routeNo, same[0].routeTCd, express, groupHead(same), same.map { renderRow(it, differentOrigins) }, open)
        }
        return BuiltRows(groups, list.map { it.routeNo }.toSet().size, currentRow, wanted)
    }

    private var branchAll = true
    private var listBranchId: String? = null
    private var activeDir: String? = null

    /** The route screen's own choices, used to pick the current row. */
    fun route(branchAll: Boolean, listBranchId: String?, activeDir: String?): StopRowsBuilder {
        this.branchAll = branchAll
        this.listBranchId = listBranchId
        this.activeDir = activeDir
        return this
    }

    private fun preferred(r: StopRow): Int = when {
        !branchAll && listBranchId != null && listBranchId in r.routeIds -> 2
        r.moveDir == activeDir -> 1
        else -> 0
    }

    private fun groupHead(same: List<StopRow>): ArrivalRowUi {
        val candidates = groupCandidates(same, nowMs, ::stateFor) { row, a -> peek(row.routeNo, a.routeId, a.moveDir, nextAfterMs(a)) }
        val top = candidates.firstOrNull()
        val fastest = top?.row ?: same[0]
        val firstBus = top?.arrival
        val afterMs = if (top != null) (if (!top.departure && top.arrival != null) nextAfterMs(top.arrival) else top.at) else null
        val fallbackTime = if (top != null && candidates.size < 2) peek(fastest.routeNo, top.routeId, top.dir, afterMs!!) else null
        val next = candidates.getOrNull(1) ?: fallbackTime?.let { time ->
            groupDepartureEpoch(time, nowMs)?.let { BusCandidate(true, it, fastest, null, time, null, null, null) }
        }
        val headTag = when {
            top == null -> null
            top.departure -> lastShortTag(top.row.routeNo, top.routeId, top.dir, top.clock.orEmpty(), if (top.arrival != null) 1 else 0)
            else -> ""
        }
        val shown = if (firstBus != null && firstBus !== fastest.arrivals.firstOrNull()) {
            StopRow(fastest.routeIds, fastest.routeId, fastest.routeNo, fastest.routeTCd, fastest.moveDir, fastest.note, fastest.origin, fastest.dest, fastest.via, fastest.label,
                (listOf(firstBus) + fastest.arrivals.filter { it !== firstBus }).toMutableList())
        } else fastest
        var head = renderRow(shown, false, headTag)
        if (top != null) {
            head = head.copy(
                label = directionLabel(fastest),
                front = busLine(top.arrival, true, headTag.orEmpty(), if (top.departure) top.clock.orEmpty() else ""),
                rear = busLine(
                    candidates.getOrNull(1)?.arrival, false,
                    if (candidates.size > 1) "" else nextDepartureText(fallbackTime),
                    if (candidates.getOrNull(1)?.departure == true) candidates[1].clock.orEmpty() else "",
                ),
                t1 = candidateCell(top, true),
                t2 = candidateCell(next, false),
            )
        } else head = head.copy(t2 = noCell)
        if (same.none { it.arrivals.isNotEmpty() }) {
            // With no bus and no departure candidate at all the head row names the service state.
            val kinds = same.map(::stateFor)
            if (kinds.all { it is TimetableRepository.Dep.Ended }) head = head.copy(label = "운행 종료")
            else if (kinds.all { it is TimetableRepository.Dep.Closed }) {
                val texts = kinds.map { (it as TimetableRepository.Dep.Closed).text }.toSet()
                head = head.copy(
                    label = if (texts.size == 1) texts.first() else "오늘 운행 없음",
                    ended = true, closed = true, front = BusLineUi("", "", null, null),
                )
            } else if (kinds.all { it is TimetableRepository.Dep.Ended || it is TimetableRepository.Dep.Closed }) head = head.copy(label = "운행 종료")
        }
        return head
    }

    // ---- current-route block -------------------------------------------------------------------

    /** "Current route" block: title, up to two buses, and the 5-dot track to this stop. */
    fun currentBlock(r: StopRow, route: RouteUiState, bsId: String): CurRouteBlockUi {
        val dir = r.moveDir ?: route.dir ?: activeDir ?: "0"
        val stops = route.stops[dir]
        val idx = stops?.indexOfFirst { it.bsId == bsId } ?: -1
        val target = if (idx >= 0) idx else ARR_TRACK_SPAN
        val allEnded = r.arrivals.isNotEmpty() && r.arrivals.all { ended(it) && findVehicle(route, it) == null }
        val shown = if (allEnded) emptyList() else r.arrivals.take(2)
        var firstP: Double? = null
        val buses = shown.mapIndexed { k, a ->
            val fv = findVehicle(route, a)
            val bi = if (fv != null && stops != null && idx >= 0) busIndex(fv, stops) else null
            val p = bi ?: a.bsGap?.takeIf { it >= 0 }?.let { (target - it).toDouble() }
            val isEnded = ended(a)
            if (k == 0 && !isEnded) firstP = p
            val name = if (isEnded || pre(a)) "" else a.bsNm?.takeIf { it.isNotEmpty() } ?: if (fv != null && stops != null) busAtStop(stops, bi) else null
            val text = listOf(name.orEmpty(), if (isEnded) "" else vehicleDetails(a)).filter { it.isNotEmpty() }.joinToString(" · ")
            val gap = when {
                isEnded -> "운행종료"
                gapOf(a) != null -> "${gapOf(a)}정거장 전"
                pre(a) -> "기점 출발 전"
                Arrivals.etaText(a, nowMs) == "곧 도착" -> "곧 도착"
                else -> "이번 정류장"
            }
            BusLineUi(gap, text, if (isEnded) null else a.lowFloor, if (isEnded) null else a.vhcNo2)
        }.ifEmpty { listOf(BusLineUi(if (allEnded) "운행종료" else "도착 예정 없음", "", null, null)) }
        val trackIndex = firstP?.let { floor(it - (target - ARR_TRACK_SPAN)).toInt().coerceIn(-1, ARR_TRACK_SPAN) }
        val followId = r.arrivals.firstOrNull()?.let { findVehicle(route, it)?.id }
        val reverse = if (route.circular) null else if ((route.dir ?: activeDir ?: "0") == "0") "1" else "0"
        return CurRouteBlockUi("${route.routeNo} · ${directionLabel(r)}", buses, trackIndex, ARR_TRACK_SPAN, followId, reverse)
    }

    private fun findVehicle(route: RouteUiState, a: StopArrival): VehicleUi? {
        val no = a.vhcNo2.orEmpty()
        if (no.isEmpty()) return null
        return route.vehicles.firstOrNull { v -> v.plate == no || v.vhcNo == no || (v.vhcNo?.endsWith(no) == true) }
    }

    /** Position in [stops] of a vehicle: the index when standing at a stop, half a stop before it when running toward it. */
    private fun busIndex(v: VehicleUi, stops: List<RouteStopUi>): Double? {
        val seq = v.seq ?: return null
        val i = stops.indexOfFirst { it.seq == seq }
        if (i < 0) return null
        return if (v.seqKind == SeqKind.At) i.toDouble() else i - 0.5
    }

    private fun busAtStop(stops: List<RouteStopUi>, p: Double?): String? {
        if (p == null) return null
        val i = if (p == floor(p)) p.toInt() else max(0, ceil(p).toInt() - 1)
        return stops.getOrNull(i)?.name
    }
}

/** Natural order of route numbers ("2" before "10"), like `localeCompare(..., { numeric: true })`. */
internal fun compareNumeric(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isDigit() && b[j].isDigit()) {
            var ie = i
            while (ie < a.length && a[ie].isDigit()) ie++
            var je = j
            while (je < b.length && b[je].isDigit()) je++
            val x = a.substring(i, ie).trimStart('0')
            val y = b.substring(j, je).trimStart('0')
            val byLen = x.length.compareTo(y.length)
            if (byLen != 0) return byLen
            val byVal = x.compareTo(y)
            if (byVal != 0) return byVal
            i = ie
            j = je
        } else {
            val c = a[i].compareTo(b[j])
            if (c != 0) return c
            i++
            j++
        }
    }
    return (a.length - i).compareTo(b.length - j)
}
