package net.hanggok.dgbus.map

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MapMathTest {
    @Test fun tiersByZoom() {
        assertEquals(StopTier.Hi, MapMath.stopTier(15.0))
        assertEquals(StopTier.Mid, MapMath.stopTier(14.0))
        assertEquals(StopTier.Mid, MapMath.stopTier(13.0))
        assertEquals(StopTier.Lo, MapMath.stopTier(12.9))
        assertEquals(listOf(1, 2, 4), listOf(15.0, 14.0, 12.9).map { MapMath.stopTier(it).step })
        assertEquals(listOf(12, 9, 7), listOf(15.0, 14.0, 12.9).map { MapMath.stopTier(it).dotPx })
    }

    @Test fun metersPerPx() {
        assertEquals(156543.03, MapMath.metersPerPx(0.0, 0.0), 1e-6)
        assertEquals(156543.03 * cos(35.0 * Math.PI / 180) / 2048, MapMath.metersPerPx(11.0, 35.0), 1e-9)
    }

    @Test fun shiftOffset() {
        assertEquals(0.0 to 150.0, MapMath.shiftOffsetPx(MapInsets(bottom = 300.0)))
        assertEquals(-100.0 to 0.0, MapMath.shiftOffsetPx(MapInsets(left = 200.0)))
        assertEquals(10.0 to 10.0, MapMath.shiftOffsetPx(MapInsets(top = 10.0, right = 20.0, bottom = 30.0, left = 0.0)))
    }

    @Test fun insetsDroppedBelow120() {
        assertEquals(MapInsets(), MapMath.effectiveInsets(MapInsets(left = 700.0), 800.0, 1200.0))
        assertEquals(MapInsets(left = 680.0), MapMath.effectiveInsets(MapInsets(left = 680.0), 800.0, 1200.0))
        assertEquals(MapInsets(), MapMath.effectiveInsets(MapInsets(top = 100.0, bottom = 1000.0), 800.0, 1200.0))
        assertEquals(MapInsets(left = 100.0), MapMath.effectiveInsets(MapInsets(left = 100.0, top = 600.0, bottom = 600.0), 800.0, 1200.0))
    }

    @Test fun visibleAreaWithBottomSheet() {
        val lat = 35.87
        val mpp = 2.0
        val a = MapMath.visibleArea(lat, 128.6, 800.0, 1200.0, MapInsets(bottom = 300.0), mpp)
        val northM = (a.lat - lat) * 111319.49
        assertEquals(150 * mpp, northM, 0.01)
        assertEquals(128.6, a.lng, 1e-12)
        assertEquals(hypot(400.0, 450.0) * mpp, a.radiusM, 1e-6)
    }

    @Test fun visibleAreaTopSheetAndLeftPanel() {
        val top = MapMath.visibleArea(35.0, 128.0, 800.0, 1200.0, MapInsets(top = 300.0), 1.0)
        assertEquals(-150.0, (top.lat - 35.0) * 111319.49, 0.01)
        val left = MapMath.visibleArea(35.0, 128.0, 800.0, 1200.0, MapInsets(left = 300.0), 1.0)
        assertEquals(150.0, (left.lng - 128.0) * 111319.49 * cos(35.0 * Math.PI / 180), 0.01)
        assertEquals(35.0, left.lat, 1e-12)
        assertEquals(hypot(250.0, 600.0), left.radiusM, 1e-6)
    }

    @Test fun visibleAreaDegenerateInsetIgnored() {
        val full = MapMath.visibleArea(35.0, 128.0, 800.0, 1200.0, MapInsets(), 1.0)
        val dropped = MapMath.visibleArea(35.0, 128.0, 800.0, 1200.0, MapInsets(left = 750.0), 1.0)
        assertEquals(full, dropped)
        assertTrue(abs(full.radiusM - hypot(400.0, 600.0)) < 1e-6)
    }
}
