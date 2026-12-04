package net.hanggok.dgbus.store

/** Map/list display toggles, defaults equal the web `layers`. Persisted as JSON under the settings key `layers`. */
data class MapLayers(
    val stops: Boolean = true, val names: Boolean = false, val nearby: Boolean = true, val followMe: Boolean = false,
    val tail: Boolean = true, val strip: Boolean = false, val detect: Boolean = true, val rideAlert: Boolean = true,
    val cluster: Boolean = true, val stopHi: Boolean = false, val expressHi: Boolean = true, val approachSort: Boolean = true,
    val vehType: Boolean = false, val showVno: Boolean = true, val showSpeed: Boolean = true, val showNextBus: Boolean = true,
    val showNextStop: Boolean = true, val showStopNo: Boolean = false, val showLiveTime: Boolean = false, val showAway: Boolean = false,
)

enum class LayerKey {
    Stops, Names, Nearby, FollowMe, Tail, Strip, Detect, RideAlert, Cluster, StopHi, ExpressHi, ApproachSort, VehType,
    ShowVno, ShowSpeed, ShowNextBus, ShowNextStop, ShowStopNo, ShowLiveTime, ShowAway;

    /** Web `layers` key ("stops", "followMe", ...). */
    val webKey: String get() = name.replaceFirstChar { it.lowercase() }
}
