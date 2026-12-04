package net.hanggok.dgbus.store

import kotlin.math.floor

/** Fix older than this is no longer live (web `LIVE_SEC`). */
const val GPS_LIVE_SEC = 10

/** Fix older than this is lost: the marker hides (web `LOST_SEC`). */
const val GPS_LOST_SEC = 30

private const val DAY_SEC = 86_400L
private const val KST_OFFSET_SEC = 9 * 3_600L

/** Age of the newest GPS fix in seconds (KST `gpsTm` "HHMMSS" against [nowMs]); null for stop-level or unknown. */
fun VehicleUi.ageSec(nowMs: Long): Int? {
    if (basis == PositionBasis.StopLevel) return null
    val t = gpsTm ?: return null
    if (t.length < 6) return null
    val h = t.substring(0, 2).toIntOrNull() ?: return null
    val m = t.substring(2, 4).toIntOrNull() ?: return null
    val s = t.substring(4, 6).toIntOrNull() ?: return null
    val fix = h * 3_600L + m * 60 + s
    val nowSec = floorMod(floor(nowMs / 1000.0).toLong() + KST_OFFSET_SEC, DAY_SEC)
    val age = floorMod(nowSec - fix, DAY_SEC)
    // A fix "from the future" (more than half a day old after wrapping) is treated as unknown.
    return if (age > DAY_SEC / 2) null else age.toInt()
}

private fun floorMod(a: Long, b: Long): Long = ((a % b) + b) % b

/** Fix class (web `freshness`): <=10 s Live, <=30 s Delayed, else Lost; StopLevel when the position is the last stop. */
fun VehicleUi.freshness(nowMs: Long): Freshness {
    if (basis == PositionBasis.StopLevel) return Freshness.StopLevel
    val age = ageSec(nowMs)
    return when {
        age == null || age <= GPS_LIVE_SEC -> Freshness.Live
        age <= GPS_LOST_SEC -> Freshness.Delayed
        else -> Freshness.Lost
    }
}

/** Map label "{plate||vhcNo}{ 저상}". */
fun VehicleUi.markerLabel(): String =
    (plate.ifBlank { vhcNo.orEmpty() }) + if (lowFloor == true) " 저상" else ""
