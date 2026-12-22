package net.hanggok.dgbus.auth

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.http.takeFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import net.hanggok.dgbus.crypto.NaclBox
import net.hanggok.dgbus.model.DgbusJson
import kotlin.io.encoding.Base64

/** The two JWTs of a login: [app] opens the server, [org] gets a new [app] without the login page. */
class AccessTokens(val app: String, val org: String?)

/** One login in the browser: open [url], then hand this to [AccessGateway.awaitTokens]. */
class PendingLogin internal constructor(val url: String, internal val keys: NaclBox.KeyPair, internal val id: String)

/** Result of [AccessGateway.exchange]. */
sealed interface Exchange {
    class Ok(val app: String) : Exchange

    /** The gateway wants a new login. */
    data object Refused : Exchange
}

/**
 * Cloudflare Access login for an app that is not a browser, the way Cloudflare's own client does it
 * (`cloudflared access login`, open source: github.com/cloudflare/cloudflared/tree/master/token).
 *
 * The user signs in on the normal login page in the system browser. The gateway leaves the tokens, encrypted
 * for a one-time key made here, at a transfer service, and the app picks them up. Neither the server nor
 * the Access settings have to change.
 */
class AccessGateway internal constructor(private val client: HttpClient, private val newKeys: () -> NaclBox.KeyPair) {
    constructor(client: HttpClient) : this(client, { NaclBox.keyPair() })


    suspend fun beginLogin(baseUrl: String): PendingLogin {
        val metadata = client.head(baseUrl) {
            header("cf-access-metadata-request", "true")
            limit(SHORT_MS)
        }.headers["cf-access-metadata"] ?: error("no login gateway at this address")
        val aud = jwtClaims(metadata)?.string("aud") ?: error("the login gateway has no audience")
        val keys = newKeys()
        val id = Base64.UrlSafe.encode(keys.publicKey)
        val back = URLBuilder().takeFrom(baseUrl).apply {
            parameters.append("token", id)
            parameters.append("aud", aud)
        }.buildString()
        val url = URLBuilder().takeFrom(baseUrl).apply {
            encodedPath = "/cdn-cgi/access/cli"
            parameters.append("token", id)
            parameters.append("aud", aud)
            parameters.append("redirect_url", back)
            parameters.append("send_org_token", "true")
            parameters.append("edge_token_transfer", "true")
            parameters.append("close_interstitial", "true")
        }.buildString()
        return PendingLogin(url, keys, id)
    }

    /** Waits until the login is done in the browser; throws after [LOGIN_MS] without one. */
    suspend fun awaitTokens(login: PendingLogin): AccessTokens =
        withTimeoutOrNull(LOGIN_MS) {
            var found: AccessTokens? = null
            while (found == null) {
                found = try {
                    poll(login)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: InvalidTransferException) {
                    throw e
                } catch (_: Exception) {
                    null // the network changes while the browser is in front; the tokens stay available
                }
                if (found == null) delay(1_000)
            }
            found
        } ?: error("login timed out")

    private suspend fun poll(login: PendingLogin): AccessTokens? {
        val response = client.get("$TRANSFER_URL${login.id}") { limit(LONG_POLL_MS) }
        if (response.status.value != 200) return null
        val body = response.bodyAsText()
        if (body.isBlank()) return null
        val senderKey = response.headers["service-public-key"] ?: throw InvalidTransferException()
        val plain = runCatching {
            val message = Base64.decode(body.trim())
            NaclBox.open(
                box = message.copyOfRange(NaclBox.NONCE_BYTES, message.size),
                nonce = message.copyOf(NaclBox.NONCE_BYTES),
                senderPublicKey = decodeUrl(senderKey),
                secretKey = login.keys.secretKey,
            )
        }.getOrNull() ?: throw InvalidTransferException()
        val json = runCatching { DgbusJson.json.parseToJsonElement(plain.decodeToString()).jsonObject }.getOrNull()
        val app = json?.string("app_token") ?: throw InvalidTransferException()
        return AccessTokens(app, json.string("org_token"))
    }

