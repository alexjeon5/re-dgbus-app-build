package net.hanggok.dgbus.store

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.hanggok.dgbus.api.DgbusApi
import net.hanggok.dgbus.model.DeparturesResponse
import net.hanggok.dgbus.model.TripsToday
import kotlin.math.abs
import kotlin.time.Clock

/** Departure state of a stop screen with no arrivals (web `timetable.js departureState`). */
sealed interface DepartureState {
    data class Upcoming(val firstClock: String) : DepartureState
    /** [text] is the line the row shows: "마지막 출발 HH:MM" plus, for a short last bus, " · 막차 X까지 운행". */
    data class Ended(val lastClock: String?, val text: String) : DepartureState
    /** [dayText] is the official "토요일·공휴일에만 운행". */
    data class Closed(val dayText: String) : DepartureState
    data object None : DepartureState
}

/** [text] is the one-line "오늘(평일)은 운행하지 않아요 · …" when [service] is false, else empty. */
data class RouteToday(val service: Boolean, val reason: String?, val text: String)

/** Calendar math of the KST service day, which starts at 03:00 (web `timetable.js serviceDate`). */
internal object ServiceDay {
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 24 * HOUR_MS

    /** Days since 1970-01-01 of the service day [nowMs] belongs to. */
    fun epochDay(nowMs: Long): Long = (nowMs + 6 * HOUR_MS).floorDiv(DAY_MS)

    /** "YYYYMMDD" of the service day. */
    fun dateString(nowMs: Long): String {
        val z = epochDay(nowMs) + 719_468
        val era = z.floorDiv(146_097L)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        val y = yoe + era * 400 + if (m <= 2) 1 else 0
        return y.toString().padStart(4, '0') + m.toString().padStart(2, '0') + d.toString().padStart(2, '0')
    }

