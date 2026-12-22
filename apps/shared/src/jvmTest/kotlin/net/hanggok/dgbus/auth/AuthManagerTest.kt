package net.hanggok.dgbus.auth

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.platform.PlatformDeps
import net.hanggok.dgbus.platform.SecureStore
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

internal fun testJwt(claims: String): String {
    fun part(s: String) = Base64.UrlSafe.encode(s.encodeToByteArray()).trimEnd('=')
    return part("""{"alg":"RS256"}""") + "." + part(claims) + ".c2ln"
}

class AuthManagerTest {
    private class FakeClock(var millis: Long) : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(millis)
    }

    private val host = "bus.example.com"
    private val prod = DgbusConfig(baseUrl = "https://$host")
    private val open = DgbusConfig()
    private fun app(exp: Long, n: Int = 0) = testJwt("""{"exp":$exp,"n":$n}""")
    private fun org(exp: Long) = testJwt("""{"exp":$exp,"iss":"https://team.cloudflareaccess.com"}""")

    private fun stored(app: String?, org: String? = null) = SecureStore(PlatformDeps()).apply {
        if (app != null) put(AuthManager.KEY_APP, app)
        if (org != null) put(AuthManager.KEY_ORG, org)
    }

    /** A gateway whose silent renewal answers with [token]: a string, null = refused, or a throw = no network. */
    private fun TestScope.gateway(token: () -> String?) = AccessGateway(
        HttpClient(MockEngine(MockEngineConfig().apply { dispatcher = StandardTestDispatcher(testScheduler); addHandler { request ->
            when {
                request.url.host != host ->
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://$host/cdn-cgi/access/authorized"))
                request.url.encodedPath.startsWith("/cdn-cgi") -> {
                    val t = token()
                    if (t == null) respond("", HttpStatusCode.Forbidden)
                    else respond("", HttpStatusCode.Found, headersOf(HttpHeaders.SetCookie, "CF_Authorization=$t; Path=/"))
                }
                else -> respond(
                    "", HttpStatusCode.Found,
                    headersOf(HttpHeaders.Location, "https://team.cloudflareaccess.com/cdn-cgi/access/login"),
                )
            }
        } })) {
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout)
        },
    )

    private fun manager(store: SecureStore, clock: Clock, scope: CoroutineScope? = null, gateway: AccessGateway? = null) =
        AuthManager(prod, store, clock, gateway, scope)

    @Test
    fun testHostNeedsNoLogin() = runTest {
        val auth = AuthManager(open, stored(app(100)), FakeClock(0))
        assertEquals(AuthState.NotRequired, auth.state.value)
        assertEquals(emptyMap(), auth.headers("test.hanggok.net"))
        assertTrue(runCatching { auth.beginLogin() }.isFailure)
        auth.onServerRejected()
        assertEquals(AuthState.NotRequired, auth.state.value)
    }

    @Test
    fun withoutATokenALoginIsNeeded() {
        val auth = manager(stored(null), FakeClock(0))
        assertEquals(AuthState.NeedsLogin, auth.state.value)
        assertEquals(emptyMap(), auth.headers(host))
        auth.onServerRejected()
        assertEquals(AuthState.NeedsLogin, auth.state.value)
    }

    @Test
    fun aStoredTokenIsReusedAndSentOnlyToItsHost() {
        val token = app(100)
        val auth = manager(stored(token), FakeClock(0))
        assertEquals(AuthState.Authenticated(100_000), auth.state.value)
        assertEquals(mapOf("cf-access-token" to token), auth.headers(host))
        assertEquals(emptyMap(), auth.headers("test.hanggok.net"))
    }

    @Test
    fun headersDoNotReadTheStoreOnEveryRequest() {
        val store = stored(app(100))
        val auth = manager(store, FakeClock(0))
        val before = store.getCount
        repeat(50) { assertEquals(1, auth.headers(host).size) }
        assertEquals(before, store.getCount)
    }

    @Test
    fun anExpiredTokenWithoutRenewalNeedsALogin() {
        val clock = FakeClock(0)
        val auth = manager(stored(app(100)), clock)
        clock.millis = 100_000
        assertEquals(emptyMap(), auth.headers(host))
        assertEquals(AuthState.Expired, auth.state.value)
        assertEquals(AuthState.Expired, manager(stored(app(100)), clock).state.value)
    }

    @Test
    fun anExpiredTokenIsRenewedOnStart() = runTest {
        val store = stored(app(100), org(900))
        val auth = manager(store, FakeClock(200_000), backgroundScope, gateway { app(500) })
        assertIs<AuthState.Authenticated>(auth.state.value)
        testScheduler.advanceUntilIdleIncludingBackground()
        assertEquals(AuthState.Authenticated(500_000), auth.state.value)
        assertEquals(app(500), store.get(AuthManager.KEY_APP))
        assertEquals(app(500), auth.headers(host)["cf-access-token"])
    }

    @Test
    fun aRefusedRenewalNeedsALoginAndNoNetworkDoesNot() = runTest {
        val refused = manager(stored(app(100), org(900)), FakeClock(200_000), backgroundScope, gateway { null })
        testScheduler.advanceUntilIdleIncludingBackground()
        assertEquals(AuthState.Expired, refused.state.value)

        var online = false
        val auth = manager(
            stored(app(100), org(900)), FakeClock(200_000), backgroundScope,
            gateway { if (online) app(500) else throw IllegalStateException("offline") },
        )
        testScheduler.advanceUntilIdleIncludingBackground()
        assertIs<AuthState.Authenticated>(auth.state.value)
        online = true
        testScheduler.advanceUntilIdleIncludingBackground()
        assertEquals(AuthState.Authenticated(500_000), auth.state.value)
    }

    @Test
    fun aRunOutOrgTokenNeedsALogin() = runTest {
        val auth = manager(stored(app(100), org(150)), FakeClock(200_000), backgroundScope, gateway { app(500) })
        assertEquals(AuthState.Expired, auth.state.value)
    }

    @Test
    fun aGatewayThatRefusesFreshTokensEndsTheSession() = runTest {
        var n = 0
        val auth = manager(stored(app(900), org(900)), FakeClock(0), backgroundScope, gateway { app(900, ++n) })
        repeat(5) {
            auth.onServerRejected()
            testScheduler.advanceUntilIdleIncludingBackground()
        }
        assertEquals(AuthState.Expired, auth.state.value)
        assertEquals(3, n)
    }

    @Test
    fun logoutClearsTheTokens() = runTest {
        val store = stored(app(100), org(900))
        val auth = manager(store, FakeClock(0))
        auth.logout()
        assertEquals(AuthState.NeedsLogin, auth.state.value)
        assertEquals(emptyMap(), auth.headers(host))
        assertEquals(AuthState.NeedsLogin, manager(store, FakeClock(0)).state.value)
    }

    @Test
    fun aServerChangeKeepsTheTokens() {
        var config = prod
        val auth = AuthManager(prod, stored(app(100)), FakeClock(0), current = { config })
        config = open
        auth.onServerChanged()
        assertEquals(AuthState.NotRequired, auth.state.value)
        assertEquals(emptyMap(), auth.headers(host))
        config = prod
        auth.onServerChanged()
        assertEquals(AuthState.Authenticated(100_000), auth.state.value)
        assertEquals(1, auth.headers(host).size)
    }

    private fun kotlinx.coroutines.test.TestCoroutineScheduler.advanceUntilIdleIncludingBackground() {
        advanceTimeBy(10_000)
        runCurrent()
    }
}
