package net.hanggok.dgbus.map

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
    /** Drops an axis whose remaining size would be < 120 px (web `mapInsets`). STUB. */
    fun effectiveInsets(raw: MapInsets, viewW: Double, viewH: Double): MapInsets = raw

    /** Web `visibleArea()`: centre of the uncovered rect, radius = half-diagonal. STUB. */
    fun visibleArea(centerLat: Double, centerLng: Double, viewW: Double, viewH: Double, insets: MapInsets, metersPerPx: Double): VisibleArea =
        VisibleArea(centerLat, centerLng, 0.0)

    /** Web `shifted()` offset: ((right-left)/2, (bottom-top)/2) px. STUB. */
    fun shiftOffsetPx(insets: MapInsets): Pair<Double, Double> = 0.0 to 0.0

    /** Web mercator ground resolution 156543.03 * cos(lat) / 2^zoom. STUB. */
    fun metersPerPx(zoom: Double, latDeg: Double): Double = 0.0

    fun stopTier(zoom: Double): StopTier = when {
        zoom >= StopTier.Hi.minZoom -> StopTier.Hi
        zoom >= StopTier.Mid.minZoom -> StopTier.Mid
        else -> StopTier.Lo
    }
}
