package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.ui.SnapSet
import net.hanggok.dgbus.android.ui.nextSnapIndex
import net.hanggok.dgbus.android.ui.SETTLE_STIFFNESS
import net.hanggok.dgbus.android.ui.projectedPosition
import net.hanggok.dgbus.android.ui.rubberBandOffset
import net.hanggok.dgbus.android.ui.rubberBandedHeight
import net.hanggok.dgbus.android.ui.settleSnapIndex
import net.hanggok.dgbus.android.ui.settleSpringDamping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    private val snaps = listOf(300f, 430f, 620f, 880f)

    @Test
    fun slowReleaseSettlesOnTheNearestSnap() {
        assertEquals(1, settleSnapIndex(snaps, 450f, 0f))
        assertEquals(2, settleSnapIndex(snaps, 560f, 0f))
        assertEquals(0, settleSnapIndex(emptyList(), 100f, 0f))
    }

    @Test
    fun projectionFollowsAppleDecelerationRate() {
        // v = 1000 px/s up: 1 px/ms * 0.998 / 0.002 = 499 px of coasting.
        assertEquals(1000f, projectedPosition(501f, 1000f), 0.01f)
        assertEquals(501f - 499f, projectedPosition(501f, -1000f), 0.01f)
    }

    @Test
    fun hardFlingCoastsPastSeveralSnaps() {
        // 450 px + 1200 px/s * 0.499 = 1049 px: the farthest snap, not just the next one.
        assertEquals(3, settleSnapIndex(snaps, 450f, -1200f))
        assertEquals(0, settleSnapIndex(snaps, 450f, 1200f))
    }

    @Test
    fun gentleFlingLandsWhereMomentumEnds() {
        // 200 px/s up from 450 projects to ~550: nearest is the 620 snap.
        assertEquals(2, settleSnapIndex(snaps, 450f, -200f))
    }

    @Test
    fun fastEnoughReleaseAlwaysMovesAtLeastOneSnap() {
        // 120 px/s is above 0.11 px/ms but projects only 60 px: nearest would stay on 430, the flick must not.
        assertEquals(1, settleSnapIndex(snaps, 435f, 0f))
        assertEquals(2, settleSnapIndex(snaps, 435f, -120f))
        assertEquals(0, settleSnapIndex(snaps, 435f, 120f))
    }

    @Test
    fun flickThresholdScalesWithDensity() {
        // The same 120 px/s is only 60 dp/s at 2x: below 110 dp/s, so it is a drag, not a flick.
        assertEquals(1, settleSnapIndex(snaps, 435f, -120f, density = 2f))
        assertEquals(2, settleSnapIndex(snaps, 435f, -240f, density = 2f))
    }

    @Test
    fun flickAtTheEndsStaysOnTheEndSnap() {
        assertEquals(3, settleSnapIndex(snaps, 880f, -3000f))
        assertEquals(0, settleSnapIndex(snaps, 300f, 3000f))
    }

    @Test
    fun rubberBandResistsAndNeverExceedsTheSpace() {
        assertEquals(0f, rubberBandOffset(-10f, 200f), 0f)
        assertEquals(0f, rubberBandOffset(50f, 0f), 0f)
        val small = rubberBandOffset(50f, 400f)
        val large = rubberBandOffset(500f, 400f)
        assertTrue(small < 50f && small > 0f)
        assertTrue(large > small && large < 400f)
        // f(x) = x*d*0.55/(d + 0.55*x)
        assertEquals(100f * 400f * 0.55f / (400f + 0.55f * 100f), rubberBandOffset(100f, 400f), 0.001f)
    }

    @Test
    fun bandedHeightIsOneToOneBetweenSnapsAndResistsPastTheEnds() {
        assertEquals(500f, rubberBandedHeight(500f, 300f, 880f, 1000f), 0f)
        val above = rubberBandedHeight(980f, 300f, 880f, 1000f)
        assertTrue(above > 880f && above < 980f)
        val below = rubberBandedHeight(200f, 300f, 880f, 1000f)
        assertTrue(below < 300f && below > 200f)
        // a sheet already full height has no room to give
        assertEquals(1000f, rubberBandedHeight(1100f, 300f, 1000f, 1000f), 0f)
    }

    @Test
    fun settleSpringBouncesOnlyAfterAFastFling() {
        assertEquals(1f, settleSpringDamping(500f, 1f), 0f)
        assertEquals(0.85f, settleSpringDamping(-1000f, 1f), 0f)
        assertEquals(1f, settleSpringDamping(-1000f, 2f), 0f)
        assertEquals(322f, SETTLE_STIFFNESS, 1f)
    }

    @Test
    fun outOfRangeCallerIndexIsClamped() {
        val set = SnapSet(fractions, totalPx = 1000f, minPeekPx = 0f)
        assertEquals(set.heights.last(), set.heightOf(99), 0f)
        assertEquals(set.heights.first(), set.heightOf(-3), 0f)
    }
}
