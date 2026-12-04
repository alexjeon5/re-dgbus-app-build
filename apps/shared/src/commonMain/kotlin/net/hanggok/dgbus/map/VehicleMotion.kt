package net.hanggok.dgbus.map

import kotlinx.coroutines.flow.MutableStateFlow
import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.PositionBasis
import net.hanggok.dgbus.store.TrackChunk
import net.hanggok.dgbus.store.VehicleUi
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class MotionSource { Route, Around, Neighbor }

/** One drawable state of a vehicle: position, heading (0 = north, clockwise) and the recent trail (newest last). */
class MotionFrame(
    val lat: Double,
    val lng: Double,
    val headingDeg: Double,
    val trail: List<LatLng>,
    /** The position is the last stop (stop-level fix), not a GPS replay. */
    val stopLevel: Boolean = false,
)

/**
 * Replay engine, port of tracker.js `ingestFrame` + vehicles.js `frame`.
 *
 * Feed every server snapshot to [ingest]; draw with [frame] on each display tick. Vertices are
 * 1 m apart, so the speed in m/s is the number of vertices to consume per second.
 *
 * Route and Around frames share one store (web `S.vehicles`), Neighbor frames have their own (web
 * `S.neighbors`): a frame only expires, rekeys and counts absence inside its own store. All calls are
 * serialized, so [ingest] may run on a network thread while [frame] runs on the UI thread.
 */
class MotionEngine {
    private class TrailPoint(val p: LatLng, val t: Long)

    private class Tween(val from: LatLng, val to: LatLng, val t0: Long, val dur: Long)

    private class State(var id: String, var plate: String, var routeId: String?, var ambient: Boolean) {
        val queue = ArrayDeque<LatLng>()
        var lastPosNo = 0
        var frac = 0.0
        var speed = 0.0
        var heading = 0.0
        var pos: LatLng? = null
        var tween: Tween? = null
        var stopLevel = false
        val trail = ArrayList<TrailPoint>()
        var latest: LatLng? = null
        var lastSeen = 0L
        var lastFrameMs: Long? = null
        var absentMs = 0L
        var absentAt: Long? = null

        fun resetReplay() {
            lastPosNo = 0
            queue.clear()
            frac = 0.0
        }
    }

    /** Short critical sections only, so a spin on a compare-and-set is cheaper than a suspending mutex. */
    private class Gate {
        private val held = MutableStateFlow(false)

        inline fun <T> locked(block: () -> T): T {
            while (!held.compareAndSet(expect = false, update = true)) Unit
            try {
                return block()
            } finally {
                held.value = false
            }
        }
    }

    private val gate = Gate()
    private val vehicleStates = HashMap<String, State>()
    private val neighborStates = HashMap<String, State>()

    private fun storeOf(source: MotionSource) = if (source == MotionSource.Neighbor) neighborStates else vehicleStates

    /** Ids the engine must keep while the server stops listing them (followed or ridden bus), until [FOLLOW_LOST_MS] of confirmed absence. */
    @Volatile
    var protectedIds: Set<String> = emptySet()

    /** `old to new` id pairs of the last [ingest]: the same vehicle came back under a new id. */
    @Volatile
    var lastRekeys: List<Pair<String, String>> = emptyList()
        private set

    fun ingest(vehicles: List<VehicleUi>, nowMs: Long, source: MotionSource): Unit =
        ingest(vehicles, nowMs, source, informative = true)

