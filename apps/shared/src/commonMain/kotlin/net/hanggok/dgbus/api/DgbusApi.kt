package net.hanggok.dgbus.api

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.DeserializationStrategy
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.RouteSpec
import net.hanggok.dgbus.V1Fetcher
import net.hanggok.dgbus.model.BuildResponse
import net.hanggok.dgbus.model.CatalogEntry
import net.hanggok.dgbus.model.DeparturesResponse
import net.hanggok.dgbus.model.DgbusJson
import net.hanggok.dgbus.model.ErrorBody
import net.hanggok.dgbus.model.GeoIpResponse
import net.hanggok.dgbus.model.HealthResponse
import net.hanggok.dgbus.model.LiveSnapshot
import net.hanggok.dgbus.model.RouteInfo
import net.hanggok.dgbus.model.RoutesSearchResponse
import net.hanggok.dgbus.model.RoutesTripsResponse
import net.hanggok.dgbus.model.StopInfoResponse
import net.hanggok.dgbus.model.StopsCatalogResponse
import net.hanggok.dgbus.model.StopsSearchResponse
import net.hanggok.dgbus.model.TimetableDaysResponse

/**
 * v1 REST client (`docs/contract/v1/endpoints.json`). The raw methods return the response object
 * unchanged (the live hub and the reducer work on raw v1 objects); the typed methods decode into
 * `net.hanggok.dgbus.model`. Any non-2xx status throws [DgbusHttpException] (a redirect is not
 * followed and counts as one, see [DgbusHttpException.isAuthRejection]), and so does a 2xx answer
 * whose body is not JSON (a login page).
 *
 * @param client from [createHttpClient] (base URL and extra headers are applied there).
 */
