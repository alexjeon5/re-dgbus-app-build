package net.hanggok.dgbus.store

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject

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

fun MapLayers.get(key: LayerKey): Boolean = when (key) {
    LayerKey.Stops -> stops
    LayerKey.Names -> names
    LayerKey.Nearby -> nearby
    LayerKey.FollowMe -> followMe
    LayerKey.Tail -> tail
    LayerKey.Strip -> strip
    LayerKey.Detect -> detect
    LayerKey.RideAlert -> rideAlert
    LayerKey.Cluster -> cluster
    LayerKey.StopHi -> stopHi
    LayerKey.ExpressHi -> expressHi
    LayerKey.ApproachSort -> approachSort
    LayerKey.VehType -> vehType
    LayerKey.ShowVno -> showVno
    LayerKey.ShowSpeed -> showSpeed
    LayerKey.ShowNextBus -> showNextBus
    LayerKey.ShowNextStop -> showNextStop
    LayerKey.ShowStopNo -> showStopNo
    LayerKey.ShowLiveTime -> showLiveTime
    LayerKey.ShowAway -> showAway
}

fun MapLayers.with(key: LayerKey, value: Boolean): MapLayers = when (key) {
    LayerKey.Stops -> copy(stops = value)
    LayerKey.Names -> copy(names = value)
    LayerKey.Nearby -> copy(nearby = value)
    LayerKey.FollowMe -> copy(followMe = value)
    LayerKey.Tail -> copy(tail = value)
    LayerKey.Strip -> copy(strip = value)
    LayerKey.Detect -> copy(detect = value)
    LayerKey.RideAlert -> copy(rideAlert = value)
    LayerKey.Cluster -> copy(cluster = value)
    LayerKey.StopHi -> copy(stopHi = value)
    LayerKey.ExpressHi -> copy(expressHi = value)
    LayerKey.ApproachSort -> copy(approachSort = value)
    LayerKey.VehType -> copy(vehType = value)
    LayerKey.ShowVno -> copy(showVno = value)
    LayerKey.ShowSpeed -> copy(showSpeed = value)
    LayerKey.ShowNextBus -> copy(showNextBus = value)
    LayerKey.ShowNextStop -> copy(showNextStop = value)
    LayerKey.ShowStopNo -> copy(showStopNo = value)
    LayerKey.ShowLiveTime -> copy(showLiveTime = value)
    LayerKey.ShowAway -> copy(showAway = value)
}

internal fun encodeLayers(l: MapLayers): String =
    JsonObject(LayerKey.entries.associate { it.webKey to JsonPrimitive(l.get(it)) }).toString()

/** Missing keys keep the default, unknown keys and non-boolean values are ignored, a corrupt string gives null. */
internal fun decodeLayers(raw: String): MapLayers? {
    val obj = try {
        Json.parseToJsonElement(raw).jsonObject
    } catch (_: Exception) {
        return null
    }
    var out = MapLayers()
    for (key in LayerKey.entries) {
        val v = (obj[key.webKey] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: continue
        out = out.with(key, v)
    }
    return out
}
