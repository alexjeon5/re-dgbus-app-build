package net.hanggok.dgbus.store

import kotlin.math.ceil
import kotlin.math.max

/*
 * Merge of the stop sequences of several branches (web `branch-merge.js`, pure functions).
 * Stops are aligned with an LCS, so loops that pass one stop twice stay ordered. Stops most
 * branches pass (core) form one line, the rest folds into fork groups.
 */

private const val CORE_SHARE = 0.6
private const val MIN_CORE_OF_LONGEST = 0.4
private const val MIN_CORE_OF_MERGED = 0.5

/** One branch in one direction. */
internal class MergeBranch(val routeId: String, val label: String, val stops: List<RouteStopUi>)

/** The stops one branch passes inside a fork gap. */
internal class ForkGroup(val routeId: String, val label: String, val stops: MutableList<RouteStopUi> = mutableListOf())

/** Where a stop of a branch ended up in the merged list. */
internal sealed interface MergeLoc {
    data class Core(val k: Int) : MergeLoc
    /** [g] = fork gap before the g-th core stop, [at] = index inside that branch's group. */
    data class Fork(val g: Int, val at: Int) : MergeLoc
}

/** [forks] has `core.size + 1` entries; [locate] is routeId -> original seq -> position. */
internal class MergePlan(
    val core: List<RouteStopUi>,
    val forks: List<List<ForkGroup>>,
    val locate: Map<String, Map<Int, MergeLoc>>,
)

private fun lcsPairs(a: List<String>, b: List<String>): List<Pair<Int, Int>> {
    val n = a.size
    val m = b.size
    val dp = Array(n + 1) { IntArray(m + 1) }
    for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
        dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else max(dp[i + 1][j], dp[i][j + 1])
    }
    val pairs = mutableListOf<Pair<Int, Int>>()
    var i = 0
    var j = 0
    while (i < n && j < m) {
        if (a[i] == b[j]) { pairs += i to j; i++; j++ }
        else if (dp[i + 1][j] >= dp[i][j + 1]) i++
        else j++
    }
    return pairs
}

private class Node(val stop: RouteStopUi, val by: LinkedHashMap<String, Int>)

/** Null when the branches cannot be merged (fewer than two, little overlap, or nothing differs). */
internal fun planMerge(branches: List<MergeBranch>): MergePlan? {
    val list = branches.filter { it.stops.isNotEmpty() }
    if (list.size < 2) return null
    var nodes = list[0].stops.map { Node(it, linkedMapOf(list[0].routeId to it.seq)) }
    for (br in list.drop(1)) {
        val pairs = lcsPairs(nodes.map { it.stop.bsId.toString() }, br.stops.map { it.bsId.toString() })
        val out = mutableListOf<Node>()
        var i = 0
        var j = 0
        for ((pi, pj) in pairs + (nodes.size to br.stops.size)) {
            out += nodes.subList(i, pi)
            for (s in br.stops.subList(j, pj)) out += Node(s, linkedMapOf(br.routeId to s.seq))
            if (pi < nodes.size) {
                nodes[pi].by[br.routeId] = br.stops[pj].seq
                out += nodes[pi]
            }
            i = pi + 1
            j = pj + 1
        }
        nodes = out
    }
    val need = max(2, ceil(list.size * CORE_SHARE).toInt())
    fun isCore(n: Node) = n.by.size >= need
    val coreCount = nodes.count(::isCore)
    val longest = list.maxOf { it.stops.size }
    if (coreCount == 0 || coreCount < longest * MIN_CORE_OF_LONGEST || coreCount < nodes.size * MIN_CORE_OF_MERGED || coreCount == nodes.size) return null

    val core = mutableListOf<RouteStopUi>()
    val forks = mutableListOf<MutableList<ForkGroup>>(mutableListOf())
    val locate = HashMap<String, HashMap<Int, MergeLoc>>()
    for (b in list) locate[b.routeId] = HashMap()
    val labels = list.associate { it.routeId to it.label }
    for (n in nodes) {
        if (isCore(n)) {
            val k = core.size
            core += n.stop.copy(seq = k + 1)
            for ((rid, seq) in n.by) locate.getValue(rid)[seq] = MergeLoc.Core(k)
            forks += mutableListOf<ForkGroup>()
            continue
        }
        val g = forks.size - 1
        for ((rid, seq) in n.by) {
            val grp = forks[g].firstOrNull { it.routeId == rid } ?: ForkGroup(rid, labels.getValue(rid)).also { forks[g] += it }
            locate.getValue(rid)[seq] = MergeLoc.Fork(g, grp.stops.size)
            grp.stops += n.stop
        }
    }
    return MergePlan(core, forks, locate)
}

/** True when every branch lists the same stops in the same order (nothing to merge visually). */
internal fun identicalStops(branches: List<MergeBranch>): Boolean {
    val seqs = branches.filter { it.stops.isNotEmpty() }.map { b -> b.stops.joinToString("|") { it.bsId.toString() } }
    return seqs.all { it == seqs[0] }
}
