package net.hanggok.dgbus.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RidePhase { Idle, Prompt, Pick, Riding }

data class StopRef(val bsId: String, val name: String)

data class RideUiState(
    val phase: RidePhase = RidePhase.Idle,
    val vehicleId: String = "",
    val routeNo: String = "",
    val targetBsId: String? = null,
    val targetName: String? = null,
    val nextStopName: String? = null,
    val stopsLeft: Int? = null,
    val recents: List<StopRef> = emptyList(),
    val note: String = "",
    val alerted: Boolean = false,
)

/** Ride detection and tracking (web `ride.js`). STUB. */
class RideController internal constructor(private val route: RouteStore) {
    private val _state = MutableStateFlow(RideUiState())
    val state: StateFlow<RideUiState> = _state.asStateFlow()
    fun onFix(lat: Double, lng: Double, accM: Double?, nowMs: Long) {}
    fun accept() {}
    fun dismiss() {}
    fun pick(bsId: String) {}
    fun confirm() {}
    fun changeTarget() {}
    fun end(msg: String? = null) {}
}
