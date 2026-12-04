package net.hanggok.dgbus.live

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.buildJsonObject

/** The v1 chunk window: a vehicle keeps at most this many `chunks`. */
const val CHUNK_WINDOW = 4

/**
 * Outcome of one received message.
 *
 * [changedIds]: subscriptions whose view changed. [resubscribe]: a `sub` the caller must send (a gap or a
 * repeat was detected). The reducer already registered it as pending, so the caller must NOT pass it to
 * [ReducerSet.onSend] again. The caller may delay it to honour the "one resync per subscription per second"
 * rule, but must not drop it: the subscription ignores everything until the answering snap arrives.
 */
class ReduceResult(
    val changedIds: Set<String>,
    val resubscribe: SubMsg?,
    /** The server refused the `sub` that was meant to resync a stale subscription (it is still stale). */
    val resyncRefused: Boolean = false,
) {
    companion object {
        val None = ReduceResult(emptySet(), null)
    }
}

internal data class Pending(val gen: Long, val target: SubTarget)

/** State of one subscription: `{gen, seq, kind, meta, items, confirmed, stale, pending}` of protocol.md. */
class SubReducer internal constructor(val id: String) {
    var gen: Long = -1
        private set
    var seq: Long = -1
        internal set
    var kind: String? = null
        private set
    var confirmed: Boolean = false
        private set
    var stale: Boolean = false
        internal set
    var target: SubTarget? = null
        private set
    internal var pending: Pending? = null

    private var meta: MutableMap<String, JsonElement> = LinkedHashMap()
    private var items: MutableMap<String, JsonObject> = LinkedHashMap()

    /** Stop subscriptions have no reducer: their snap is the whole response. */
    private var raw: JsonObject? = null
    private var cached: JsonObject? = null

    val pendingGen: Long? get() = pending?.gen

    internal fun install(m: Snap, answersPending: Boolean) {
        gen = m.gen
        seq = m.seq
        kind = m.kind
        confirmed = true
        stale = false
        if (m.kind == "stop") {
            raw = m.data
            meta = LinkedHashMap()
            items = LinkedHashMap()
        } else {
            raw = null
            val newMeta = LinkedHashMap<String, JsonElement>()
            val newItems = LinkedHashMap<String, JsonObject>()
            for ((k, v) in m.data) {
                if (k == "vehicles") {
                    for (item in (v as? JsonArray).orEmpty()) {
                        val obj = item as? JsonObject ?: continue
                        val vid = (obj["id"] as? JsonPrimitive)?.content ?: continue
                        newItems[vid] = obj
                    }
                } else {
                    newMeta[k] = v
                }
            }
            meta = newMeta
            items = newItems
        }
        cached = null
        if (answersPending) {
            target = pending?.target
            pending = null
        }
    }

    internal fun applyStatus(m: Status) {
        meta["updatedAt"] = m.updatedAt
        meta["mode"] = JsonPrimitive(m.mode)
        meta["message"] = JsonPrimitive(m.message)
        setOrDelete("branches", m.branches)
        setOrDelete("radius", m.radius)
        setOrDelete("refreshing", m.refreshing?.let { JsonPrimitive(it) })
        cached = null
    }

    internal fun applyDelta(m: Delta) {
        meta["updatedAt"] = m.updatedAt
        for (v in m.add.orEmpty()) {
            val vid = (v["id"] as? JsonPrimitive)?.content ?: continue
            items[vid] = v
        }
        for (u in m.upd.orEmpty()) {
            val old = items[u.id] ?: continue // an update of a vehicle we never saw: nothing to patch
            items[u.id] = patch(old, u)
        }
        for (vid in m.del.orEmpty()) items.remove(vid)
        cached = null
    }

    private fun setOrDelete(key: String, value: JsonElement?) {
        if (value != null) meta[key] = value else meta.remove(key)
    }

    private fun patch(old: JsonObject, u: VehicleUpdate): JsonObject {
        val item = LinkedHashMap<String, JsonElement>(old)
        if (u.reset == true) {
            item["chunks"] = JsonArray(u.chunks.orEmpty())
        } else if (u.chunks != null) {
            val current = (item["chunks"] as? JsonArray).orEmpty()
            item["chunks"] = JsonArray((current + u.chunks).takeLast(CHUNK_WINDOW))
        }
        u.fields?.let { item.putAll(it) }
        u.unset?.forEach { item.remove(it) }
        return JsonObject(item)
    }

    /** `{...meta, vehicles: [...]}`, the exact v1 response; null before the first snap. */
    internal fun view(): JsonObject? {
        if (!confirmed) return null
        raw?.let { return it }
        cached?.let { return it }
        var list = items.values.toList()
        if (kind == "area" || kind == "nearby") {
            // stable sort, the order v1 sends; vehicles without distM go last
            list = list.sortedBy { (it["distM"] as? JsonPrimitive)?.doubleOrNull ?: Double.MAX_VALUE }
        }
        val built = buildJsonObject {
            for ((k, v) in meta) put(k, v)
            put("vehicles", JsonArray(list))
        }
        cached = built
        return built
    }
}

