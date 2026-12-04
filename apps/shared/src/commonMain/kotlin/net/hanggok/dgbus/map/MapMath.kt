package net.hanggok.dgbus.map

import kotlin.math.pow

/** Pixel insets of the part of the map covered by panels/sheets. */
data class MapInsets(val top: Double = 0.0, val right: Double = 0.0, val bottom: Double = 0.0, val left: Double = 0.0)

data class VisibleArea(val lat: Double, val lng: Double, val radiusM: Double)

enum class StopTier(val minZoom: Int, val step: Int, val dotPx: Int) { Hi(15, 1, 12), Mid(13, 2, 9), Lo(0, 4, 7) }

object MapDefaults {
    const val CENTER_LAT = 35.8714
    const val CENTER_LNG = 128.6014
    const val ZOOM = 13.0
    const val CAT_MIN_ZOOM = 15
    const val CAT_MAX_MARKERS = 700
    const val STOP_LABEL_ZOOM = 17
    const val TAIL_ZOOM = 14
    const val PRIORITY_RANGE_M = 1200.0
    const val PRIORITY_MAX = 40
    const val FOLLOW_MS = 700L
}

object MapMath {
    private const val MIN_VISIBLE_PX = 120.0
    private const val EQUATOR_M_PER_DEG = 111319.49

    /** Drops an axis whose remaining size would be < 120 px (web `mapInsets`). */
    fun effectiveInsets(raw: MapInsets, viewW: Double, viewH: Double): MapInsets {
        var left = maxOf(0.0, raw.left)
        var right = maxOf(0.0, raw.right)
        var top = maxOf(0.0, raw.top)
        var bottom = maxOf(0.0, raw.bottom)
        if (viewW - left - right < MIN_VISIBLE_PX) { left = 0.0; right = 0.0 }
        if (viewH - top - bottom < MIN_VISIBLE_PX) { top = 0.0; bottom = 0.0 }
        return MapInsets(top = top, right = right, bottom = bottom, left = left)
    }

    /** Web `visibleArea()`: centre of the uncovered rect, radius = half-diagonal. */
    fun visibleArea(centerLat: Double, centerLng: Double, viewW: Double, viewH: Double, insets: MapInsets, metersPerPx: Double): VisibleArea {
        val i = effectiveInsets(insets, viewW, viewH)
        val vw = maxOf(1.0, viewW - i.left - i.right)
        val vh = maxOf(1.0, viewH - i.top - i.bottom)
        val dx = i.left + vw / 2 - viewW / 2
        val dy = i.top + vh / 2 - viewH / 2
        val dLat = -dy * metersPerPx / EQUATOR_M_PER_DEG
        val cosLat = maxOf(1e-6, kotlin.math.cos(centerLat * kotlin.math.PI / 180))
        val dLng = dx * metersPerPx / (EQUATOR_M_PER_DEG * cosLat)
        val radius = kotlin.math.hypot(vw / 2, vh / 2) * metersPerPx
        return VisibleArea(centerLat + dLat, centerLng + dLng, radius)
    }

    /** Web `shifted()` offset: ((right-left)/2, (bottom-top)/2) px. */
    fun shiftOffsetPx(insets: MapInsets): Pair<Double, Double> =
        (insets.right - insets.left) / 2 to (insets.bottom - insets.top) / 2

    /** Web mercator ground resolution 156543.03 * cos(lat) / 2^zoom. */
    fun metersPerPx(zoom: Double, latDeg: Double): Double =
        156543.03 * kotlin.math.cos(latDeg * kotlin.math.PI / 180) / 2.0.pow(zoom)

    fun stopTier(zoom: Double): StopTier = when {
        zoom >= StopTier.Hi.minZoom -> StopTier.Hi
        zoom >= StopTier.Mid.minZoom -> StopTier.Mid
        else -> StopTier.Lo
    }
}