    /**
     * [informative] = the response really lists the vehicles of its scope (precise/partial/stop mode,
     * not starting/error); an uninformative response never counts as absence. [center]/[radiusM]:
     * an unlisted vehicle still inside the asked circle is kept up to 15 s. [branchInformative]
     * (routeId to informative) overrides [informative] for the vehicles of that branch of a grouped response.
     */
    fun ingest(
        vehicles: List<VehicleUi>,
        nowMs: Long,
        source: MotionSource,
        informative: Boolean,
        center: LatLng? = null,
        radiusM: Double = 0.0,
        branchInformative: Map<String, Boolean> = emptyMap(),
    ): Unit = gate.locked {
        val states = storeOf(source)
        val keep = protectedIds
        val incoming = vehicles.filter { it.id.isNotEmpty() }
        val incomingIds = incoming.mapTo(HashSet()) { it.id }
        val seen = HashSet<String>()
        val rekeys = ArrayList<Pair<String, String>>()
        val routeFrame = source == MotionSource.Route

        for (item in incoming) {
            if (!seen.add(item.id)) continue
            val chunks = validChunks(item)
            val stopPos = validStopPos(item)
            var s = states[item.id]
            if (s == null) {
                s = rekey(states, item, incomingIds)
                if (s != null) {
                    rekeys.add(s.id to item.id)
                    s.id = item.id
                }
            }
            if (s == null) {
                if (!routeFrame && latestPos(chunks, stopPos) == null) continue
                s = State(item.id, item.plate, item.routeId, source == MotionSource.Neighbor)
                s.heading = item.heading ?: 0.0
            }
            states[item.id] = s
            s.plate = item.plate
            s.routeId = item.routeId
            s.lastSeen = nowMs
            s.latest = latestPos(chunks, stopPos)
            s.absentMs = 0
            s.absentAt = null

            if (chunks.isNotEmpty() && chunks.last().posNo < s.lastPosNo) s.resetReplay()
            val fresh = chunks.filter { it.posNo > s.lastPosNo }
            if (fresh.isNotEmpty()) {
                // First sight replays only the newest chunk.
                val use = if (s.lastPosNo == 0) fresh.takeLast(1) else fresh
                for (c in use) {
                    s.queue.addAll(c.points)
                    s.speed = c.speedKmh ?: 0.0
                }
                s.lastPosNo = fresh.last().posNo
                s.stopLevel = false
                s.tween = null
                if (s.queue.size > MAX_QUEUE) {
                    val keep = s.queue.takeLast(KEEP_ON_OVERFLOW)
                    s.queue.clear()
                    s.queue.addAll(keep)
                }
            } else if (chunks.isEmpty() && stopPos != null) {
                s.stopLevel = true
                s.queue.clear()
                s.lastPosNo = 0
                s.frac = 0.0
                val at = s.pos ?: stopPos
                if (s.pos == null) s.pos = stopPos
                s.tween = Tween(at, stopPos, nowMs, STOP_TWEEN_MS)
            }
        }
        lastRekeys = rekeys

        val gone = ArrayList<String>()
        for ((id, s) in states) {
            if (id in seen) continue
            if (!routeFrame && nowMs - s.lastSeen > EXPIRE_MS) { gone.add(id); continue }
            val info = s.routeId?.let { branchInformative[it] } ?: informative
            if (id in keep) {
                if (source == MotionSource.Neighbor) continue
                val at = s.absentAt
                if (at != null) s.absentMs += min(10_000L, max(0L, nowMs - at))
                s.absentAt = if (info) nowMs else null
                if (!info || s.absentMs < FOLLOW_LOST_MS) continue
            } else {
                if (!info) continue
                s.absentMs = 0
                s.absentAt = null
                val age = nowMs - s.lastSeen
                if (age <= graceMs(source)) continue
                val pos = s.pos ?: s.latest
                if (center != null && radiusM > 0 && pos != null && distM(center, pos) <= radiusM && age <= KEEP_IN_CIRCLE_MS) continue
            }
            gone.add(id)
        }
        for (id in gone) states.remove(id)
    }

    fun frame(id: String, nowMs: Long): MotionFrame? = frame(id, nowMs, 0.0)

    /**
     * [metersPerPx] > 0 caps the trail at max([TAIL_M], [TAIL_PX] pixels) (web `drawTails`); without a
     * scale (<= 0) only the [TAIL_MS] age limit applies. The route store is searched before the neighbor store.
     */
    fun frame(id: String, nowMs: Long, metersPerPx: Double): MotionFrame? = gate.locked {
        val s = vehicleStates[id] ?: neighborStates[id]
        if (s == null) null else drawFrame(s, nowMs, metersPerPx)
    }