private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()

/**
 * All subscription reducers of one connection. Pure: no I/O, no clocks, no threads. It follows the
 * normative client reducer of protocol.md literally.
 *
 * Call [onSend] for every `sub` the client sends and [onUnsub] for every `unsub`; feed every server
 * message to [onReceive]; read the v1 response of a subscription with [view].
 */
class ReducerSet(initialGen: Long = 0) {
    private val subs = LinkedHashMap<String, SubReducer>()
    private var lastGen = initialGen

    /** The highest generation handed out or sent so far. */
    fun lastGen(): Long = lastGen

    /** A fresh generation (a counter shared by all subscriptions). */
    fun nextGen(): Long = ++lastGen

    fun onSend(sub: SubMsg) {
        if (sub.gen > lastGen) lastGen = sub.gen
        val entry = subs.getOrPut(sub.id) { SubReducer(sub.id) }
        entry.pending = Pending(sub.gen, sub.target)
    }

    fun onUnsub(id: String) {
        subs.remove(id)
    }

    /**
     * [fallbackTarget] supplies the target of a subscription id when the reducer itself does not know one
     * (a gap resync needs a target); the hub passes the handle's current target.
     */
    fun onReceive(msg: ServerMessage, fallbackTarget: ((String) -> SubTarget?)? = null): ReduceResult = when (msg) {
        is Snap -> onSnap(msg)
        is Delta -> onPush(msg.id, msg.gen, msg.seq, fallbackTarget) { it.applyDelta(msg) }
        is Status -> onPush(msg.id, msg.gen, msg.seq, fallbackTarget) { it.applyStatus(msg) }
        is ErrorMsg -> onError(msg)
        is Hello, is Pong, is UnknownMessage -> ReduceResult.None
    }

    private fun onSnap(m: Snap): ReduceResult {
        val sub = subs[m.id] ?: return ReduceResult.None // unknown id: never resync
        val pending = sub.pending
        val answersPending = pending != null && m.gen == pending.gen
        val serverSnap = sub.confirmed && m.gen == sub.gen && m.reason != "sub"
        if (!answersPending && !serverSnap) return ReduceResult.None // stale generation
        sub.install(m, answersPending)
        return ReduceResult(setOf(m.id), null)
    }

    private fun onPush(
        id: String,
        gen: Long,
        seq: Long,
        fallbackTarget: ((String) -> SubTarget?)?,
        apply: (SubReducer) -> Unit,
    ): ReduceResult {
        val sub = subs[id] ?: return ReduceResult.None
        if (!sub.confirmed || gen != sub.gen || sub.stale) return ReduceResult.None
        if (seq != sub.seq + 1) {
            // gap or repeat: keep the old view, ask for a fresh snap with a fresh gen. Stale is only set once a
            // target is known, so a subscription never ends up ignoring pushes without a resync on its way.
            val target = sub.pending?.target ?: sub.target ?: fallbackTarget?.invoke(id) ?: return ReduceResult.None
            sub.stale = true
            val fresh = nextGen()
            sub.pending = Pending(fresh, target)
            return ReduceResult(emptySet(), SubMsg(id, fresh, target))
        }
        sub.seq = seq
        apply(sub)
        return ReduceResult(setOf(id), null)
    }

    private fun onError(m: ErrorMsg): ReduceResult {
        val id = m.id ?: return ReduceResult.None
        val gen = m.gen ?: return ReduceResult.None
        val sub = subs[id] ?: return ReduceResult.None
        val pending = sub.pending
        if (pending == null || gen != pending.gen) return ReduceResult.None
        sub.pending = null
        if (!sub.confirmed) {
            subs.remove(id)
            return ReduceResult(setOf(id), null)
        }
        return if (sub.stale) ReduceResult(emptySet(), null, resyncRefused = true) else ReduceResult.None
    }

    /**
     * A fresh resync `sub` for [id] (a refused resync, or a frame that did not decode): new generation, the
     * subscription stays stale until the answering snap arrives. Null when [id] is unknown or has no target.
     * The result is registered as pending; do not pass it to [onSend].
     */
    fun resync(id: String, fallbackTarget: SubTarget? = null): SubMsg? {
        val sub = subs[id] ?: return null
        val target = sub.pending?.target ?: sub.target ?: fallbackTarget ?: return null
        if (sub.confirmed) sub.stale = true
        val fresh = nextGen()
        sub.pending = Pending(fresh, target)
        return SubMsg(id, fresh, target)
    }

    /** The v1 response object of a subscription (`{...meta, vehicles: [...]}`); null until its first snap. */
    fun view(id: String): JsonObject? = subs[id]?.view()

    fun contains(id: String): Boolean = subs.containsKey(id)

    /** The generation of the unanswered `sub` of [id], if any. */
    fun pendingGen(id: String): Long? = subs[id]?.pendingGen

    /** `snap.kind` of the confirmed state of [id]. */
    fun kind(id: String): String? = subs[id]?.kind

    fun isStale(id: String): Boolean = subs[id]?.stale == true

    fun ids(): Set<String> = subs.keys.toSet()
}
