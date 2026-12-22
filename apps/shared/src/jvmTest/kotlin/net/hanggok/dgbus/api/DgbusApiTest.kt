package net.hanggok.dgbus.api

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.get
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.RouteSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DgbusApiTest {
    private val config = DgbusConfig(baseUrl = "https://example.test")
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private class Fixture(val api: DgbusApi, val requests: MutableList<HttpRequestData>)

    private fun fixture(
        extraHeaders: (String) -> Map<String, String> = { emptyMap() },
        onAuthRejected: () -> Unit = {},
        handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): Fixture {
        val seen = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            seen += request
            handler(request)
        }
        return Fixture(DgbusApi(createHttpClient(config, extraHeaders, engine, onAuthRejected), config), seen)
    }

    private val tokenHeaders: (String) -> Map<String, String> = { mapOf("CF-Access-Client-Id" to "id", "CF-Access-Client-Secret" to "secret") }

    private fun MockRequestHandleScope.ok(body: String, headers: io.ktor.http.Headers = jsonHeaders) =
        respond(body, HttpStatusCode.OK, headers)

    private val liveBody =
        """{"routeId":"3000326000","updatedAt":1.5,"mode":"precise","message":"","vehicles":[],"branches":{}}"""

    @Test
    fun liveBuildsRoutesParam() = runTest {
        val f = fixture { ok(liveBody) }
        val obj = f.api.live(listOf(RouteSpec("3000326000", "D"), RouteSpec("3000326001")))
        assertEquals("precise", obj.getValue("mode").jsonPrimitive.content)
        val url = f.requests.single().url
        assertEquals("example.test", url.host)
        assertEquals("/api/live", url.encodedPath)
        assertEquals("3000326000:D,3000326001", url.parameters["routes"])
        assertEquals(HttpMethod.Get, f.requests.single().method)
    }

    @Test
    fun areaAndNearbyParams() = runTest {
        val body = """{"updatedAt":1.0,"mode":"precise","message":"","radius":800,"vehicles":[]}"""
        val f = fixture { ok(body) }
        f.api.area(35.87, 128.6, 800.0)
        f.api.nearby(35.87, 128.6, 100.0)
        assertEquals("/api/area", f.requests[0].url.encodedPath)
        assertEquals("35.87", f.requests[0].url.parameters["lat"])
        assertEquals("128.6", f.requests[0].url.parameters["lng"])
        assertEquals(800.0, f.requests[0].url.parameters["r"]!!.toDouble())
        assertEquals("/api/nearby", f.requests[1].url.encodedPath)
    }

    @Test
    fun stopRawAndRefresh() = runTest {
        val f = fixture { ok("""{"bsId":"7001012300","routes":[],"arrivals":[]}""") }
        f.api.stop("7001012300")
        f.api.stop(" 7001012300 ", refresh = true)
        assertEquals("/api/stops/7001012300", f.requests[0].url.encodedPath)
        assertNull(f.requests[0].url.parameters["refresh"])
        assertEquals("/api/stops/7001012300", f.requests[1].url.encodedPath)
        assertEquals("1", f.requests[1].url.parameters["refresh"])
    }

    @Test
    fun fetchDispatchesPerTarget() = runTest {
        val f = fixture { ok(liveBody) }
        f.api.fetch(LiveTarget.Routes(listOf(RouteSpec("3000326000"))))
        f.api.fetch(LiveTarget.Area(35.8, 128.5, 500.0))
        f.api.fetch(LiveTarget.Nearby(35.8, 128.5, 100.0))
        f.api.fetch(LiveTarget.Stop("7001012300"))
        assertEquals(
            listOf("/api/live", "/api/area", "/api/nearby", "/api/stops/7001012300"),
            f.requests.map { it.url.encodedPath },
        )
    }

    @Test
    fun routesSearch() = runTest {
        val f = fixture { ok("""{"routes":[{"routeId":"3000326000","routeNo":"401","routeNm":"401","routeTCd":"D"}]}""") }
        val r = f.api.routesSearch("  401 ")
        assertEquals("401", r.routes.single().routeNo)
        assertEquals("/api/routes", f.requests.single().url.encodedPath)
        assertEquals("401", f.requests.single().url.parameters["q"])
    }

    @Test
    fun routeInfoAndLive() = runTest {
        val f = fixture { req ->
            if (req.url.encodedPath.endsWith("/info")) ok("""{"routeId":"3000326000","stops":{"0":[],"1":[]},"lines":{}}""")
            else ok(liveBody)
        }
        assertEquals("3000326000", f.api.routeInfo("3000326000").routeId)
        assertEquals("/api/routes/3000326000/info", f.requests[0].url.encodedPath)
        val live = f.api.routeLive("3000326000", "D")
        assertEquals("precise", live.mode)
        assertEquals("/api/routes/3000326000/live", f.requests[1].url.encodedPath)
        assertEquals("D", f.requests[1].url.parameters["routeTCd"])
        f.api.routeLive("3000326000")
        assertNull(f.requests[2].url.parameters["routeTCd"])
    }

    @Test
    fun tripsDeparturesDays() = runTest {
        val f = fixture { req ->
            when (req.url.encodedPath) {
                "/api/routes/trips" -> ok("""{"date":"20261204","trips":{"0":3},"service":[],"today":{"date":"20261204","dayType":"1","service":true}}""")
                "/api/routes/departures" -> ok("""{"date":"20261204","service":true,"origin":"A","times":["05:30"]}""")
                else -> ok("""{"types":[{"dTCd":"1","name":"평일","fetchedAt":null,"count":0}]}""")
            }
        }
        assertEquals(3, f.api.routesTrips("401").trips.getValue("0"))
        assertEquals("401", f.requests[0].url.parameters["routeNo"])

        val dep = f.api.routesDepartures("401", "3000326000", "0", date = "20261205", full = true)
        assertEquals(listOf("05:30"), dep.times)
        val q = f.requests[1].url.parameters
        assertEquals("401", q["routeNo"]); assertEquals("3000326000", q["routeId"]); assertEquals("0", q["dir"])
        assertEquals("20261205", q["date"]); assertEquals("1", q["full"])
        f.api.routesDepartures("401", "3000326000", "1")
        assertNull(f.requests[2].url.parameters["date"]); assertNull(f.requests[2].url.parameters["full"])

        val days = f.api.routesTimetableDays("401", "3000326000")
        assertEquals("1", days.types.single().dTCd)
        assertEquals("/api/routes/timetable-days", f.requests[3].url.encodedPath)
        assertEquals("3000326000", f.requests[3].url.parameters["routeId"])
    }

    @Test
    fun stopsSearchInfoCatalog() = runTest {
        val f = fixture { req ->
            when {
                req.url.encodedPath == "/api/stops/search" -> ok("""{"ready":true,"stops":[]}""")
                req.url.encodedPath == "/api/stops/catalog" -> ok(
                    """[["7001012300","반월당",35.8,128.5]]""",
                    headersOf(
                        HttpHeaders.ContentType to listOf("application/json"),
                        HttpHeaders.ETag to listOf("W/\"abc123\""),
                    ),
                )
                else -> ok("""{"bsId":"7001012300","routes":[],"arrivals":[],"arrivalError":""}""")
            }
        }
        assertTrue(f.api.stopsSearch("반월당").ready)
        assertEquals("반월당", f.requests[0].url.parameters["q"])
        assertEquals("7001012300", f.api.stopInfo("7001012300", refresh = true).bsId)
        assertEquals("1", f.requests[1].url.parameters["refresh"])
        val cat = f.api.stopsCatalog("abc123")
        assertEquals("abc123", f.requests[2].url.parameters["v"])
        assertEquals("abc123", cat.etag)
        assertEquals("반월당", cat.stops.single().bsNm)
        f.api.stopsCatalog()
        assertNull(f.requests[3].url.parameters["v"])
    }

    @Test
    fun geoIpBuildHealth() = runTest {
        val f = fixture { req ->
            when (req.url.encodedPath) {
                "/api/geo/ip" -> ok("""{"lat":35.87,"lng":128.6,"source":"cf"}""")
                "/api/build" -> ok("""{"build":"0123456789ab"}""")
                else -> ok("""{"ok":true,"trackers":[],"officialKey":false}""")
            }
        }
        assertEquals("cf", f.api.geoIp().source)
        assertEquals("0123456789ab", f.api.build().build)
        assertTrue(f.api.health().ok)
    }

    @Test
    fun errorBodyIsMapped() = runTest {
        val f = fixture {
            respond("""{"error":"q is required"}""", HttpStatusCode.BadRequest, jsonHeaders)
        }
        val e = assertFailsWith<DgbusHttpException> { f.api.routesSearch("") }
        assertEquals(400, e.status)
        assertEquals("q is required", e.message)
        assertNull(e.code)
    }

    @Test
    fun errorCodeIsReadWhenPresent() = runTest {
        val f = fixture {
            respond("""{"error":"update the app","code":"unsupported_version"}""", HttpStatusCode.UpgradeRequired, jsonHeaders)
        }
        val e = assertFailsWith<DgbusHttpException> { f.api.live(listOf(RouteSpec("3000326000"))) }
        assertEquals(426, e.status)
        assertEquals("unsupported_version", e.code)
    }

    @Test
    fun nonJsonErrorFallsBackToStatusText() = runTest {
        val f = fixture { respond("<html>bad gateway</html>", HttpStatusCode.BadGateway) }
        val e = assertFailsWith<DgbusHttpException> { f.api.stop("7001012300") }
        assertEquals(502, e.status)
        assertEquals("HTTP 502", e.message)
        assertNull(e.code)
    }

    @Test
    fun statusesFrom404And503() = runTest {
        val f = fixture { req ->
            if (req.url.encodedPath.endsWith("/info"))
                respond("""{"error":"not found"}""", HttpStatusCode.NotFound, jsonHeaders)
            else respond("""{"error":"tracker capacity"}""", HttpStatusCode.ServiceUnavailable, jsonHeaders)
        }
        assertEquals(404, assertFailsWith<DgbusHttpException> { f.api.routeInfo("123") }.status)
        assertEquals(503, assertFailsWith<DgbusHttpException> { f.api.routeLive("3000326000") }.status)
    }

    @Test
    fun extraHeadersAreSentPerRequest() = runTest {
        var token = "a"
        val f = fixture(extraHeaders = { mapOf("CF-Access-Client-Id" to token, "CF-Access-Client-Secret" to "s") }) {
            ok("""{"build":"0123456789ab"}""")
        }
        f.api.build()
        token = "b"
        f.api.build()
        assertEquals("a", f.requests[0].headers["CF-Access-Client-Id"])
        assertEquals("b", f.requests[1].headers["CF-Access-Client-Id"])
        assertEquals("s", f.requests[1].headers["CF-Access-Client-Secret"])
    }

    @Test
    fun baseUrlWithCustomHostIsUsed() = runTest {
        val f = fixture { ok("""{"build":"0123456789ab"}""") }
        f.api.build()
        val url = f.requests.single().url
        assertEquals("https", url.protocol.name)
        assertEquals("example.test", url.host)
        assertEquals("/api/build", url.encodedPath)
    }

    @Test
    fun redirectIsNotFollowedAndReportedAsAuthRejection() = runTest {
        var rejected = 0
        val f = fixture(extraHeaders = tokenHeaders, onAuthRejected = { rejected++ }) { request ->
            if (request.url.host == "example.test") {
                respond(
                    "",
                    HttpStatusCode.Found,
                    headersOf(HttpHeaders.Location, "https://team.cloudflareaccess.test/cdn-cgi/access/login"),
                )
            } else {
                ok("""{"build":"0123456789ab"}""")
            }
        }
        val failure = assertFailsWith<DgbusHttpException> { f.api.build() }
        assertEquals(302, failure.status)
        assertTrue(failure.isAuthRejection)
        assertEquals(1, rejected)
        // the redirect target was never requested, so the secret was never sent there
        assertEquals(listOf("example.test"), f.requests.map { it.url.host })
    }

    @Test
    fun extraHeadersGoOnlyToTheBaseHost() = runTest {
        val seen = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            seen += request
            respond("{}", HttpStatusCode.OK, jsonHeaders)
        }
        val client = createHttpClient(config, tokenHeaders, engine)
        client.get("https://other.test/x")
        client.get("https://example.test/api/build")
        client.get("https://example.test.evil.test/api/build")
        assertNull(seen[0].headers["CF-Access-Client-Secret"])
        assertEquals("secret", seen[1].headers["CF-Access-Client-Secret"])
        assertNull(seen[2].headers["CF-Access-Client-Secret"])
    }

    @Test
    fun authStatusesCallOnAuthRejectedAndOthersDoNot() = runTest {
        val expectations = mapOf(
            301 to true, 302 to true, 303 to true, 307 to true, 308 to true, 401 to true, 403 to true,
            200 to false, 304 to false, 400 to false, 404 to false, 426 to false, 500 to false, 503 to false,
        )
        for ((status, rejects) in expectations) {
            var rejected = 0
            val f = fixture(onAuthRejected = { rejected++ }) {
                respond("""{"error":"x"}""", HttpStatusCode.fromValue(status), jsonHeaders)
            }
            runCatching { f.api.build() }
            assertEquals(if (rejects) 1 else 0, rejected, "status $status")
        }
    }

    @Test
    fun onlyTheBaseHostCanTriggerAuthRejected() = runTest {
        var rejected = 0
        val engine = MockEngine { respond("", HttpStatusCode.Forbidden) }
        createHttpClient(config, engine = engine, onAuthRejected = { rejected++ }).get("https://other.test/x")
        assertEquals(0, rejected)
    }

    @Test
    fun authRejectionFlagIsOnlyForGatewayStatuses() {
        assertTrue(DgbusHttpException(401, null, "x").isAuthRejection)
        assertTrue(DgbusHttpException(403, null, "x").isAuthRejection)
        assertFalse(DgbusHttpException(404, null, "x").isAuthRejection)
        assertFalse(DgbusHttpException(426, "unsupported_version", "x").isAuthRejection)
    }

    @Test
    fun htmlLoginPageWithStatus200IsAnHttpErrorNotASerializationError() = runTest {
        val f = fixture {
            respond("<html>sign in</html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html"))
        }
        val failure = assertFailsWith<DgbusHttpException> { f.api.build() }
        assertEquals(200, failure.status)
        assertEquals("not_json", failure.code)
        assertFailsWith<DgbusHttpException> { f.api.live(listOf(RouteSpec("3000326000"))) }
        assertFailsWith<DgbusHttpException> { f.api.stopsCatalog() }
    }

    @Test
    fun jsonContentTypeWithCharsetIsAccepted() = runTest {
        val f = fixture {
            respond(
                """{"build":"0123456789ab"}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json; charset=utf-8"),
            )
        }
        assertEquals("0123456789ab", f.api.build().build)
    }

    @Test
    fun restCallsGetRequestAndSocketTimeouts() = runTest {
        val f = fixture { ok("""{"build":"0123456789ab"}""") }
        f.api.build()
        val timeouts = f.requests.single().getCapabilityOrNull(HttpTimeoutCapability)
        assertEquals(15_000L, timeouts?.requestTimeoutMillis)
        assertEquals(15_000L, timeouts?.socketTimeoutMillis)
    }
}