    /** Same as [frame] but for the vehicle of [source]'s store, when both stores hold [id]. */
    fun frame(id: String, nowMs: Long, metersPerPx: Double, source: MotionSource): MotionFrame? = gate.locked {
        val s = storeOf(source)[id]
        if (s == null) null else drawFrame(s, nowMs, metersPerPx)
    }

    private fun drawFrame(s: State, nowMs: Long, metersPerPx: Double): MotionFrame? {
        val dt = s.lastFrameMs?.let { min(0.25, max(0L, nowMs - it) / 1000.0) } ?: 0.0
        s.lastFrameMs = nowMs
        var pos: LatLng? = null
        val q = s.queue

        if (q.size >= 2) {
            val base = max(0.0, s.speed) / 3.6
            val buffer = q.size - 1 - s.frac
            val rate = if (base < 0.3) buffer / BUFFER_SEC else base * clamp(buffer / max(base * BUFFER_SEC, 2.0), 0.5, 2.5)
            s.frac += rate * dt
            while (s.frac >= 1 && q.size > 1) { q.removeFirst(); s.frac -= 1 }
            if (q.size == 1) s.frac = 0.0
            val a = q[0]
            val b = if (q.size > 1) q[1] else q[0]
            pos = LatLng(a.lat + (b.lat - a.lat) * s.frac, a.lng + (b.lng - a.lng) * s.frac)
            bearing(a, q[min(HEADING_LOOKAHEAD, q.size - 1)])?.let { s.heading = it }
        } else if (q.size == 1) {
            pos = q[0]
        } else {
            val tw = s.tween
            if (tw != null) {
                val t = clamp((nowMs - tw.t0).toDouble() / tw.dur, 0.0, 1.0)
                pos = LatLng(tw.from.lat + (tw.to.lat - tw.from.lat) * t, tw.from.lng + (tw.to.lng - tw.from.lng) * t)
                if (t == 1.0) s.tween = null
            }
        }

        if (pos != null && pos != s.pos) {
            s.pos = pos
            val last = s.trail.lastOrNull()
            if (!s.ambient && !s.stopLevel && (last == null || distM(last.p, pos) >= TRAIL_STEP_M)) s.trail.add(TrailPoint(pos, nowMs))
        }
        val cur = s.pos ?: return null
        return MotionFrame(cur.lat, cur.lng, s.heading, trailOf(s, cur, nowMs, metersPerPx), s.stopLevel)
    }

    private fun trailOf(s: State, cur: LatLng, nowMs: Long, metersPerPx: Double): List<LatLng> {
        val t = s.trail
        while (t.isNotEmpty() && nowMs - t[0].t > TAIL_MS) t.removeAt(0)
        if (metersPerPx > 0) {
            val maxLen = max(TAIL_M, TAIL_PX * metersPerPx)
            var len = 0.0
            var k = t.size - 1
            while (k > 0) {
                len += distM(t[k].p, t[k - 1].p)
                if (len > maxLen) break
                k--
            }
            if (k > 0) t.subList(0, k).clear()
        }
        if (s.ambient || s.stopLevel || t.size < 2) return emptyList()
        val out = t.mapTo(ArrayList(t.size + 1)) { it.p }
        if (out.last() != cur) out.add(cur)
        return out
    }

    fun drop(id: String) = gate.locked {
        vehicleStates.remove(id)
        neighborStates.remove(id)
        Unit
    }

    /** Drops [id] from [source]'s store only. */
    fun drop(id: String, source: MotionSource) = gate.locked { storeOf(source).remove(id); Unit }

    fun clear() = gate.locked {
        vehicleStates.clear()
        neighborStates.clear()
    }