    /** Days since 1970-01-01 of a "YYYYMMDD" date, null when it is not one. */
    fun epochDay(date: String): Long? {
        if (date.length != 8 || !date.all { it in '0'..'9' }) return null
        val y0 = date.substring(0, 4).toLong()
        val m = date.substring(4, 6).toInt()
        val d = date.substring(6, 8).toInt()
        val y = if (m <= 2) y0 - 1 else y0
        val era = y.floorDiv(400L)
        val yoe = y - era * 400
        val mp = if (m > 2) m - 3 else m + 9
        val doy = (153 * mp + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }

    /** "H:MM"/"HH:MM" -> minutes on the service day: 00:xx-02:xx count as 24:xx-26:xx. */
    fun serviceMinutes(time: String): Int? {
        val (h, m) = parseClock(time) ?: return null
        return (if (h < 3) h + 24 else h) * 60 + m
    }

    /** Epoch ms of [time] on the service day [epochDay] (KST). */
    fun clockEpoch(epochDay: Long, time: String): Long? {
        val minutes = serviceMinutes(time) ?: return null
        return epochDay * DAY_MS + minutes * 60_000L - 9 * HOUR_MS
    }

    /** "HH:MM" KST of an epoch ms. */
    fun kstClock(epochMs: Long): String {
        val minute = ((epochMs + 9 * HOUR_MS).mod(DAY_MS) / 60_000).toInt()
        return (minute / 60).toString().padStart(2, '0') + ":" + (minute % 60).toString().padStart(2, '0')
    }

    fun parseClock(time: String): Pair<Int, Int>? {
        val i = time.indexOf(':')
        if (i < 1 || i > 2 || time.length != i + 3) return null
        val h = time.substring(0, i)
        val m = time.substring(i + 1)
        if (!h.all { it in '0'..'9' } || !m.all { it in '0'..'9' }) return null
        val minute = m.toInt()
        return if (minute > 59) null else h.toInt() to minute
    }
}

/**
 * Today's official origin departures per route/direction and the per-route-number "runs today"
 * answer (web `timetable.js`). One entry per route/direction/service day; a failed lookup is kept
 * for five minutes. The readers are synchronous and only see what was loaded: call [state] /
 * [loadToday] (suspending) to fill the cache, or give a [scope] and the sync readers start the
 * lookup themselves like the web does.
 */
class TimetableRepository(
    private val api: DgbusApi,
    private val clock: Clock = Clock.System,
    private val scope: CoroutineScope? = null,
) {
    internal class LastInfo(val time: String, val short: Boolean, val endAt: String?)
    internal class ShortTrip(val time: String, val endAt: String)

    internal class Entry(
        val times: List<String>,
        val service: Boolean,
        val reason: String?,
        val offered: List<String>,
        val operatesNote: String,
        val dayName: String,
        val last: LastInfo?,
        val shortTrips: List<ShortTrip>,
        val epochDay: Long,
        val failedAt: Long?,
    )

    internal class Today(val service: Boolean?, val reason: String?, val dayName: String, val offered: List<String>, val operatesNote: String)
    internal class TodayEntry(val today: Today?, val failedAt: Long?)

    /** Departure state with the data the rows need; [Pending] = not loaded yet. */
    internal sealed interface Dep {
        data object Pending : Dep
        data object None : Dep
        class Upcoming(val time: String, val lastBus: LastInfo?) : Dep
        class Ended(val last: String, val lastBus: LastInfo?) : Dep
        class Closed(val text: String, val dayName: String) : Dep
    }

    private val cache = MutableStateFlow<Map<String, Entry>>(emptyMap())
    private val inflight = MutableStateFlow<Map<String, Deferred<Entry>>>(emptyMap())
    private val todays = MutableStateFlow<Map<String, TodayEntry>>(emptyMap())
    private val todayInflight = MutableStateFlow<Map<String, Deferred<TodayEntry>>>(emptyMap())

    private fun nowMs() = clock.now().toEpochMilliseconds()

    /** Departure state of the route/direction for today; loads the timetable first. */
    suspend fun state(routeNo: String, routeId: String, dir: String): DepartureState {
        load(routeNo, routeId, dir)
        return when (val d = depState(routeId, dir, nowMs())) {
            is Dep.Upcoming -> DepartureState.Upcoming(d.time)
            is Dep.Ended -> DepartureState.Ended(d.last, endedText(d))
            is Dep.Closed -> DepartureState.Closed(d.text)
            Dep.None, Dep.Pending -> DepartureState.None
        }
    }

    /** First departure more than a minute after [afterMs] (epoch ms), null when none or not loaded yet. */
    fun peek(routeNo: String, routeId: String, dir: String, afterMs: Long): String? {
        val entry = cached(routeId, dir, nowMs()) ?: run { startLoad(routeNo, routeId, dir); return null }
        return departureAfter(entry, afterMs, 60_000)
    }

    /** "X까지 운행" when the last departure of today ends before the terminus, else "". */
    fun lastBusTag(routeNo: String, routeId: String, dir: String): String {
        val entry = cached(routeId, dir, nowMs()) ?: return ""
        val last = entry.last?.takeIf { entry.service && it.short } ?: return ""
        return last.endAt?.let { "${it}까지 운행" }.orEmpty()
    }

    /** Same, only when [time] is the last departure ([toleranceMin] minutes apart at most). */
    fun lastBusTag(routeNo: String, routeId: String, dir: String, time: String, toleranceMin: Int = 0): String {
        val entry = cached(routeId, dir, nowMs()) ?: return ""
        val last = entry.last?.takeIf { entry.service && it.short } ?: return ""
        val a = ServiceDay.serviceMinutes(time) ?: return ""
        val b = ServiceDay.serviceMinutes(last.time) ?: return ""
        return if (abs(a - b) <= toleranceMin) last.endAt?.let { "${it}까지 운행" }.orEmpty() else ""
    }

    /** Terminus of a short trip starting at [time] when the official timetable says so, else null. */
    fun shortTripAt(routeNo: String, routeId: String, dir: String, time: String): String? {
        val entry = cached(routeId, dir, nowMs()) ?: return null
        if (!entry.service) return null
        val at = ServiceDay.serviceMinutes(time) ?: return null
        return entry.shortTrips.firstOrNull { ServiceDay.serviceMinutes(it.time) == at }?.endAt
    }

    /** Loaded answer of "does [routeNo] run today", null when unknown, failed or not loaded yet. */
    fun today(routeNo: String): RouteToday? {
        val entry = freshToday(routeNo, nowMs()) ?: run { startLoadToday(routeNo); return null }
        val t = entry.today ?: return null
        val service = t.service ?: return null
        return RouteToday(service, t.reason, if (!service) closedMessage(t.dayName, t.offered, t.operatesNote) else "")
    }

    /** Fills the "runs today" answer from a `routes/trips` response the caller already has. */
    fun rememberToday(routeNo: String, today: TripsToday?) {
        val day = ServiceDay.dateString(nowMs())
        todays.update { m -> m.filterKeys { it.endsWith("|$day") } + ("$routeNo|$day" to TodayEntry(cleanToday(today), null)) }
    }

    /** Loads (once per service day) the "runs today" answer of [routeNo]. */
    suspend fun loadToday(routeNo: String): RouteToday? {
        loadTodayEntry(routeNo)
        return today(routeNo)
    }

    // ---- timetable cache -----------------------------------------------------------------

    internal fun cached(routeId: String, dir: String, nowMs: Long): Entry? =
        cache.value["$routeId|$dir|${ServiceDay.dateString(nowMs)}"]?.takeIf { fresh(it.failedAt, nowMs) }

    internal fun depState(routeId: String, dir: String, nowMs: Long): Dep {
        val entry = cached(routeId, dir, nowMs) ?: return Dep.Pending
        if (entry.failedAt != null) return Dep.None
        if (!entry.service) {
            if (entry.reason == "no-day-type") {
                val text = operatesText(entry.offered, entry.operatesNote)
                return if (text.isNotEmpty() && entry.dayName.isNotEmpty()) Dep.Closed(text, entry.dayName) else Dep.None
            }
            return Dep.None
        }
        if (entry.times.isEmpty()) return Dep.None
        departureAfter(entry, nowMs, 0)?.let { return Dep.Upcoming(it, entry.last) }
        val last = entry.times.maxByOrNull { departureEpoch(entry, it) } ?: return Dep.None
        return Dep.Ended(last, entry.last)
    }

    internal fun endedText(d: Dep.Ended): String {
        val parts = mutableListOf("마지막 출발 ${d.last}")
        val lb = d.lastBus
        if (lb != null && lb.short && lb.time == d.last && lb.endAt != null) parts += "막차 ${lb.endAt}까지 운행"
        return parts.joinToString(" · ")
    }

    /** Earliest departure later than [afterMs] + [marginMs]. */
    internal fun departureAfter(entry: Entry, afterMs: Long, marginMs: Long): String? {
        val cutoff = afterMs + marginMs
        var next: String? = null
        var first = Long.MAX_VALUE
        for (time in entry.times) {
            val epoch = departureEpoch(entry, time)
            if (epoch > cutoff && epoch < first) {
                first = epoch
                next = time
            }
        }
        return next
    }

    private fun departureEpoch(entry: Entry, time: String): Long = ServiceDay.clockEpoch(entry.epochDay, time) ?: Long.MAX_VALUE

    private fun fresh(failedAt: Long?, nowMs: Long) = failedAt == null || nowMs - failedAt < RETRY_MS

    private fun startLoad(routeNo: String, routeId: String, dir: String) {
        scope?.launch { load(routeNo, routeId, dir) }
    }

    /**
     * Loads the timetable unless a fresh entry exists; concurrent callers share one request. The request
     * runs detached from the caller that started it: that caller being cancelled does not abort the others.
     */
    internal suspend fun load(routeNo: String, routeId: String, dir: String): Entry {
        val now = nowMs()
        val day = ServiceDay.dateString(now)
        val key = "$routeId|$dir|$day"
        cache.value[key]?.takeIf { fresh(it.failedAt, now) }?.let { return it }
        return shared(inflight, key) {
            val entry = fetch(routeNo, routeId, dir, now)
            cache.update { m -> m.filterKeys { it.endsWith("|$day") } + (key to entry) }
            entry
        }
    }

    /**
     * Joins the request running for [key] or starts [produce] in a scope the repository owns (the caller's
     * dispatcher, no caller job). The shared answer is always completed, also when [produce] throws anything.
     * A request that ended cancelled is retried while the caller is still active.
     */
    private suspend fun <T : Any> shared(inflight: MutableStateFlow<Map<String, Deferred<T>>>, key: String, produce: suspend () -> T): T {
        while (true) {
            currentCoroutineContext().ensureActive()
            val cur = inflight.value
            val running = cur[key]
            val answer = if (running != null) running else {
                val mine = CompletableDeferred<T>()
                if (!inflight.compareAndSet(cur, cur + (key to mine))) continue
                detached().launch {
                    val result = try {
                        Result.success(produce())
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                    inflight.update { if (it[key] === mine) it - key else it }
                    result.fold({ mine.complete(it) }, { mine.completeExceptionally(it) })
                }
                mine
            }
            try {
                return answer.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
            }
        }
    }

    private suspend fun detached(): CoroutineScope =
        CoroutineScope(SupervisorJob() + (scope?.coroutineContext ?: currentCoroutineContext()).minusKey(Job))

    private suspend fun fetch(routeNo: String, routeId: String, dir: String, now: Long): Entry {
        val day = ServiceDay.epochDay(now)
        return try {
            val data = api.routesDepartures(routeNo, routeId, dir)
            // Transient answers (HTTP 200 but no timetable yet) count as a failure and are retried later.
            if (data.reason == "unknown" || (data.service && data.times.isEmpty() && data.reason != null)) error("Temporary timetable failure")
            toEntry(data, day)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { recordSwiftSafeError(e)
            Entry(emptyList(), false, null, emptyList(), "", "", null, emptyList(), day, now)
        }
    }

    private fun toEntry(data: DeparturesResponse, day: Long): Entry {
        val last = data.last?.takeIf { CLOCK_RE.matches(it.time) }?.let { l ->
            val short = l.short && validEnd(l.endAt)
            LastInfo(l.time, short, if (short) l.endAt!!.trim() else null)
        }
        return Entry(
            times = data.times.filter { CLOCK_RE.matches(it) },
            service = data.service,
            reason = data.reason,
            offered = data.offered,
            operatesNote = data.operatesNote.orEmpty().trim(),
            dayName = dayNameOf(data),
            last = last,
            shortTrips = data.shortTrips.filter { CLOCK_RE.matches(it.time) && validEnd(it.endAt) }.map { ShortTrip(it.time, it.endAt.trim()) },
            epochDay = data.date?.let { ServiceDay.epochDay(it) } ?: day,
            failedAt = null,
        )
    }

    private fun dayNameOf(data: DeparturesResponse): String {
        val name = data.dayTypeName.orEmpty().trim()
        return if (name.isNotEmpty()) shortDayName(name) else DAY_NAMES[data.wantedDTCd].orEmpty()
    }

    // ---- "runs today" cache ----------------------------------------------------------------

    private fun freshToday(routeNo: String, nowMs: Long): TodayEntry? =
        todays.value["$routeNo|${ServiceDay.dateString(nowMs)}"]?.takeIf { fresh(it.failedAt, nowMs) }

    private fun startLoadToday(routeNo: String) {
        scope?.launch { loadTodayEntry(routeNo) }
    }

    private suspend fun loadTodayEntry(routeNo: String): TodayEntry {
        val now = nowMs()
        val day = ServiceDay.dateString(now)
        val key = "$routeNo|$day"
        freshToday(routeNo, now)?.let { return it }
        return shared(todayInflight, key) {
            val entry = try {
                TodayEntry(cleanToday(api.routesTrips(routeNo).today), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { recordSwiftSafeError(e)
                TodayEntry(null, now)
            }
            todays.update { m -> m.filterKeys { it.endsWith("|$day") } + (key to entry) }
            entry
        }
    }

    private fun cleanToday(today: TripsToday?): Today? {
        today ?: return null
        return Today(
            service = today.service,
            reason = today.reason,
            dayName = shortDayName(today.dayTypeName.orEmpty().trim()),
            offered = today.offered,
            operatesNote = today.operatesNote.orEmpty().trim(),
        )
    }

    companion object {
        private const val RETRY_MS = 5 * 60 * 1000L
        private val CLOCK_RE = Regex("""^\d{2}:[0-5]\d$""")
        /** 1 weekday, 4 Saturday, 2 Sunday/holiday, 0 every day (official timetable codes). */
        private val DAY_NAMES = mapOf("1" to "평일", "4" to "토요일", "2" to "휴일", "0" to "매일")

        private fun validEnd(name: String?) = !name.isNullOrBlank()

        private fun shortDayName(name: String) = if (name.contains("공휴일") || name.contains("일요일")) "휴일" else name

        /** The official note ("토요일·공휴일") + "에만 운행", else built from the offered day types; "" when unknown. */
        fun operatesText(offered: List<String>?, note: String?): String {
            val n = note.orEmpty().trim()
            if (n.isNotEmpty()) return n + "에만 운행"
            val set = offered.orEmpty().toSet()
            if ("0" in set || set.none { it == "1" || it == "2" || it == "4" }) return ""
            val names = mutableListOf<String>()
            if ("1" in set) names += "평일"
            if ("4" in set) names += if ("2" in set) "토" else "토요일"
            if ("2" in set) names += if (set.size == 1) "휴일" else "일·공휴일"
            return names.joinToString("·") + "에만 운행"
        }

        /** One line for a route that does not run today. */
        fun closedMessage(dayName: String?, offered: List<String>?, note: String?): String {
            val text = operatesText(offered, note)
            val short = shortDayName(dayName.orEmpty().trim())
            return "오늘" + (if (short.isNotEmpty()) "($short)" else "") + "은 운행하지 않아요" + (if (text.isNotEmpty()) " · $text" else "")
        }
    }
}
