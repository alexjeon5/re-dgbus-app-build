package net.hanggok.dgbus.store

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

/** Ride detection and tracking (web `ride.js`). */
class RideController internal constructor(
    private val routeState: StateFlow<RouteUiState>,
    private val settings: Settings? = null,
    private val layers: StateFlow<MapLayers>? = null,
    private val notices: NoticeCenter? = null,
    private val fresh: (VehicleUi, Long) -> Boolean = ::defaultFresh,
    private val canVibrate: Boolean = true,
) {
    internal constructor(
        route: RouteStore,
        settings: Settings? = null,
        layers: StateFlow<MapLayers>? = null,
        notices: NoticeCenter? = null,
    ) : this(route.state, settings, layers, notices)

    private class Cand(val t0: Long, val meLat: Double, val meLng: Double, var seen: Long)
    private class Fix(val lat: Double, val lng: Double, val acc: Double?, val t: Long)

    private val _state = MutableStateFlow(RideUiState(recents = loadRecents()))
    val state: StateFlow<RideUiState> = _state.asStateFlow()

    private val cands = HashMap<String, Cand>()
    private val dismissed = HashSet<String>()
    private var me: Fix? = null
    private var awaySince = 0L
    /** Last known position of the ridden bus on the stop list (web `ride.p`). */
    private var pos: Double? = null

    fun onFix(lat: Double, lng: Double, accM: Double?, nowMs: Long) {
        me = Fix(lat, lng, accM, nowMs)
        evaluate(nowMs)
    }

    /** Re-evaluate without a new GPS fix (about once per second). */
    fun tick(nowMs: Long) = evaluate(nowMs)

    fun accept() {
        val s = _state.value
        if (s.phase != RidePhase.Prompt) return
        cands.remove(s.vehicleId)
        val rs = routeState.value
        val v = rs.vehicles.firstOrNull { it.id == s.vehicleId }
        val stops = v?.let { stopsOf(rs, it) }
        if (v == null || stops == null) {
            toast("노선 정보를 불러온 뒤에 탑승 모드를 쓸 수 있어요")
            clearPrompt()
            _state.value = _state.value.copy(phase = RidePhase.Idle)
            return
        }
        clearPrompt()
        pos = busIndex(v, stops)
        notices?.riding = true
        _state.value = _state.value.copy(
            phase = RidePhase.Pick, targetBsId = null, targetName = null, alerted = false, vibrate = false,
            stops = stops, vehicleLabel = v.plate, note = "",
        )
        refreshRide(v, stops)
    }

    fun dismiss() {
        val s = _state.value
        if (s.phase != RidePhase.Prompt) return
        dismissed += s.vehicleId
        cands.remove(s.vehicleId)
        clearPrompt()
        _state.value = s.copy(phase = RidePhase.Idle, vehicleId = "", routeNo = "")
    }

    fun pick(bsId: String) {
        val s = _state.value
        if (s.phase != RidePhase.Pick) return
        val i = s.stops.indexOfFirst { it.bsId == bsId }
        if (i < 0 || i < s.nextIndex) return
        _state.value = s.copy(targetBsId = bsId, targetName = s.stops[i].name, stopsLeft = i - s.nextIndex + 1)
    }

    fun confirm() {
        val s = _state.value
        val id = s.targetBsId
        val name = s.targetName
        if (s.phase != RidePhase.Pick || id == null || name == null) return
        awaySince = 0
        val recents = (listOf(StopRef(id, name)) + s.recents.filter { it.bsId != id }).take(RECENT_MAX)
        saveRecents(recents)
        _state.value = s.copy(phase = RidePhase.Riding, alerted = false, vibrate = false, recents = recents)
        toast(
            if (alertOn()) "탑승 모드 시작 · $name 전에 알려드려요" else "탑승 모드 시작 · 하차 알림은 꺼져 있어요",
        )
        notices?.clear(ALERT_KEY)
    }

    fun changeTarget() {
        val s = _state.value
        if (s.phase != RidePhase.Riding) return
        notices?.clear(ALERT_KEY)
        _state.value = s.copy(phase = RidePhase.Pick, vibrate = false)
    }

    fun end(msg: String? = null) {
        val s = _state.value
        if (s.phase == RidePhase.Idle) return
        clearPrompt()
        notices?.clear(ALERT_KEY)
        notices?.riding = false
        awaySince = 0
        pos = null
        cands.clear()
        _state.value = RideUiState(recents = s.recents)
        if (!msg.isNullOrEmpty()) toast(msg)
    }

    // ---------------------------------------------------------------- evaluation

    private fun evaluate(now: Long) {
        when (_state.value.phase) {
            RidePhase.Idle -> detect(now)
            RidePhase.Prompt -> Unit
            RidePhase.Pick, RidePhase.Riding -> track(now)
        }
    }

    private fun detect(now: Long) {
        val m = me
        if (!detectOn() || m == null || now - m.t > FIX_MAX_AGE_MS) {
            cands.clear()
            return
        }
        val rs = routeState.value
        val list = rs.followedId?.let { id -> rs.vehicles.filter { it.id == id } } ?: rs.vehicles
        val ids = list.map { it.id }.toSet()
        cands.entries.removeAll { (id, c) -> id !in ids && now - c.seen > RIDE_GRACE_MS }
        for (v in list) {
            if (v.id in dismissed || stopsOf(rs, v) == null) continue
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
        var c = cands[v.id]
        if (gap > allow || !fresh(v, now)) {
            if (c != null && now - c.seen > RIDE_GRACE_MS) cands.remove(v.id)
            return false
        }
        if (c == null) {
            c = Cand(now, m.lat, m.lng, now)
            cands[v.id] = c
        }
        c.seen = now
        return now - c.t0 >= RIDE_SEC * 1000L && rideDistM(c.meLat, c.meLng, m.lat, m.lng) >= RIDE_MOVE_M
    }

    private fun openPrompt(v: VehicleUi, rs: RouteUiState, now: Long) {
        val c = cands[v.id]
        val min = if (c != null) max(1, ((now - c.t0) / 60_000L).toInt()) else 1
        val no = rs.routeNo.ifEmpty { v.routeNo }
        _state.value = _state.value.copy(phase = RidePhase.Prompt, vehicleId = v.id, routeNo = no, vehicleLabel = v.plate)
        notices?.show(
            Notice(
                NoticeKind.Prompt, PROMPT_KEY, "$no · ${v.plate} 에 타셨나요?",
                "${min}분째 이 버스와 같이 움직이고 있어요", listOf("네, 내릴 곳 고르기", "아니요"),
            ),
        )
    }

    private fun track(now: Long) {
        val rs = routeState.value
        val s = _state.value
        val v = rs.vehicles.firstOrNull { it.id == s.vehicleId }
        val stops = if (v != null) stopsOf(rs, v) ?: s.stops else s.stops
        if (v != null) busIndex(v, stops)?.let { pos = it }
        if (s.phase == RidePhase.Riding) {
            checkAway(v, now)
            if (_state.value.phase != RidePhase.Riding) return
        }
        refreshRide(v, stops)
    }

    private fun refreshRide(v: VehicleUi?, stops: List<RouteStopUi>) {
        var s = _state.value
        val next = nextIdx(pos)
        var ti = s.targetBsId?.let { id -> stops.indexOfFirst { it.bsId == id } }?.takeIf { it >= 0 }
        if (s.phase == RidePhase.Pick && ti != null && ti < next) ti = null
        if (s.phase == RidePhase.Riding && ti != null) {
            val p = pos
            if (p != null && p >= ti) {
                end("${stops[ti].name} 도착 · 탑승을 종료했어요")
                return
            }
        }
        val left = ti?.let { it - next + 1 }
        var alerted = s.alerted
        var vibrate = s.vibrate
        if (s.phase == RidePhase.Riding && alertOn() && left != null && left <= 1 && !alerted) {
            alerted = true
            vibrate = canVibrate
        }
        val note = if (s.phase == RidePhase.Riding) {
            if (alertOn()) "한 정거장 전에 화면 위 알림과 진동으로 알려드려요" else "하차 알림이 꺼져 있어요 (설정에서 켤 수 있어요)"
        } else ""
        s = s.copy(
            stops = stops, nextIndex = next,
            targetBsId = ti?.let { stops[it].bsId }, targetName = ti?.let { stops[it].name },
            nextStopName = stops.getOrNull(min(next, stops.size - 1))?.name,
            stopsLeft = left, note = note, alerted = alerted, vibrate = vibrate,
        )
        _state.value = s
        if (s.phase == RidePhase.Riding && alertOn() && alerted && ti != null) {
            val t = stops[ti]
            val dm = if (v?.lat != null && v.lng != null) rideDistM(v.lat, v.lng, t.lat, t.lng) else null
            notices?.show(
                Notice(
                    NoticeKind.Alert, ALERT_KEY, "다음 정류장에서 내리세요",
                    t.name + (if (dm != null) " · 약 ${fmtDist(dm)}" else "") + (if (s.vibrate) " · 진동 ✓" else " · 하차 준비"),
                ),
            )
        }
    }

    private fun checkAway(v: VehicleUi?, now: Long) {
        val m = me
        val lat = v?.lat
        val lng = v?.lng
        if (m == null || now - m.t > FIX_MAX_AGE_MS) {
            awaySince = 0
            return
        }
        if (v == null || lat == null || lng == null) return
        if (rideDistM(m.lat, m.lng, lat, lng) <= AWAY_M) {
            awaySince = 0
            return
        }
        if (awaySince == 0L) awaySince = now
        else if (now - awaySince > AWAY_MS) end("버스와 멀어져서 탑승을 종료했어요")
    }

    // ---------------------------------------------------------------- helpers

    private fun detectOn() = layers?.value?.detect ?: true
    private fun alertOn() = layers?.value?.rideAlert ?: true

    private fun clearPrompt() {
        notices?.clear(PROMPT_KEY)
    }

    private fun toast(text: String) {
        notices?.show(Notice(NoticeKind.Toast, TOAST_KEY, text))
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
        } catch (_: Exception) {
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

/** Fresh GPS only: not lost and not older than 15 s. */
internal fun defaultFresh(v: VehicleUi, now: Long): Boolean =
    v.freshness(now) != Freshness.Lost && (v.ageSec(now) ?: 0) <= 15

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
