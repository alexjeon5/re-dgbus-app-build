package net.hanggok.dgbus.store

import net.hanggok.dgbus.model.LatLng
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.PI

/*
 * The stop/bus list of the route screen (web `route-panel.js renderStopList`), as a pure function.
 * Buses sit between the stops they run through; with several branches the list is either merged
 * (core stops + folded forks) or shows one representative branch.
 */

/** One branch with its stops and official line per direction. */
internal class BranchInfo(
    val routeId: String,
    val stops: Map<String, List<RouteStopUi>>,
    val lines: Map<String, List<List<LatLng>>>,
    val roundTrip: Boolean = false,
)

/** The representative branch chosen once for a direction (kept until the inputs change). */
internal data class RepChoice(val dir: String, val routeId: String)

internal class NearStop(val i: Int, val d: Double)

internal class RouteListInput(
    val dir: String?,
    val circular: Boolean,
    val infos: List<BranchInfo>,
    /** routeId -> label shown for the branch ("" when unknown). */
    val labels: Map<String, String>,
    val branchCount: Int,
    val vehicles: List<VehicleUi>,
    val branchAll: Boolean,
    val listBranchId: String?,
    val forkOpen: Set<String>,
    val followedId: String?,
    val rideTargetBsId: String? = null,
    val me: LatLng?,
    val tripCounts: Map<String, Int> = emptyMap(),
    val rep: RepChoice? = null,
    val nowMs: Long,
)

internal class RouteListResult(
    val rows: List<RouteListRowUi>,
    /** The stops the rows list (core stops when merged). */
    val stops: List<RouteStopUi>,
    /** Buses placed on [stops] (seq already moved to the merged/shown list). */
    val mine: List<VehicleUi>,
    val near: NearStop?,
    val listBranchId: String?,
    val rep: RepChoice?,
    val repNote: String,
    val passedBefore: Int,
)

// ---- same-segment order ----

internal class LineIndex(val lat: DoubleArray, val lng: DoubleArray, val cum: DoubleArray)

/** One chained line with cumulative meters; null when it has fewer than two usable points. */
internal fun buildLineIndex(parts: List<List<LatLng>>?): LineIndex? {
    if (parts == null) return null
    val la = ArrayList<Double>()
    val ln = ArrayList<Double>()
    val cum = ArrayList<Double>()
    for (part in parts) for (p in part) {
        if (!p.lat.isFinite() || !p.lng.isFinite()) continue
        cum += if (la.isEmpty()) 0.0 else cum.last() + distM(la.last(), ln.last(), p.lat, p.lng)
        la += p.lat
        ln += p.lng
    }
    return if (la.size >= 2) LineIndex(la.toDoubleArray(), ln.toDoubleArray(), cum.toDoubleArray()) else null
}

private fun nearestVertex(idx: LineIndex, lat: Double, lng: Double, from: Int, to: Int): Int {
    val k = cos(lat * PI / 180)
    var best = -1
    var bd = Double.POSITIVE_INFINITY
    for (i in from..to) {
        val dy = idx.lat[i] - lat
        val dx = (idx.lng[i] - lng) * k
        val d = dx * dx + dy * dy
        if (d < bd) { bd = d; best = i }
    }
    return best
}

/**
 * Orders buses sharing one leg (previous stop ~ next stop): the one nearest the previous stop first.
 * Uses the route line's progress when [line] covers the leg, else the straight-line ratio. Buses
 * without a position come first, equal keys keep their order. The input is not changed.
 */
internal fun orderBySegment(buses: List<VehicleUi>, prev: RouteStopUi?, next: RouteStopUi?, line: List<List<LatLng>>? = null): List<VehicleUi> {
    if (buses.size < 2 || next == null) return buses
    val idx = if (line != null && prev != null) buildLineIndex(line) else null
    var iPrev = -1
    var iNext = -1
    if (idx != null && prev != null) {
        iPrev = nearestVertex(idx, prev.lat, prev.lng, 0, idx.lat.size - 1)
        iNext = nearestVertex(idx, next.lat, next.lng, iPrev, idx.lat.size - 1)
        if (!(iNext > iPrev && idx.cum[iNext] > idx.cum[iPrev])) { iPrev = -1; iNext = -1 }
    }
    fun key(v: VehicleUi): Double {
        val la = v.lat
        val ln = v.lng
        if (la == null || ln == null) return Double.NEGATIVE_INFINITY
        if (iPrev >= 0 && idx != null) {
            val ib = nearestVertex(idx, la, ln, iPrev, iNext)
            return (idx.cum[ib] - idx.cum[iPrev]) / (idx.cum[iNext] - idx.cum[iPrev])
        }
        val dn = distM(la, ln, next.lat, next.lng)
        if (prev == null) return -dn
        val dp = distM(la, ln, prev.lat, prev.lng)
        return if (dp + dn > 0) dp / (dp + dn) else 0.0
    }
    return buses.withIndex().map { Triple(it.value, it.index, key(it.value)) }
        .sortedWith { a, b -> if (a.third == b.third) a.second - b.second else if (a.third < b.third) -1 else 1 }
        .map { it.first }
}

