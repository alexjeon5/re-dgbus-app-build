package net.hanggok.dgbus.api

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.http.Url
import io.ktor.serialization.kotlinx.json.json
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.model.DgbusJson

/**
 * The single HTTP client of the shared module (REST and the v2 WebSocket).
 *
 * - base URL from [DgbusConfig.baseUrl]; [current] is read for every request, so the server can change
 * - [extraHeaders] is evaluated for every request to the host of [DgbusConfig.baseUrl],
 *   including the WebSocket handshake (used for the access token). It gets that host. Requests to
 *   any other host never get them.
 * - redirects are not followed: when the access gateway rejects the token it answers with a
 *   redirect to its login page, and following it would send the secret to that host
 * - [onAuthRejected] is called when a response from the base host has status 301, 302, 303,
 *   307, 308, 401 or 403
 * - 15 s connect timeout; REST calls in [DgbusApi] also get a 15 s request and socket timeout
 * - `expectSuccess = false`: callers inspect the status themselves
 *
 * @param engine test hook (ktor `MockEngine`); null picks the platform engine.
 */
fun createHttpClient(
    config: DgbusConfig,
    extraHeaders: (host: String) -> Map<String, String> = { emptyMap() },
    engine: HttpClientEngine? = null,
    onAuthRejected: () -> Unit = {},
    current: () -> DgbusConfig = { config },
): HttpClient {
    fun baseHost() = runCatching { Url(current().baseUrl).host }.getOrNull()
    val block: HttpClientConfig<*>.() -> Unit = {
        expectSuccess = false
        followRedirects = false
        install(ContentNegotiation) { json(DgbusJson.json) }
        install(WebSockets)
        // Only the connect timeout is global: a request or socket timeout would also cap the
        // WebSocket session. DgbusApi sets the 15 s request and socket timeouts per REST call.
        install(HttpTimeout) { connectTimeoutMillis = REQUEST_TIMEOUT_MS }
        install(createClientPlugin("DgbusExtraHeaders") {
            onRequest { request, _ ->
                if (request.url.host == baseHost()) {
                    for ((name, value) in extraHeaders(request.url.host)) request.headers[name] = value
                }
            }
            onResponse { response ->
                if (response.call.request.url.host == baseHost() && response.status.value in AUTH_REJECTED_STATUSES) {
                    onAuthRejected()
                }
            }
        })
        defaultRequest { url(current().baseUrl) }
    }
    return if (engine != null) HttpClient(engine, block) else HttpClient(block)
}

internal const val REQUEST_TIMEOUT_MS = 15_000L

/** Statuses of the access gateway for a missing, expired or refused token. */
internal val AUTH_REJECTED_STATUSES: Set<Int> = setOf(301, 302, 303, 307, 308, 401, 403)
