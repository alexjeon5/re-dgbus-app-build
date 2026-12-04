package net.hanggok.dgbus.store

/** Text helpers equal to the web `util.js`. STUB. */
object Fmt {
    fun fmtDist(m: Double): String = ""
    fun shortStop(name: String): String = name
    fun vehTypeLabel(lowFloor: Boolean?, detailed: Boolean): String = ""
    fun vehModelLabel(modelYear: Int?, model: String?): String = ""
    /** "N초 전" / "N분 전". */
    fun gpsAge(ageSec: Int?): String = ""
    fun liveStatusText(mode: LiveMode, ageSec: Int?): String = ""
}
