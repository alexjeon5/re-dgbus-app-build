package net.hanggok.dgbus.store

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class RidePhase { Idle, Prompt, Pick, Riding }

data class StopRef(val bsId: String, val name: String)

data class RideUiState(
    val phase: RidePhase = RidePhase.Idle,
    val vehicleId: String = "",
    val routeNo: String = "",
    val targetBsId: String? = null,
    val targetName: String? = null,
    val nextStopName: String? = null,
    val stopsLeft: Int? = null,
    val recents: List<StopRef> = emptyList(),
    val note: String = "",
    val alerted: Boolean = false,
    /** Stops of the ride's direction, in order (pick list). */
    val stops: List<RouteStopUi> = emptyList(),
    /** Index of the next stop the bus reaches; stops before it cannot be picked. */
    val nextIndex: Int = 0,
    /** Plate of the ridden bus. */
    val vehicleLabel: String = "",
    /** The UI should vibrate now (set once with the alert). */
    val vibrate: Boolean = false,
)

const val RIDE_NEAR_M = 30.0
const val RIDE_SEC = 60
const val RIDE_MOVE_M = 150.0
private const val RIDE_GRACE_MS = 8_000L
private const val FIX_MAX_AGE_MS = 15_000L
private const val BUFFER_SEC = 2
private const val AWAY_M = 300.0
private const val AWAY_MS = 30_000L
private const val RECENT_MAX = 5
private const val RECENT_KEY = "rideRecent"

/**
 * Ride detection and tracking (web `ride.js`).
 *
 * Every transition runs as one transaction on an immutable [Core] (compare-and-set, retried on a
 * race), so location fixes, timer ticks and UI actions on different threads never see half a change.
 * Side effects (notices, saved recents, the [RouteStore] marks) run once after the transaction won.
 */
