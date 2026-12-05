package net.hanggok.dgbus.store

import kotlin.math.floor
import kotlin.math.max

/** Text helpers equal to the web `util.js` and the status text of `route-panel.js`. */
object Fmt {
    private val STOP_TAG = Regex("""\s*\(종점\)\s*""")
    private val SPACES = Regex("""\s+""")

    /** `fmtDist`: under 1 km in steps of 10 m (at least "10m"), else one decimal "1.2km". */
    fun fmtDist(m: Double): String =
        if (m < 1000) "${max(10L, floor(m / 10 + 0.5).toLong() * 10)}m" else "${toFixed1(m / 1000)}km"

    /** Drops the "(종점)" tag for narrow places. */
    fun shortStop(name: String): String = name.replace(STOP_TAG, " ").replace(SPACES, " ").trim()

    /** `vehTypeLabel`: "저상" / "일반" / "" (unknown). The standard-bus text shows only with the detailed-type layer on ([detailed]). */
    fun vehTypeLabel(lowFloor: Boolean?, detailed: Boolean = false): String = when (lowFloor) {
        true -> "저상"
        false -> if (detailed) "일반" else ""
        null -> ""
    }

    /** `vehModelLabel`: "24년식 · 모델명", either part may be missing. */
    fun vehModelLabel(modelYear: Int?, model: String?): String {
        val m = model?.trim().orEmpty()
        val y = if (modelYear != null && modelYear in 1900..2099) (modelYear % 100).toString().padStart(2, '0') + "년식" else ""
        return listOf(y, m).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** "N초 전" (at least 1), "" when unknown. */
    fun gpsAge(ageSec: Int?): String = if (ageSec == null) "" else "${max(1, ageSec)}초 전"

    /** `MODE_LABEL` of the route panel plus " · N초 전" while precise. */
    fun liveStatusText(mode: LiveMode, ageSec: Int?): String {
        val label = when (mode) {
            LiveMode.Precise -> "실시간"
            LiveMode.Fallback -> "공식 대체 위치"
            LiveMode.Stop -> "정류장 단위 위치"
            LiveMode.Error -> "연결 오류"
            else -> "조회 중"
        }
        return if (mode == LiveMode.Precise && ageSec != null) "$label · ${gpsAge(ageSec)}" else label
    }

    /** JS `Number.toFixed(1)` for 1 <= x < 2^40: rounds the exact binary value, ties away from zero. */
    private fun toFixed1(x: Double): String {
        val bits = x.toRawBits()
        val shift = 1075 - ((bits ushr 52) and 0x7FF).toInt()  // x = mant / 2^shift
        val mant = (bits and 0xFFFFFFFFFFFFFL) or (1L shl 52)
        val scaled = mant * 10
        var n = scaled shr shift
        val rest = scaled and ((1L shl shift) - 1)
        if (rest * 2 >= (1L shl shift)) n++
        return "${n / 10}.${n % 10}"
    }
}
