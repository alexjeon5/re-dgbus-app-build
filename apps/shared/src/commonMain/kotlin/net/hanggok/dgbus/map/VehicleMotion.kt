package net.hanggok.dgbus.map

import net.hanggok.dgbus.model.LatLng
import net.hanggok.dgbus.store.VehicleUi

enum class MotionSource { Route, Around, Neighbor }

/** One drawable state of a vehicle: position, heading (0 = north, clockwise) and the recent trail (newest last). */
class MotionFrame(val lat: Double, val lng: Double, val headingDeg: Double, val trail: List<LatLng>)

/** Replay engine, port of tracker.js `ingestFrame` + vehicles.js `frame`. STUB: returns each vehicle's last known position. */
class MotionEngine {
    private val last = HashMap<String, VehicleUi>()

    fun ingest(vehicles: List<VehicleUi>, nowMs: Long, source: MotionSource) {
        for (v in vehicles) last[v.id] = v
    }

    fun frame(id: String, nowMs: Long): MotionFrame? {
        val v = last[id] ?: return null
        val lat = v.lat ?: return null
        val lng = v.lng ?: return null
        return MotionFrame(lat, lng, v.heading ?: 0.0, emptyList())
    }

    fun drop(id: String) { last.remove(id) }
    fun clear() { last.clear() }
}