// ---- branch choice ----

private fun branchInputs(infos: List<BranchInfo>, dir: String, labels: Map<String, String>) =
    infos.map { MergeBranch(it.routeId, labels[it.routeId]?.takeIf { l -> l.isNotEmpty() } ?: it.routeId, it.stops[dir].orEmpty()) }

/**
 * Representative branch: most official trips a day, else most running buses, else most stops. Chosen
 * once ([RouteListResult.rep]) when there is something to decide on; until then it is not kept.
 */
internal fun representativeBranch(infos: List<BranchInfo>, dir: String, tripCounts: Map<String, Int>, vehicles: List<VehicleUi>, cache: RepChoice?): Pair<BranchInfo, RepChoice?> {
    if (cache != null && cache.dir == dir) return (infos.firstOrNull { it.routeId == cache.routeId } ?: infos[0]) to cache
    val live = HashMap<String, Int>()
    for (v in vehicles) live[v.routeId.toString()] = (live[v.routeId.toString()] ?: 0) + 1
    val best = infos.sortedWith { a, b ->
        val t = (tripCounts[b.routeId] ?: 0) - (tripCounts[a.routeId] ?: 0)
        if (t != 0) t else {
            val l = (live[b.routeId] ?: 0) - (live[a.routeId] ?: 0)
            if (l != 0) l else b.stops[dir].orEmpty().size - a.stops[dir].orEmpty().size
        }
    }.first()
    val sticky = if (tripCounts.isNotEmpty() || live.isNotEmpty()) RepChoice(dir, best.routeId) else null
    return best to sticky
}

private fun busBranchText(v: VehicleUi, inp: RouteListInput): String =
    if (inp.branchCount < 2) "" else inp.labels[v.routeId]?.replace('-', '‑').orEmpty()

private fun emptyResult(inp: RouteListInput, listId: String?) =
    RouteListResult(emptyList(), emptyList(), emptyList(), null, listId, inp.rep, "", -1)

// ---- the list ----