class RideController internal constructor(
    private val routeState: StateFlow<RouteUiState>,
    private val settings: Settings? = null,
    private val layers: StateFlow<MapLayers>? = null,
    private val notices: NoticeCenter? = null,
    private val fresh: (VehicleUi, Long) -> Boolean = ::defaultFresh,
    private val canVibrate: Boolean = true,
    /** When given, the ride vehicle and the chosen stop are mirrored to it (`startRide`, `setRideTarget`, `endRide`). */
    private val route: RouteStore? = null,
) {
    internal constructor(
        route: RouteStore,
        settings: Settings? = null,
        layers: StateFlow<MapLayers>? = null,
        notices: NoticeCenter? = null,
    ) : this(route.state, settings, layers, notices, route = route)

    private data class Cand(val t0: Long, val meLat: Double, val meLng: Double, val seen: Long)
    private data class Fix(val lat: Double, val lng: Double, val acc: Double?, val t: Long)

    private data class Core(
        val ui: RideUiState,
        /** Persisted recent drop-off stops (all of them; [RideUiState.recents] is the view of the phase). */
        val saved: List<StopRef>,
        val cands: Map<String, Cand> = emptyMap(),
        val dismissed: Set<String> = emptySet(),
        val me: Fix? = null,
        val awaySince: Long = 0L,
        /** Last known position of the ridden bus on the stop list (web `ride.p`). */
        val pos: Double? = null,
        /** The haptic fired with the alert (the alert notice says so for as long as it stays). */
        val vibrated: Boolean = false,
        /** The ride vehicle and target last handed to the [RouteStore] (null vehicle = no ride). */
        val mark: Mark = Mark(null, null),
        /** Side effects of won transactions, in commit order; run by [drain]. */
        val pending: List<() -> Unit> = emptyList(),
    )

    private data class Mark(val vehicleId: String?, val targetBsId: String?)

    private val core = MutableStateFlow(loadRecents().let { Core(RideUiState(recents = it), it) })
    private val draining = MutableStateFlow(false)
    val state: StateFlow<RideUiState> = ProjectedStateFlow(core) { it.ui }

    fun onFix(lat: Double, lng: Double, accM: Double?, nowMs: Long) = transact {
        c = c.copy(me = Fix(lat, lng, accM, nowMs))
        evaluate(nowMs)
    }

    /** Re-evaluate without a new GPS fix (about once per second). */
    fun tick(nowMs: Long) = transact { evaluate(nowMs) }

    /** The rider says yes to the "did you board?" prompt. */
    fun accept() = transact {
        val s = ui
        if (s.phase != RidePhase.Prompt) return@transact
        c = c.copy(cands = c.cands - s.vehicleId)
        beginPick(s.vehicleId)
    }

    /**
     * Starts the ride on [vehicleId] without the prompt (the follow bar's "탑승" button, web `startRide`):
     * straight to picking the drop-off stop. Needs the vehicle and its stop list in the route state.
     */
    fun start(vehicleId: String) = transact {
        c = c.copy(cands = c.cands - vehicleId)
        beginPick(vehicleId)
    }

    fun dismiss() = transact {
        val s = ui
        if (s.phase != RidePhase.Prompt) return@transact
        c = c.copy(dismissed = c.dismissed + s.vehicleId, cands = c.cands - s.vehicleId)
        clearPrompt()
        ui = s.copy(phase = RidePhase.Idle, vehicleId = "", routeNo = "")
    }

    fun pick(bsId: String) = transact {
        val s = ui
        if (s.phase != RidePhase.Pick) return@transact
        val i = s.stops.indexOfFirst { it.bsId == bsId }
        if (i < 0 || i < s.nextIndex) return@transact
        ui = s.copy(targetBsId = bsId, targetName = s.stops[i].name, stopsLeft = i - s.nextIndex + 1)
    }

    fun confirm() = transact {
        val s = ui
        val id = s.targetBsId
        val name = s.targetName
        if (s.phase != RidePhase.Pick || id == null || name == null) return@transact
        val saved = (listOf(StopRef(id, name)) + c.saved.filter { it.bsId != id }).take(RECENT_MAX)
        c = c.copy(awaySince = 0L, saved = saved, vibrated = false)
        later { saveRecents(saved) }
        ui = s.copy(phase = RidePhase.Riding, alerted = false, vibrate = false)
        toast(if (alertOn()) "탑승 모드 시작 · $name 전에 알려드려요" else "탑승 모드 시작 · 하차 알림은 꺼져 있어요")
        clearAlert()
        // the note and an immediate one-stop-before alert / arrival check, as on the web
        val (v, stops) = locate()
        refreshRide(v, stops)
    }

    fun changeTarget() = transact {
        val s = ui
        if (s.phase != RidePhase.Riding) return@transact
        clearAlert()
        ui = s.copy(phase = RidePhase.Pick, vibrate = false)
    }

    fun end(msg: String? = null) = transact { endRide(msg) }

    // ---------------------------------------------------------------- transaction

    private fun transact(block: Tx.() -> Unit) = swiftSafe { transactBody(block) }

    private fun transactBody(block: Tx.() -> Unit) {
        while (true) {
            val cur = core.value
            val tx = Tx(cur)
            tx.block()
            if (core.compareAndSet(cur, tx.finish())) break
        }
        drain()
    }

    /**
     * Runs the queued side effects in commit order, one thread at a time, so a late thread cannot
     * show a notice after the transaction that ended the ride already cleared it.
     */
    private fun drain() {
        if (!draining.compareAndSet(expect = false, update = true)) return
        try {
            while (true) {
                val batch = core.getAndUpdate { if (it.pending.isEmpty()) it else it.copy(pending = emptyList()) }.pending
                if (batch.isEmpty()) break
                batch.forEach { it() }
            }
        } finally {
            draining.value = false
        }
        if (core.value.pending.isNotEmpty()) drain()
    }

    /**
     * Mirrors the ride vehicle and target to the [RouteStore] (list and map highlight the drop-off
     * stop) and tells the notice bar a ride is on (a pending Update notice waits).
     */
    private fun applyMark(old: Mark, new: Mark) {
        notices?.riding = new.vehicleId != null
        val r = route ?: return
        val id = new.vehicleId
        if (id == null) {
            if (old.vehicleId != null) r.endRide()
            return
        }
        val started = old.vehicleId != id
        if (started) r.startRide(id)
        if (started || old.targetBsId != new.targetBsId) r.setRideTarget(new.targetBsId)
    }

    /** One run of a transition: works on a private copy of the state and collects its side effects. */
    private inner class Tx(var c: Core) {
        val effects = ArrayList<() -> Unit>()

        var ui: RideUiState
            get() = c.ui
            set(v) {
                c = c.copy(ui = v)
            }

        fun later(f: () -> Unit) {
            effects += f
        }

        fun finish(): Core {
            val u = c.ui.copy(recents = visibleRecents(c))
            val on = u.phase == RidePhase.Pick || u.phase == RidePhase.Riding
            val mark = if (on) Mark(u.vehicleId, u.targetBsId) else Mark(null, null)
            val old = c.mark
            if (mark != old) later { applyMark(old, mark) }
            return c.copy(ui = u, mark = mark, pending = if (effects.isEmpty()) c.pending else c.pending + effects)
        }

        fun toast(text: String) = later { notices?.show(Notice(NoticeKind.Toast, TOAST_KEY, text)) }
        fun clearPrompt() = later { notices?.clear(PROMPT_KEY) }
        fun clearAlert() = later { notices?.clear(ALERT_KEY) }

        /** The ridden vehicle and its stop list (the last known list when the vehicle is gone); updates the bus position. */
        fun locate(): Pair<VehicleUi?, List<RouteStopUi>> {
            val rs = routeState.value
            val s = ui
            val v = rs.vehicles.firstOrNull { it.id == s.vehicleId }
            val stops = if (v != null) stopsOf(rs, v) ?: s.stops else s.stops
            if (v != null) busIndex(v, stops)?.let { c = c.copy(pos = it) }
            return v to stops
        }

        fun beginPick(vehicleId: String) {
            val rs = routeState.value
            val v = rs.vehicles.firstOrNull { it.id == vehicleId }
            val stops = v?.let { stopsOf(rs, it) }
            if (v == null || stops == null) {
                toast("노선 정보를 불러온 뒤에 탑승 모드를 쓸 수 있어요")
                clearPrompt()
                ui = ui.copy(phase = RidePhase.Idle)
                return
            }
            clearPrompt()
            c = c.copy(pos = busIndex(v, stops), awaySince = 0L, vibrated = false)
            ui = ui.copy(
                phase = RidePhase.Pick, vehicleId = v.id, routeNo = rs.routeNo.ifEmpty { v.routeNo },
                targetBsId = null, targetName = null, alerted = false, vibrate = false,
                stops = stops, vehicleLabel = v.plate, note = "",
            )
            refreshRide(v, stops)
        }

        fun endRide(msg: String?) {
            if (ui.phase == RidePhase.Idle) return
            clearPrompt()
            clearAlert()
            c = c.copy(awaySince = 0L, pos = null, cands = emptyMap(), vibrated = false, ui = RideUiState())
            if (!msg.isNullOrEmpty()) toast(msg)
        }

        // ------------------------------------------------------------ evaluation

        fun evaluate(now: Long) {
            when (ui.phase) {
                RidePhase.Idle -> detect(now)
                RidePhase.Prompt -> Unit
                RidePhase.Pick, RidePhase.Riding -> track(now)
            }
        }

        private fun detect(now: Long) {
            val m = c.me
            if (!detectOn() || m == null || now - m.t > FIX_MAX_AGE_MS) {
                c = c.copy(cands = emptyMap())
                return
            }
            val rs = routeState.value
            val list = rs.followedId?.let { id -> rs.vehicles.filter { it.id == id } } ?: rs.vehicles
            val ids = list.map { it.id }.toSet()
            c = c.copy(cands = c.cands.filterNot { (id, cd) -> id !in ids && now - cd.seen > RIDE_GRACE_MS })
            for (v in list) {
                if (v.id in c.dismissed || stopsOf(rs, v) == null) continue
                if (candidate(v, m, now)) {
                    openPrompt(v, rs, now)
                    return
                }
            }
        }

        private fun candidate(v: VehicleUi, m: Fix, now: Long): Boolean {
            val lat = v.lat
            val lng = v.lng
            val gap = if (v.basis == PositionBasis.Precise && lat != null && lng != null) rideDistM(m.lat, m.lng, lat, lng) else Double.POSITIVE_INFINITY
            val lagM = max(0.0, v.speedKmh ?: 0.0) / 3.6 * ((v.ageSec(now) ?: 5) + BUFFER_SEC)
            val allow = min(200.0, RIDE_NEAR_M + min(30.0, m.acc ?: 0.0) + lagM)
            var cd = c.cands[v.id]
            if (gap > allow || !fresh(v, now)) {
                if (cd != null && now - cd.seen > RIDE_GRACE_MS) c = c.copy(cands = c.cands - v.id)
                return false
            }
            if (cd == null) cd = Cand(now, m.lat, m.lng, now)
            cd = cd.copy(seen = now)
            c = c.copy(cands = c.cands + (v.id to cd))
            return now - cd.t0 >= RIDE_SEC * 1000L && rideDistM(cd.meLat, cd.meLng, m.lat, m.lng) >= RIDE_MOVE_M
        }

        private fun openPrompt(v: VehicleUi, rs: RouteUiState, now: Long) {
            val cd = c.cands[v.id]
            val min = if (cd != null) max(1, ((now - cd.t0) / 60_000L).toInt()) else 1
            val no = rs.routeNo.ifEmpty { v.routeNo }
            ui = ui.copy(phase = RidePhase.Prompt, vehicleId = v.id, routeNo = no, vehicleLabel = v.plate)
            later {
                notices?.show(
                    Notice(
                        NoticeKind.Prompt, PROMPT_KEY, "$no · ${v.plate} 에 타셨나요?",
                        "${min}분째 이 버스와 같이 움직이고 있어요", listOf("네, 내릴 곳 고르기", "아니요"),
                    ),
                )
            }
        }

        private fun track(now: Long) {
            val (v, stops) = locate()
            if (ui.phase == RidePhase.Riding) {
                checkAway(v, now)
                if (ui.phase != RidePhase.Riding) return
            }
            refreshRide(v, stops)
        }

        fun refreshRide(v: VehicleUi?, stops: List<RouteStopUi>) {
            val s = ui
            val next = nextIdx(c.pos)
            var ti = s.targetBsId?.let { id -> stops.indexOfFirst { it.bsId == id } }?.takeIf { it >= 0 }
            if (s.phase == RidePhase.Pick && ti != null && ti < next) ti = null
            if (s.phase == RidePhase.Riding && ti != null) {
                val p = c.pos
                if (p != null && p >= ti) {
                    endRide("${stops[ti].name} 도착 · 탑승을 종료했어요")
                    return
                }
            }
            val left = ti?.let { it - next + 1 }
            val alertOn = alertOn()
            val riding = s.phase == RidePhase.Riding
            var alerted = s.alerted
            var vibrate = false
            if (riding && alertOn && left != null && left <= 1 && !alerted) {
                alerted = true
                vibrate = canVibrate
                c = c.copy(vibrated = canVibrate)
            }
            val note = if (riding) {
                if (alertOn) "한 정거장 전에 화면 위 알림과 진동으로 알려드려요" else "하차 알림이 꺼져 있어요 (설정에서 켤 수 있어요)"
            } else ""
            ui = s.copy(
                stops = stops, nextIndex = next,
                targetBsId = ti?.let { stops[it].bsId }, targetName = ti?.let { stops[it].name },
                nextStopName = stops.getOrNull(min(next, stops.size - 1))?.name,
                stopsLeft = left, note = note, alerted = alerted, vibrate = vibrate,
            )
            if (riding && !alertOn) clearAlert()
            if (riding && alertOn && alerted && ti != null) {
                val t = stops[ti]
                val dm = if (v?.lat != null && v.lng != null) rideDistM(v.lat, v.lng, t.lat, t.lng) else null
                val vibrated = c.vibrated
                later {
                    notices?.show(
                        Notice(
                            NoticeKind.Alert, ALERT_KEY, "다음 정류장에서 내리세요",
                            t.name + (if (dm != null) " · 약 ${fmtDist(dm)}" else "") + (if (vibrated) " · 진동 ✓" else " · 하차 준비"),
                        ),
                    )
                }
            }
        }

        private fun checkAway(v: VehicleUi?, now: Long) {
            val m = c.me
            val lat = v?.lat
            val lng = v?.lng
            if (m == null || now - m.t > FIX_MAX_AGE_MS) {
                c = c.copy(awaySince = 0L)
                return
            }
            if (v == null || lat == null || lng == null) return
            if (rideDistM(m.lat, m.lng, lat, lng) <= AWAY_M) {
                c = c.copy(awaySince = 0L)
                return
            }
            if (c.awaySince == 0L) c = c.copy(awaySince = now)
            else if (now - c.awaySince > AWAY_MS) endRide("버스와 멀어져서 탑승을 종료했어요")
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun detectOn() = layers?.value?.detect ?: true
    private fun alertOn() = layers?.value?.rideAlert ?: true

    /**
     * What the pick chips show: recent drop-offs the bus has not passed yet (index >= next stop),
     * named as in the ridden direction (web `renderRide`). Other phases list all saved ones.
     */
    private fun visibleRecents(c: Core): List<StopRef> {
        val s = c.ui
        if (s.phase != RidePhase.Pick) return c.saved
        return c.saved.mapNotNull { r ->
            val i = s.stops.indexOfFirst { it.bsId == r.bsId }
            if (i >= s.nextIndex && i >= 0) StopRef(r.bsId, s.stops[i].name) else null
        }
    }

    private fun stopsOf(rs: RouteUiState, v: VehicleUi): List<RouteStopUi>? {
        val byDir = rs.stops
        val list = v.moveDir?.let { byDir[it] } ?: if (byDir.size == 1) byDir.values.first() else rs.dir?.let { byDir[it] }
        return list?.takeIf { it.isNotEmpty() }
    }

    private fun loadRecents(): List<StopRef> {
        val raw = settings?.getStringOrNull(RECENT_KEY) ?: return emptyList()
        return try {
            Json.parseToJsonElement(raw).jsonArray.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val id = (o["bsId"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotEmpty() }
                val nm = (o["bsNm"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                if (id != null && nm != null) StopRef(id, nm) else null
            }.take(RECENT_MAX)
        } catch (e: Exception) { recordSwiftSafeError(e)
            emptyList()
        }
    }

    private fun saveRecents(list: List<StopRef>) {
        val arr = JsonArray(list.map { JsonObject(mapOf("bsId" to JsonPrimitive(it.bsId), "bsNm" to JsonPrimitive(it.name))) })
        settings?.putString(RECENT_KEY, arr.toString())
    }

    private companion object {
        const val PROMPT_KEY = "ride-prompt"
        const val ALERT_KEY = "ride-alert"
        const val TOAST_KEY = "toast"

        /** Position of the bus on [stops]: stop index when at, index - 0.5 when running toward it. */
        fun busIndex(v: VehicleUi, stops: List<RouteStopUi>): Double? {
            val seq = v.seq
            val i = if (seq != null) stops.indexOfFirst { it.seq == seq } else -1
            val j = if (i >= 0) i else v.stopBsId?.let { id -> stops.indexOfFirst { it.bsId == id } } ?: -1
            if (j < 0) return null
            return if (v.seqKind == SeqKind.At) j.toDouble() else j - 0.5
        }

        fun nextIdx(p: Double?): Int = when {
            p == null -> 0
            p == floor(p) -> p.toInt() + 1
            else -> ceil(p).toInt()
        }
    }
}

/**
 * A bus counts while its position is not lost (30 s, the detection adds the way it ran meanwhile as `lagM`).
 * The 15 s cap is for the rider's own GPS fix and is applied to it (`FIX_MAX_AGE_MS`), not to the bus.
 */
internal fun defaultFresh(v: VehicleUi, now: Long): Boolean = v.freshness(now) != Freshness.Lost

private fun fmtDist(m: Double): String =
    if (m < 1000) "${max(10, (m / 10).roundToInt() * 10)}m" else "${(m / 100).roundToInt() / 10.0}km"

private fun rideDistM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val r = 6_371_000.0
    val p1 = lat1 * PI / 180
    val p2 = lat2 * PI / 180
    val dp = p2 - p1
    val dl = (lng2 - lng1) * PI / 180
    val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
    return 2 * r * asin(sqrt(a))
}