    fun contains(id: String): Boolean = gate.locked { id in vehicleStates || id in neighborStates }
    fun contains(id: String, source: MotionSource): Boolean = gate.locked { id in storeOf(source) }
    val size: Int get() = gate.locked { vehicleStates.size + neighborStates.size }

    private fun graceMs(source: MotionSource) = when (source) {
        MotionSource.Route -> GRACE_ROUTE_MS
        MotionSource.Around -> GRACE_AROUND_MS
        MotionSource.Neighbor -> GRACE_NEIGHBOR_MS
    }

    /** Same plate + same routeId that is not listed this time and unique: it is the same bus under a new crf id. */
    private fun rekey(states: HashMap<String, State>, item: VehicleUi, incomingIds: Set<String>): State? {
        val plate = item.plate
        val routeId = item.routeId
        if (plate.isEmpty() || routeId.isNullOrEmpty()) return null
        val matches = states.values.filter { it.id !in incomingIds && it.plate == plate && it.routeId == routeId }
        val s = matches.singleOrNull() ?: return null
        states.remove(s.id)
        // Chunk numbers restart with every crf id.
        s.resetReplay()
        return s
    }

    private fun validChunks(item: VehicleUi): List<TrackChunk> =
        item.chunks
            .filter { it.posNo > 0 && it.points.isNotEmpty() && it.points.all { p -> p.lat.isFinite() && p.lng.isFinite() } }
            .sortedBy { it.posNo }

    private fun validStopPos(item: VehicleUi): LatLng? {
        val p = item.stopPos ?: if (item.basis == PositionBasis.StopLevel && item.lat != null && item.lng != null) LatLng(item.lat, item.lng) else null
        return p?.takeIf { it.lat.isFinite() && it.lng.isFinite() }
    }

    private fun latestPos(chunks: List<TrackChunk>, stopPos: LatLng?): LatLng? = chunks.lastOrNull()?.points?.last() ?: stopPos

    companion object {
        /** Retention of a vehicle the response no longer lists (web `GRACE_MS`). */
        const val GRACE_ROUTE_MS = 8_000L
        const val GRACE_AROUND_MS = 6_000L
        const val GRACE_NEIGHBOR_MS = 6_000L
        /** Retention of a followed or ridden bus the route response confirms absent (web `FOLLOW_LOST_MS`). */
        const val FOLLOW_LOST_MS = 45_000L
        /** Unlisted vehicles are dropped after this long whatever the response says. */
        const val EXPIRE_MS = 90_000L
        const val KEEP_IN_CIRCLE_MS = 15_000L
        const val BUFFER_SEC = 2.0
        const val MAX_QUEUE = 400
        const val KEEP_ON_OVERFLOW = 60
        const val HEADING_LOOKAHEAD = 8
        const val STOP_TWEEN_MS = 1_000L
        const val TAIL_M = 30.0
        const val TAIL_PX = 56.0
        const val TAIL_MS = 20_000L
        private const val TRAIL_STEP_M = 1.5

        internal fun clamp(x: Double, lo: Double, hi: Double) = min(hi, max(lo, x))

        /** Web `bearing`: degrees clockwise from north, null for identical points. */
        internal fun bearing(a: LatLng, b: LatLng): Double? {
            val dx = (b.lng - a.lng) * cos(a.lat * PI / 180)
            val dy = b.lat - a.lat
            if (abs(dx) < 1e-9 && abs(dy) < 1e-9) return null
            return (atan2(dx, dy) * 180 / PI + 360) % 360
        }

        /** Web `distM` (haversine, metres). */
        internal fun distM(a: LatLng, b: LatLng): Double {
            val rad = PI / 180
            val dLat = (b.lat - a.lat) * rad
            val dLng = (b.lng - a.lng) * rad
            val h = sin(dLat / 2) * sin(dLat / 2) + cos(a.lat * rad) * cos(b.lat * rad) * sin(dLng / 2) * sin(dLng / 2)
            return 12742000 * asin(sqrt(h))
        }
    }
}

