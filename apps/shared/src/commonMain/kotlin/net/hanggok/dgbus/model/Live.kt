package net.hanggok.dgbus.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Response of `/api/live`, `/api/routes/{id}/live`, `/api/area` and `/api/nearby`, which all share
 * one envelope (also the object a v2 reducer view yields). Fields a variant lacks are null:
 * `routeId`/`branches` exist for routes, `radius` for area/nearby, `refreshing` for area,
 * `updatedAt` is absent in the area `zoom` mode.
 *
 * `mode`: precise, fallback, stop, partial, starting, error, zoom.
 */
@Serializable
data class LiveSnapshot(
    val routeId: String? = null,
    val updatedAt: Double? = null,
    val mode: String = "",
    val message: String = "",
    val radius: Int? = null,
    val vehicles: List<Vehicle> = emptyList(),
    val branches: Map<String, BranchStatus> = emptyMap(),
    val refreshing: Boolean? = null,
)

fun JsonObject.toLiveSnapshot(): LiveSnapshot =
    DgbusJson.json.decodeFromJsonElement(LiveSnapshot.serializer(), this)
