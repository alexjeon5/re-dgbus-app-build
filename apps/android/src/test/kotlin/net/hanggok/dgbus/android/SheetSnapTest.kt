package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.ui.SnapSet
import net.hanggok.dgbus.android.ui.nextSnapIndex
import net.hanggok.dgbus.android.ui.settleSnapIndex
import org.junit.Assert.assertEquals
import org.junit.Test

class SheetSnapTest {
    private val fractions = listOf(0.30f, 0.42f, 0.62f, 0.88f)

    @Test
    fun heightsFollowFractionsAndPeekMinimum() {
        val set = SnapSet(fractions, totalPx = 1000f, minPeekPx = 360f)
        assertEquals(listOf(360f, 420f, 620f, 880f), set.heights)
        assertEquals(listOf(360f, 420f, 620f, 880f), set.snaps)
    }

    @Test
    fun snapsCollapseWhenThePeekMinimumEatsTheLowestFractions() {
        // 0.30 and 0.42 of 800 px are 240/336, both below the 400 px peek: one snap, so a tap never sits still.
        val set = SnapSet(fractions, totalPx = 800f, minPeekPx = 400f)
        assertEquals(listOf(400f, 400f, 496f, 704f), set.heights)
        assertEquals(listOf(400f, 496f, 704f), set.snaps)
        assertEquals(0, set.snapIndexOf(0))
        assertEquals(0, set.snapIndexOf(1))
        assertEquals(1, set.snapIndexOf(2))
        assertEquals(2, set.snapIndexOf(3))
        // The caller index of a settled snap is the first caller snap at that height.
        assertEquals(0, set.callerIndexOf(0))
        assertEquals(2, set.callerIndexOf(1))
        assertEquals(3, set.callerIndexOf(2))
    }

    @Test
    fun heightsNeverExceedTheAvailableHeight() {
        val set = SnapSet(listOf(0.5f, 1.4f), totalPx = 500f, minPeekPx = 0f)
        assertEquals(listOf(250f, 500f), set.heights)
    }

    @Test
    fun tapCyclesThroughDistinctSnapsAndWraps() {
        val set = SnapSet(fractions, totalPx = 800f, minPeekPx = 400f)
        var caller = 0
        val visited = mutableListOf<Int>()
        repeat(4) {
            caller = set.callerIndexOf(nextSnapIndex(set.snapIndexOf(caller), set.snaps.size))
            visited += caller
        }
        assertEquals(listOf(2, 3, 0, 2), visited)
    }

    @Test
    fun dragSettlesOnNearestOrFlingsOneSnap() {
        val snaps = listOf(300f, 430f, 620f, 880f)
        assertEquals(1, settleSnapIndex(snaps, 450f, 0f))
        assertEquals(2, settleSnapIndex(snaps, 450f, -1200f))
        assertEquals(1, settleSnapIndex(snaps, 450f, 1200f))
        assertEquals(3, settleSnapIndex(snaps, 880f, -3000f))
        assertEquals(0, settleSnapIndex(snaps, 300f, 3000f))
        assertEquals(0, settleSnapIndex(emptyList(), 100f, 0f))
    }

    @Test
    fun outOfRangeCallerIndexIsClamped() {
        val set = SnapSet(fractions, totalPx = 1000f, minPeekPx = 0f)
        assertEquals(set.heights.last(), set.heightOf(99), 0f)
        assertEquals(set.heights.first(), set.heightOf(-3), 0f)
    }
}