    /**
     * A new app token for a still valid [orgToken], without the user. Throws when the network fails.
     * The org token is sent only to the team domain that issued it.
     */
    suspend fun exchange(baseUrl: String, orgToken: String): Exchange {
        val issuer = jwtClaims(orgToken)?.string("iss")?.let { runCatching { Url(it).host }.getOrNull() }
            ?: return Exchange.Refused
        val first = client.head(baseUrl) { limit(SHORT_MS) }
        val loginUrl = first.location(baseUrl) ?: return Exchange.Refused
        if (!loginUrl.isHttpsOf(issuer) || !issuer.endsWith(TEAM_DOMAIN)) return Exchange.Refused
        val second = client.head(loginUrl) {
            header(HttpHeaders.Cookie, "$TOKEN_COOKIE=$orgToken")
            limit(SHORT_MS)
        }
        val backUrl = second.location(loginUrl.toString()) ?: return Exchange.Refused
        if (!backUrl.isHttpsOf(Url(baseUrl).host) || !backUrl.encodedPath.startsWith(AUTHORIZED_PATH)) return Exchange.Refused
        val session = first.cookie(SESSION_COOKIE) ?: second.cookie(SESSION_COOKIE)
        val third = client.head(backUrl) {
            if (session != null) header(HttpHeaders.Cookie, "$SESSION_COOKIE=$session")
            limit(SHORT_MS)
        }
        return third.cookie(TOKEN_COOKIE)?.let { Exchange.Ok(it) } ?: Exchange.Refused
    }

    private class InvalidTransferException : Exception("the login answer could not be read")

    private fun Url.isHttpsOf(host: String) = protocol.name == "https" && this.host.equals(host, ignoreCase = true)

    private fun HttpResponse.location(base: String): Url? {
        if (status.value !in 300..399) {
            // an outage of the gateway or the network is not a refusal
            if (status.value >= 500) error("HTTP ${status.value}")
            return null
        }
        val target = headers[HttpHeaders.Location] ?: return null
        return runCatching { URLBuilder(base).takeFrom(target).build() }.getOrNull()
    }

    private fun io.ktor.client.request.HttpRequestBuilder.limit(ms: Long) = timeout {
        requestTimeoutMillis = ms
        socketTimeoutMillis = ms
    }

    internal companion object {
        const val TRANSFER_URL = "https://login.cloudflareaccess.org/transfer/"
        const val TEAM_DOMAIN = ".cloudflareaccess.com"
        const val TOKEN_COOKIE = "CF_Authorization"
        const val SESSION_COOKIE = "CF_AppSession"
        const val AUTHORIZED_PATH = "/cdn-cgi/access/authorized"
        const val SHORT_MS = 15_000L
        const val LONG_POLL_MS = 60_000L
        const val LOGIN_MS = 10 * 60_000L

        /** The client for the gateway: no redirects followed, no default headers. */
        fun httpClient(): HttpClient = HttpClient {
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout) { connectTimeoutMillis = SHORT_MS }
        }

        /** iOS joins several `Set-Cookie` headers into one, so the cookie is searched in the text. */
        fun HttpResponse.cookie(name: String): String? =
            headers.getAll(HttpHeaders.SetCookie).orEmpty().firstNotNullOfOrNull { cookieIn(it, name) }

        fun cookieIn(header: String, name: String): String? =
            Regex("(?:^|[,;]\\s*)" + Regex.escape(name) + "=([^;,\\s]+)").find(header)?.groupValues?.get(1)

        private fun decodeUrl(text: String): ByteArray =
            Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(text)

        /** The claims of a JWT, not verified: they only decide when to ask for a new token. */
        fun jwtClaims(jwt: String): JsonObject? = runCatching {
            DgbusJson.json.parseToJsonElement(decodeUrl(jwt.split('.')[1]).decodeToString()).jsonObject
        }.getOrNull()

        /** Expiry of a JWT in epoch milliseconds; null when it has none. */
        fun expiryOf(jwt: String): Long? = (jwtClaims(jwt)?.get("exp") as? JsonPrimitive)?.longOrNull?.let { it * 1000 }

        private fun JsonObject.string(key: String): String? =
            (get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
