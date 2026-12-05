package net.hanggok.dgbus.stores

import net.hanggok.dgbus.store.MergeBranch
import net.hanggok.dgbus.store.MergeLoc
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.identicalStops
import net.hanggok.dgbus.store.planMerge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BranchMergeTest {
    private fun st(vararg ids: String) = ids.mapIndexed { k, id -> RouteStopUi(id, id, k + 1, 35.0, 128.0) }
    private fun br(id: String, vararg ids: String) = MergeBranch(id, id.uppercase(), st(*ids))

    @Test
    fun sharedStopsOnceAndBranchOnlyStopsFoldIntoForks() {
        val p = assertNotNull(planMerge(listOf(br("a", "1", "2", "a1", "a2", "3", "4"), br("b", "1", "2", "b1", "3", "4"))))
        assertEquals(listOf("1", "2", "3", "4"), p.core.map { it.bsId })
        assertEquals(listOf(1, 2, 3, 4), p.core.map { it.seq })
        assertEquals(2, p.forks[2].size)
        assertEquals(listOf(2, 1), p.forks[2].map { it.stops.size })
        assertEquals(MergeLoc.Fork(2, 0), p.locate.getValue("a")[3])
        assertEquals(MergeLoc.Core(3), p.locate.getValue("b")[5])
        assertEquals(listOf("A", "B"), p.forks[2].map { it.label })
    }

    @Test
    fun aLoopPassingOneStopTwiceKeepsItsOrder() {
        val p = assertNotNull(
            planMerge(listOf(br("a", "1", "2", "1", "3"), br("b", "1", "2", "1", "3"), br("c", "1", "z", "1"))),
        )
        assertEquals(listOf("1", "2", "1", "3"), p.core.map { it.bsId })
    }

    @Test
    fun littleOverlapIsNotMerged() {
        assertNull(planMerge(listOf(br("a", "1", "2", "3", "4", "5"), br("b", "9", "8", "7", "6", "5"))))
    }

    @Test
    fun identicalOrSingleBranchesAreNotMerged() {
        assertNull(planMerge(listOf(br("a", "1", "2", "3"), br("b", "1", "2", "3"))))
        assertNull(planMerge(listOf(br("a", "1", "2", "3"))))
        assertNull(planMerge(listOf(br("a", "1", "2", "3"), MergeBranch("b", "B", emptyList()))))
    }

    @Test
    fun identicalStopsComparesTheSequences() {
        assertTrue(identicalStops(listOf(br("a", "1", "2"), br("b", "1", "2"))))
        assertTrue(!identicalStops(listOf(br("a", "1", "2"), br("b", "2", "1"))))
        assertTrue(identicalStops(listOf(br("a", "1", "2"), MergeBranch("b", "B", emptyList()))))
    }

    @Test
    fun threeBranchesNeedTwoSharedToBeCore() {
        // core needs ceil(3 * .6) = 2 branches
        val p = assertNotNull(
            planMerge(listOf(br("a", "1", "2", "x", "4"), br("b", "1", "2", "y", "4"), br("c", "1", "z", "2", "4"))),
        )
        assertEquals(listOf("1", "2", "4"), p.core.map { it.bsId })
    }
}