class DgbusApi(
    private val client: HttpClient,
    @Suppress("unused") private val config: DgbusConfig,
) : V1Fetcher {

    // --- raw responses ---------------------------------------------------------------------

    /** `GET /api/live?routes=id[:tcd],...` */
    suspend fun live(routes: List<RouteSpec>): JsonObject =
        getObject("api", "live") { parameter("routes", routesParam(routes)) }

    /** `GET /api/area?lat&lng&r` */
    suspend fun area(lat: Double, lng: Double, r: Double): JsonObject =
        getObject("api", "area") { geoParams(lat, lng, r) }

    /** `GET /api/nearby?lat&lng&r` */
    suspend fun nearby(lat: Double, lng: Double, r: Double): JsonObject =
        getObject("api", "nearby") { geoParams(lat, lng, r) }

    /** `GET /api/stops/{bsId}[?refresh=1]` */
    suspend fun stop(bsId: String, refresh: Boolean = false): JsonObject =
        getObject("api", "stops", bsId.trim()) { if (refresh) parameter("refresh", "1") }

    override suspend fun fetch(target: LiveTarget): JsonObject = when (target) {
        is LiveTarget.Routes -> live(target.routes)
        is LiveTarget.Area -> area(target.lat, target.lng, target.r)
        is LiveTarget.Nearby -> nearby(target.lat, target.lng, target.r)
        is LiveTarget.Stop -> stop(target.bsId)
    }

    // --- typed responses -------------------------------------------------------------------

    /** `GET /api/routes?q=` */
    suspend fun routesSearch(q: String): RoutesSearchResponse =
        get(RoutesSearchResponse.serializer(), "api", "routes") { parameter("q", q.trim()) }

    /** `GET /api/routes/{routeId}/info` */
    suspend fun routeInfo(routeId: String): RouteInfo =
        get(RouteInfo.serializer(), "api", "routes", routeId, "info")

    /** `GET /api/routes/{routeId}/live[?routeTCd=]` */
    suspend fun routeLive(routeId: String, routeTCd: String? = null): LiveSnapshot =
        get(LiveSnapshot.serializer(), "api", "routes", routeId, "live") {
            if (routeTCd != null) parameter("routeTCd", routeTCd)
        }

    /** `GET /api/routes/trips?routeNo=` */
    suspend fun routesTrips(routeNo: String): RoutesTripsResponse =
        get(RoutesTripsResponse.serializer(), "api", "routes", "trips") { parameter("routeNo", routeNo.trim()) }

    /**
     * `GET /api/routes/departures`
     * @param dir "0" or "1"
     * @param date optional `YYYYMMDD` within a week of today
     * @param full true adds the per-stop `cols`
     */
    suspend fun routesDepartures(
        routeNo: String,
        routeId: String,
        dir: String,
        date: String? = null,
        full: Boolean = false,
    ): DeparturesResponse =
        get(DeparturesResponse.serializer(), "api", "routes", "departures") {
            parameter("routeNo", routeNo.trim())
            parameter("routeId", routeId)
            parameter("dir", dir)
            if (date != null) parameter("date", date)
            if (full) parameter("full", "1")
        }

    /** `GET /api/routes/timetable-days` */
    suspend fun routesTimetableDays(routeNo: String, routeId: String): TimetableDaysResponse =
        get(TimetableDaysResponse.serializer(), "api", "routes", "timetable-days") {
            parameter("routeNo", routeNo.trim())
            parameter("routeId", routeId)
        }

    /** `GET /api/stops/search?q=` */
    suspend fun stopsSearch(q: String): StopsSearchResponse =
        get(StopsSearchResponse.serializer(), "api", "stops", "search") { parameter("q", q.trim()) }

    /** `GET /api/stops/{bsId}` decoded; [stop] returns the raw object. */
    suspend fun stopInfo(bsId: String, refresh: Boolean = false): StopInfoResponse =
        get(StopInfoResponse.serializer(), "api", "stops", bsId.trim()) {
            if (refresh) parameter("refresh", "1")
        }

    /**
     * `GET /api/stops/catalog[?v=]`. [version] is the `catalogVersion` of the server's config (the
     * ETag without quotes); the versioned URL is what the server caches immutably.
     */
    suspend fun stopsCatalog(version: String? = null): StopsCatalogResponse {
        val response = execute("api", "stops", "catalog") { if (version != null) parameter("v", version) }
        val stops = decode(ListSerializer(CatalogEntry.serializer()), response.text)
        val etag = response.etag?.removePrefix("W/")?.trim('"')
        return StopsCatalogResponse(stops, etag)
    }

    /** `GET /api/geo/ip` */
    suspend fun geoIp(): GeoIpResponse = get(GeoIpResponse.serializer(), "api", "geo", "ip")

    /** `GET /api/build` */
    suspend fun build(): BuildResponse = get(BuildResponse.serializer(), "api", "build")

    /** `GET /api/health` */
    suspend fun health(): HealthResponse = get(HealthResponse.serializer(), "api", "health")

    // --- plumbing --------------------------------------------------------------------------

    private class Raw(val text: String, val etag: String?)

    private suspend fun execute(
        vararg path: String,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): Raw {
        val response: HttpResponse = client.get {
            url { appendPathSegments(*path) }
            timeout {
                requestTimeoutMillis = REQUEST_TIMEOUT_MS
                socketTimeoutMillis = REQUEST_TIMEOUT_MS
            }
            configure()
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) throw errorFrom(response.status.value, text)
        val type = response.contentType()
        if (type != null && !isJson(type)) {
            throw DgbusHttpException(response.status.value, "not_json", "unexpected content type $type")
        }
        return Raw(text, response.headers[HttpHeaders.ETag])
    }

    private suspend fun getObject(
        vararg path: String,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): JsonObject {
        val raw = execute(*path, configure = configure)
        val element: JsonElement = DgbusJson.json.parseToJsonElement(raw.text)
        return element.jsonObject
    }

    private suspend fun <T> get(
        serializer: DeserializationStrategy<T>,
        vararg path: String,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): T = decode(serializer, execute(*path, configure = configure).text)

    private fun <T> decode(serializer: DeserializationStrategy<T>, text: String): T =
        DgbusJson.json.decodeFromString(serializer, text)

    private fun isJson(type: ContentType): Boolean =
        type.contentSubtype == "json" || type.contentSubtype.endsWith("+json")

    private fun errorFrom(status: Int, body: String): DgbusHttpException {
        val parsed = runCatching { DgbusJson.json.decodeFromString(ErrorBody.serializer(), body) }.getOrNull()
        val message = parsed?.error?.takeIf { it.isNotBlank() } ?: "HTTP $status"
        return DgbusHttpException(status, parsed?.code, message)
    }

    private fun HttpRequestBuilder.geoParams(lat: Double, lng: Double, r: Double) {
        parameter("lat", lat)
        parameter("lng", lng)
        parameter("r", r)
    }

    private fun routesParam(routes: List<RouteSpec>): String =
        routes.joinToString(",") { if (it.routeTCd != null) "${it.routeId}:${it.routeTCd}" else it.routeId }
}
