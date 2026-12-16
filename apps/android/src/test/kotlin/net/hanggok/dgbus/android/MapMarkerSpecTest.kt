package net.hanggok.dgbus.android

import net.hanggok.dgbus.Region
import net.hanggok.dgbus.android.ui.settleSnapIndex
import net.hanggok.dgbus.android.ui.nextSnapIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapMarkerSpecTest {
    @Test
    fun stopTiersFollowZoom() {
        assertEquals(MapStopTier.Hi, MapStopTier.of(15.0))
        assertEquals(MapStopTier.Hi, MapStopTier.of(18.2))
        assertEquals(MapStopTier.Mid, MapStopTier.of(14.9))
        assertEquals(MapStopTier.Mid, MapStopTier.of(13.0))
        assertEquals(MapStopTier.Lo, MapStopTier.of(12.9))
        assertEquals(listOf(12f, 9f, 7f), MapStopTier.entries.map { it.dotPx() })
        assertEquals(listOf(1, 2, 4), MapStopTier.entries.map { it.step })
    }

    private fun MapStopTier.dotPx() = dotDp

    @Test
    fun thinningKeepsEndsAndForcedStops() {
        assertTrue(StopDots.visible(0, end = false, forced = false, tier = MapStopTier.Lo))
        assertFalse(StopDots.visible(1, end = false, forced = false, tier = MapStopTier.Mid))
        assertTrue(StopDots.visible(2, end = false, forced = false, tier = MapStopTier.Mid))
        assertFalse(StopDots.visible(2, end = false, forced = false, tier = MapStopTier.Lo))
        assertTrue(StopDots.visible(7, end = true, forced = false, tier = MapStopTier.Lo))
        assertTrue(StopDots.visible(7, end = false, forced = true, tier = MapStopTier.Lo))
        assertTrue(StopDots.visible(7, end = false, forced = false, tier = MapStopTier.Hi))
    }

    @Test
    fun stopDotsAreSmallerThanTheBusDisc() {
        assertTrue(StopDots.route(MapStopTier.Hi, false).diameterDp < 30f)
        assertEquals(8f, StopDots.Catalog.diameterDp)
        assertEquals(18f, StopDots.Selected.diameterDp)
        assertTrue(StopDots.route(MapStopTier.Lo, false).filled)
    }

    @Test
    fun headingBucketsRoundToStep() {
        assertEquals(0, headingBucket(null))
        assertEquals(0, headingBucket(358.0))
        assertEquals(15, headingBucket(10.0))
        assertEquals(180, headingBucket(181.0))
        assertEquals(345, headingBucket(-14.0))
    }

    @Test
    fun bearingPointsNorthAndEast() {
        assertEquals(0.0, bearingDeg(35.0, 128.0, 35.01, 128.0), 0.5)
        assertEquals(90.0, bearingDeg(35.0, 128.0, 35.0, 128.01), 0.5)
    }

    @Test
    fun onlyGyeongsanMarkersDifferFromTheSignColour() {
        assertTrue(isGyeongsanMarker(Region.Gyeongsan))
        assertFalse(isGyeongsanMarker(Region.Yeongcheon))
        assertFalse(isGyeongsanMarker(Region.Daegu))
        assertFalse(isGyeongsanMarker(Region.Unknown))
    }

    @Test
    fun busAlphaByState() {
        assertEquals(1f, busAlpha(false, false, false, false))
        assertEquals(0.45f, busAlpha(true, false, false, false))
        assertEquals(0.35f, busAlpha(false, true, false, false))
        assertEquals(0.6f, busAlpha(false, false, true, false))
        assertEquals(1f, busAlpha(true, true, true, true))
    }

    @Test
    fun insetsDropAnAxisWhenLessThan120pxRemain() {
        val raw = MapInsetsPx(left = 400, top = 100, right = 0, bottom = 200)
        assertEquals(raw, effectiveInsets(raw, 1200, 900))
        assertEquals(MapInsetsPx(0, 100, 0, 200), effectiveInsets(raw, 500, 900))
        assertEquals(MapInsetsPx(400, 0, 0, 0), effectiveInsets(raw, 1200, 250))
    }

    @Test
    fun sheetSettlesOnNearestSnapOrProjectedMomentum() {
        val snaps = listOf(200f, 400f, 700f, 900f)
        assertEquals(1, settleSnapIndex(snaps, 430f, 0f))
        // a hard fling projects 750 px further: past several snaps to the end
        assertEquals(3, settleSnapIndex(snaps, 430f, -1500f))
        assertEquals(0, settleSnapIndex(snaps, 430f, 1500f))
        // a light flick moves one snap even though its projection stays near
        assertEquals(2, settleSnapIndex(snaps, 430f, -150f))
        assertEquals(1, settleSnapIndex(snaps, 430f, 150f))
        assertEquals(0, settleSnapIndex(snaps, 300f, 1500f))
        assertEquals(3, settleSnapIndex(snaps, 900f, -2000f))
        assertEquals(0, nextSnapIndex(3, 4))
        assertEquals(2, nextSnapIndex(1, 4))
    }
}