internal fun buildRouteList(inp: RouteListInput): RouteListResult {
    val dir = inp.dir ?: return emptyResult(inp, inp.listBranchId)
    val infos = inp.infos.filter { it.stops[dir].orEmpty().isNotEmpty() }
    val merging = inp.branchAll && infos.size > 1
    val plan = if (merging) planMerge(branchInputs(infos, dir, inp.labels)) else null
    var rep = inp.rep
    var repInfo: BranchInfo? = null
    if (merging && plan == null) {
        val (r, c) = representativeBranch(infos, dir, inp.tripCounts, inp.vehicles, inp.rep)
        repInfo = r
        rep = c ?: inp.rep
    }
    val wantedId = repInfo?.routeId ?: inp.listBranchId
    val info = infos.firstOrNull { it.routeId == wantedId } ?: infos.firstOrNull() ?: return emptyResult(inp, wantedId)
    val listId = info.routeId
    val stops = plan?.core ?: info.stops.getValue(dir)
    val inDir = { v: VehicleUi -> inp.circular || v.moveDir == dir }

    val forkBuses = HashMap<Int, MutableList<Pair<VehicleUi, MergeLoc.Fork>>>()
    val mine = mutableListOf<VehicleUi>()
    if (plan != null) {
        val unplaced = mutableListOf<VehicleUi>()
        for (v in inp.vehicles) {
            if (!inDir(v)) continue
            val loc = v.seq?.let { plan.locate[v.routeId.toString()]?.get(it) }
            when (loc) {
                null -> unplaced += v
                is MergeLoc.Core -> mine += v.copy(seq = plan.core[loc.k].seq)
                is MergeLoc.Fork -> forkBuses.getOrPut(loc.g) { mutableListOf() } += v to loc
            }
        }
        mine += unplaced
    } else {
        for (v in inp.vehicles) {
            if (inDir(v) && (inp.infos.size < 2 || v.routeId == info.routeId)) mine += v
        }
        if (inp.branchAll && inp.infos.size > 1) {
            for (v in inp.vehicles) {
                if (!inDir(v) || v.routeId == info.routeId) continue
                val own = inp.infos.firstOrNull { it.routeId == v.routeId }
                val ownStop = own?.stops?.get(v.moveDir.orEmpty())?.firstOrNull { it.seq == v.seq && v.seq != null }
                val here = ownStop?.bsId?.let { id -> stops.firstOrNull { it.bsId == id } }
                if (here != null) mine += v.copy(seq = here.seq)
            }
        }
    }
    val before = LinkedHashMap<Int, MutableList<VehicleUi>>()
    val after = LinkedHashMap<Int, MutableList<VehicleUi>>()
    val seqs = stops.map { it.seq }.toSet()
    for (v in mine) {
        val seq = v.seq
        if (seq == null || seq !in seqs) continue
        (if (v.seqKind == SeqKind.At) after else before).getOrPut(seq) { mutableListOf() } += v
    }
    var near: NearStop? = null
    if (inp.me != null) stops.forEachIndexed { i, s ->
        val d = distM(inp.me.lat, inp.me.lng, s.lat, s.lng)
        if (near == null || d < near!!.d) near = NearStop(i, d)
    }
    val nearStop = near

    val fv = mine.firstOrNull { it.id == inp.followedId }
    val fp = if (fv != null && routeFreshness(fv, inp.nowMs) != Freshness.Lost) busIndex(fv, stops) else null
    val passedBefore = if (fp == null) -1 else if (fp == kotlin.math.floor(fp)) fp.toInt() else ceil(fp).toInt()
    var seenFollowed = false
    val rows = mutableListOf<RouteListRowUi>()

    fun busRow(v: VehicleUi, shown: List<RouteStopUi>, nearForRow: NearStop?, nextIdx: Int?, aboveFollowed: Boolean): RouteListRowUi.Bus {
        val followed = v.id == inp.followedId
        return RouteListRowUi.Bus(
            vehicle = v,
            followed = followed,
            passedBehind = busRowPassed(nextIdx, passedBefore, followed, aboveFollowed),
            meta = busMeta(v, busBranchText(v, inp), inp.me, inp.nowMs),
            toMeText = toMeText(v, shown, nearForRow),
        )
    }
    fun appendBus(v: VehicleUi, nextIdx: Int?) {
        rows += busRow(v, stops, nearStop, nextIdx, fp != null && !seenFollowed)
        if (v.id == inp.followedId) seenFollowed = true
    }
    fun forkRows(g: Int) {
        val groups = plan?.forks?.getOrNull(g).orEmpty()
        if (groups.isEmpty()) return
        val buses = forkBuses[g].orEmpty()
        val key = "$dir|$g"
        val open = key in inp.forkOpen || buses.any { it.first.id == inp.followedId }
        val nStops = groups.sumOf { it.stops.size }
        rows += RouteListRowUi.ForkHead(key, open, "갈래 ${groups.size}개 · 정류장 ${nStops}개", buses.size)
        if (!open) return
        for (grp in groups) {
            rows += RouteListRowUi.ForkBranch(grp.label)
            val mineHere = buses.filter { it.first.routeId == grp.routeId }
            grp.stops.forEachIndexed { a, s ->
                for ((v, loc) in mineHere) if (loc.at == a && v.seqKind != SeqKind.At) rows += busRow(v, grp.stops, null, null, false)
                rows += RouteListRowUi.Stop(s, passed = false, nearMe = false, rideTarget = false, distText = null)
                for ((v, loc) in mineHere) if (loc.at == a && v.seqKind == SeqKind.At) rows += busRow(v, grp.stops, null, null, false)
            }
        }
    }

    val lines = if (plan != null) null else info.lines[dir]
    stops.forEachIndexed { i, s ->
        if (plan != null) forkRows(i)
        for (v in orderBySegment(before[s.seq].orEmpty(), stops.getOrNull(i - 1), s, lines)) appendBus(v, i)
        val isNear = nearStop != null && nearStop.i == i
        val isTarget = inp.rideTargetBsId != null && s.bsId == inp.rideTargetBsId
        val here = after[s.seq].orEmpty().map { it.id }
        val next = before[s.seq].orEmpty().map { it.id }
        val shown = s.copy(passed = i < passedBefore, vehicleHere = here.isNotEmpty(), vehicleNext = next.isNotEmpty(), hereIds = here, nextIds = next)
        rows += RouteListRowUi.Stop(shown, passed = i < passedBefore, nearMe = isNear, rideTarget = isTarget, distText = if (isNear && !isTarget) fmtDistText(nearStop!!.d) else null)
        for (v in after[s.seq].orEmpty()) appendBus(v, if (i + 1 < stops.size) i + 1 else null)
    }
    if (plan != null) forkRows(stops.size)

    var repNote = ""
    if (repInfo != null && !identicalStops(branchInputs(infos, dir, inp.labels))) {
        val label = inp.labels[repInfo.routeId].orEmpty()
        val trips = inp.tripCounts[repInfo.routeId]
        repNote = "대표 가지노선 $label" + (if (trips != null && trips > 0) " (하루 ${trips}회)" else "") + " 기준"
    }
    return RouteListResult(rows, stops, mine, nearStop, listId, rep, repNote, passedBefore)
}
