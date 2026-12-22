package net.hanggok.dgbus.auth

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.crypto.NaclBox
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AccessGatewayTest {
    private val base = "https://bus.example.com"
    private val secret = "a172cedcae47474b615c54d510a5d84a8dea3032e958587430b413538be3f333".hexToByteArray()

    /** `{app_token, org_token}` sealed by libsodium for [secret]. */
    private val sealed = "YXOPgq3xPqY6LibO2xs4547f3gzxgl39SxAuH8rsR/K5OtHRiIGabkc2i9Z7sVFw2sbLhwFPe0j/zGGemgrv+xKeuTuSbHzjFLYbSmwUM7jpS+DJfiZ7WqWuK5VFZD0CpWK9k9e4k2xuUBxrr0svTYgZcVUkv/xVfCI70NvnqTBBaNGrFvgJ7WPsrSMf3puwfT4aHRaPKuWdiSJ1iyJDn+f94sHqIeRDpVvF7GDRVqdgaUbZMoHZrMa0WY1J/Xf3ac8gUy2WWEIr9nsVAqEjpVSrmBsGZ6oFKptvmFlscTVBtC07TnbxK6OaT6O37j2sbxNynUy2"
    private val senderKey = "rxhVyV5WGzRkxs5GodeRTeYYPPsWKc7PnOH4qCUzJ2s="
    private val seen = mutableListOf<HttpRequestData>()

    private fun TestScope.gateway(answer: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) = AccessGateway(
        HttpClient(
            MockEngine(MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { seen += it; answer(it) }
            }),
        ) {
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout)
        },
    ) { NaclBox.keyPair(secret) }

    private fun MockRequestHandleScope.redirect(to: String, cookie: String? = null) = respond(
        "", HttpStatusCode.Found,
        if (cookie == null) headersOf(HttpHeaders.Location, to)
        else headersOf(HttpHeaders.Location to listOf(to), HttpHeaders.SetCookie to listOf(cookie)),
    )

    @Test
    fun loginOpensTheCliPageAndReadsTheSealedTokens() = runTest {
        var polls = 0
        val g = gateway { request ->
            when {
                request.url.host == "bus.example.com" ->
                    respond("", HttpStatusCode.OK, headersOf("cf-access-metadata", testJwt("""{"aud":"aud1"}""")))
                ++polls < 3 -> respond("", HttpStatusCode.NotFound)
                else -> respond(sealed, HttpStatusCode.OK, headersOf("service-public-key", senderKey))
            }
        }
        val login = g.beginLogin(base)
        val url = Url(login.url)
        assertEquals("bus.example.com", url.host)
        assertEquals("/cdn-cgi/access/cli", url.encodedPath)
        assertEquals("aud1", url.parameters["aud"])
        assertEquals("true", url.parameters["send_org_token"])
        assertEquals(login.id, url.parameters["token"])
        val back = Url(url.parameters["redirect_url"]!!)
        assertEquals("bus.example.com", back.host)
        assertEquals(login.id, back.parameters["token"])

        val tokens = g.awaitTokens(login)
        assertEquals(3, polls)
        assertEquals("https://login.cloudflareaccess.org/transfer/${login.id}", Url(seen.last().url.toString()).toString().replace("%3D", "="))
        assertEquals(2_000_000L, AccessGateway.expiryOf(tokens.app))
        assertEquals(9_000_000L, AccessGateway.expiryOf(tokens.org!!))
    }

    @Test
    fun anAnswerThatDoesNotOpenEndsTheLogin() = runTest {
        val g = gateway { request ->
            if (request.url.host == "bus.example.com") {
                respond("", HttpStatusCode.OK, headersOf("cf-access-metadata", testJwt("""{"aud":"aud1"}""")))
            } else {
                respond("AAAA" + sealed.drop(4), HttpStatusCode.OK, headersOf("service-public-key", senderKey))
            }
        }
        val login = g.beginLogin(base)
        assertFails { g.awaitTokens(login) }
        assertEquals(2, seen.size)
    }

    private val org = testJwt("""{"iss":"https://team.cloudflareaccess.com","exp":9000}""")

    @Test
    fun exchangeFollowsTheThreeStepsAndSendsTheOrgTokenOnlyToTheTeamDomain() = runTest {
        val g = gateway { request ->
            when (request.url.host + request.url.encodedPath) {
                "bus.example.com", "bus.example.com/" ->
                    redirect("https://team.cloudflareaccess.com/cdn-cgi/access/login/bus.example.com?kid=x", "CF_AppSession=sess; Path=/")
                "team.cloudflareaccess.com/cdn-cgi/access/login/bus.example.com" ->
                    redirect("https://bus.example.com/cdn-cgi/access/authorized?nonce=1")
                else -> redirect("https://bus.example.com/", "CF_AppSession=; Expires=Thu, 01 Jan 1970 00:00:00 GMT, CF_Authorization=new.app.token; Path=/")
            }
        }
        assertEquals("new.app.token", assertIs<Exchange.Ok>(g.exchange(base, org)).app)
        assertEquals(listOf(null, "CF_Authorization=$org", "CF_AppSession=sess"), seen.map { it.headers[HttpHeaders.Cookie] })
        assertEquals("team.cloudflareaccess.com", seen[1].url.host)
    }

    @Test
    fun exchangeRefusesAnyOtherHost() = runTest {
        val other = gateway { redirect("https://team.cloudflareaccess.com.evil.test/cdn-cgi/access/login") }
        assertEquals(Exchange.Refused, other.exchange(base, org))
        assertTrue(seen.none { it.headers[HttpHeaders.Cookie] != null })
        val foreign = testJwt("""{"iss":"https://evil.test","exp":9000}""")
        assertEquals(Exchange.Refused, gateway { redirect("https://evil.test/cdn-cgi/access/login") }.exchange(base, foreign))
        assertTrue(seen.none { it.headers[HttpHeaders.Cookie] != null })
    }

    @Test
    fun exchangeThatEndsAtTheLoginPageIsRefusedAndAnOutageIsAnError() = runTest {
        val loginPage = gateway { request ->
            if (request.url.host == "bus.example.com") redirect("https://team.cloudflareaccess.com/cdn-cgi/access/login/x")
            else respond("<html>", HttpStatusCode.OK)
        }
        assertEquals(Exchange.Refused, loginPage.exchange(base, org))
        assertFails { gateway { respond("", HttpStatusCode.BadGateway) }.exchange(base, org) }
    }

    @Test
    fun cookiesAreFoundInJoinedHeaders() {
        val joined = "CF_AppSession=a1; Expires=Wed, 23 Dec 2026 17:11:56 GMT; Path=/, CF_Authorization=x.y-z_.q; HttpOnly"
        assertEquals("a1", AccessGateway.cookieIn(joined, "CF_AppSession"))
        assertEquals("x.y-z_.q", AccessGateway.cookieIn(joined, "CF_Authorization"))
        assertEquals(null, AccessGateway.cookieIn("X_CF_Authorization=1", "CF_Authorization"))
    }
}
