package net.hanggok.dgbus.model

import kotlinx.serialization.Serializable

/** Closed round-trip turnaround metadata. */
@Serializable
data class RoundTrip(val dir: String = "", val turnSeq: Int = 0)

/** `GET /api/routes?q=` */
@Serializable
data class RoutesSearchResponse(val routes: List<RouteSummary> = emptyList())

@Serializable
data class RouteSummary(
    val routeId: String,
    val routeNo: String? = null,
    val routeNm: String? = null,
    val routeTCd: String? = null,
    val stNm: String? = null,
    val edNm: String? = null,
    val roundTrip: RoundTrip? = null,
)

@Serializable
data class RouteStop(
    val bsId: String? = null,
    val bsNm: String? = null,
    val seq: Int = 0,
    val lat: Double = 0.0,
    val lng: Double = 0.0,
)

/** `GET /api/routes/{routeId}/info`. `stops` and `lines` are keyed by direction ("0", "1"). */
@Serializable
data class RouteInfo(
    val routeId: String,
    val stops: Map<String, List<RouteStop>> = emptyMap(),
    val lines: Map<String, List<List<LatLng>>> = emptyMap(),
    val roundTrip: RoundTrip? = null,
)

/** `GET /api/routes/trips?routeNo=` */
@Serializable
data class RoutesTripsResponse(
    val date: String? = null,
    val trips: Map<String, Int> = emptyMap(),
    val service: List<ServiceSection> = emptyList(),
    val today: TripsToday? = null,
    val dTCd: String? = null,
    val gaps: List<TripsGap> = emptyList(),
    val fetchedAt: Long? = null,
)

@Serializable
data class ServiceSection(
    val title: String? = null,
    val first: String? = null,
    val firstFrom: String? = null,
    val last: String? = null,
    val lastFrom: String? = null,
)

@Serializable
data class TripsToday(
    val date: String? = null,
    val dayType: String? = null,
    val dayTypeName: String? = null,
    val service: Boolean? = null,
    val reason: String? = null,
    val offered: List<String> = emptyList(),
    val offeredNames: List<String> = emptyList(),
    val operatesNote: String? = null,
)

@Serializable
data class TripsGap(
    val routeId: String? = null,
    val dTCd: String? = null,
    val routeNote: String? = null,
)

@Serializable
data class LastBus(
    val time: String = "",
    val endAt: String? = null,
    val endTime: String? = null,
    val short: Boolean = false,
)

@Serializable
data class ShortTrip(val time: String = "", val endAt: String = "")

@Serializable
data class TimetableColumn(val n: String = "", val t: List<String> = emptyList())

/**
 * `GET /api/routes/departures`. `service == false` means no timetable for that day; then `reason`,
 * `offered` and `offeredNames` explain why.
 */
@Serializable
data class DeparturesResponse(
    val date: String? = null,
    val dTCd: String? = null,
    val dayType: String? = null,
    val dayTypeName: String? = null,
    val holiday: String? = null,
    val service: Boolean = false,
    val origin: String? = null,
    val times: List<String> = emptyList(),
    val wantedDTCd: String? = null,
    val reason: String? = null,
    val offered: List<String> = emptyList(),
    val offeredNames: List<String> = emptyList(),
    val operatesNote: String? = null,
    val last: LastBus? = null,
    val shortTrips: List<ShortTrip> = emptyList(),
    val cols: List<TimetableColumn> = emptyList(),
)

/** `GET /api/routes/timetable-days` */
@Serializable
data class TimetableDaysResponse(
    val types: List<TimetableDayType> = emptyList(),
    val service: Boolean? = null,
    val reason: String? = null,
)

@Serializable
data class TimetableDayType(
    val dTCd: String = "",
    val name: String = "",
    val fetchedAt: Double? = null,
    val count: Int = 0,
)
