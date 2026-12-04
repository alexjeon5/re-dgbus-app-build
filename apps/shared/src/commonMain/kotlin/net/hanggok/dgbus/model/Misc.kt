package net.hanggok.dgbus.model

import kotlinx.serialization.Serializable

/** `GET /api/build` */
@Serializable
data class BuildResponse(val build: String = "")

/** `GET /api/geo/ip`. `lat`/`lng` are null (source `none`) when the server could not locate the client. */
@Serializable
data class GeoIpResponse(
    val lat: Double? = null,
    val lng: Double? = null,
    val source: String = "none",
)

/** v1 error body: `{ "error": "..." }`; `code` is read when a server adds it. */
@Serializable
data class ErrorBody(val error: String? = null, val code: String? = null)

@Serializable
data class StopCatalogStatus(
    val ready: Boolean = false,
    val stops: Int = 0,
    val builtAt: Double = 0.0,
    val building: Boolean = false,
    val error: String = "",
)

@Serializable
data class BlogFleetStatus(
    val vehicles: Int = 0,
    val updatedAt: Double? = null,
    val error: String? = null,
)

@Serializable
data class NearbyStatus(
    val gridRoutes: Int = 0,
    val gridBuilding: Boolean = false,
    val scanners: Int = 0,
    val areaScanners: Int = 0,
    val areaBudget: Int = 0,
)

@Serializable
data class UsageSnapshot(
    val date: String = "",
    val total: Int = 0,
    val limit: Int = 0,
    val ratio: Double = 0.0,
    val level: String = "ok",
    val byEndpoint: Map<String, Int> = emptyMap(),
)

/** `GET /api/health` */
@Serializable
data class HealthResponse(
    val ok: Boolean = false,
    val trackers: List<String> = emptyList(),
    val officialKey: Boolean = false,
    val stopIndex: StopIndexStatus? = null,
    val stopCatalog: StopCatalogStatus? = null,
    val blogFleet: BlogFleetStatus? = null,
    val nearby: NearbyStatus? = null,
    val officialUsage: UsageSnapshot? = null,
)
