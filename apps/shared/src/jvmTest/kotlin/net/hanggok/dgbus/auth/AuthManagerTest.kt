package net.hanggok.dgbus.auth

import io.ktor.http.Url
import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.platform.PlatformDeps
import net.hanggok.dgbus.platform.SecureStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class AuthManagerTest {
    private class FakeClock(var millis: Long) : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(millis)
    }

    private val prod = DgbusConfig(baseUrl = "https://bus.example.com")
    private fun secure() = SecureStore(PlatformDeps())

    /** Starts a login and returns the callback URL the server would send back for [fragment]. */
    private fun AuthManager.callback(fragment: String, scheme: String = "dgbus", host: String = "auth"): String {
        val state = Url(loginUrl()).parameters["state"]
        return "$scheme://$host#$fragment&state=$state"
    }

    @Test
    fun testHostNeedsNoLogin() = runTest {
        val auth = AuthManager(DgbusConfig(), secure(), FakeClock(0))
        assertEquals(AuthState.NotRequired, auth.state.value)
        assertEquals(emptyMap(), auth.headers())
        assertTrue(runCatching { auth.completeLogin("dgbus://auth#id=a&secret=b") }.isFailure)
        assertEquals(AuthState.NotRequired, auth.state.value)
    }

    @Test
    fun otherHostStartsAtNeedsLogin() {
        assertEquals(AuthState.NeedsLogin, AuthManager(prod, secure(), FakeClock(0)).state.value)
    }

    @Test
    fun loginUrlPointsAtConfiguredHost() {
        val url = AuthManager(prod, secure(), FakeClock(0)).loginUrl()
        assertTrue(url.startsWith("https://bus.example.com/"), url)
        assertTrue("redirect=dgbus" in url, url)
        assertTrue(Regex("[?&]state=[0-9a-f]{32}(&|$)").containsMatchIn(url), url)
    }

    @Test
    fun callbackFragmentIsStoredAndSentAsHeaders() = runTest {
        val store = secure()
        val auth = AuthManager(prod, store, FakeClock(1_000))
        auth.completeLogin(auth.callback("id=abc.access&secret=s%2Fe%3Dcret&expiresAt=2000"))
        // expiresAt below 1e11 is epoch seconds
        assertEquals(AuthState.Authenticated(2_000_000L), auth.state.value)
        assertEquals(
            mapOf("CF-Access-Client-Id" to "abc.access", "CF-Access-Client-Secret" to "s/e=cret"),
            auth.headers(),
        )
        // a new manager over the same store restores the session
        assertEquals(AuthState.Authenticated(2_000_000L), AuthManager(prod, store, FakeClock(1_000)).state.value)
    }

    @Test
    fun callbackQueryIsAcceptedAndExpiryIsOptional() = runTest {
        val auth = AuthManager(prod, secure(), FakeClock(0))
        auth.completeLogin(Url(auth.loginUrl()).parameters["state"].let { "dgbus://auth?id=x&secret=y&expiresAt=1893456000000&state=$it" })
        assertEquals(AuthState.Authenticated(1_893_456_000_000L), auth.state.value)
        auth.completeLogin(auth.callback("id=x&secret=y"))
        assertEquals(AuthState.Authenticated(null), auth.state.value)
    }

    @Test
    fun incompleteCallbackFails() = runTest {
        val auth = AuthManager(prod, secure(), FakeClock(0))
        assertTrue(runCatching { auth.completeLogin(auth.callback("id=x")) }.isFailure)
        assertTrue(runCatching { auth.completeLogin(auth.callback("secret=y")) }.isFailure)
        assertTrue(runCatching { auth.completeLogin(auth.callback("")) }.isFailure)
        assertTrue(runCatching { auth.completeLogin(auth.callback("id=x&secret=y&expiresAt=soon")) }.isFailure)
        assertEquals(AuthState.NeedsLogin, auth.state.value)
        assertEquals(emptyMap(), auth.headers())
    }

    @Test
    fun tokenExpires() = runTest {
        val clock = FakeClock(1_000_000)
        val auth = AuthManager(prod, secure(), clock)
        auth.completeLogin(auth.callback("id=x&secret=y&expiresAt=${1_000_000 + 500_000_000_000L}"))
        assertEquals(2, auth.headers().size)
        clock.millis = 1_000_000 + 500_000_000_000L
        assertEquals(emptyMap(), auth.headers())
        assertEquals(AuthState.Expired, auth.state.value)
    }

    @Test
    fun expiredTokenIsExpiredOnStart() = runTest {
        val store = secure()
        AuthManager(prod, store, FakeClock(0)).let { it.completeLogin(it.callback("id=x&secret=y&expiresAt=5000000000000")) }
        val later = AuthManager(prod, store, FakeClock(5_000_000_000_000L))
        assertEquals(AuthState.Expired, later.state.value)
    }

    @Test
    fun logoutClearsToken() = runTest {
        val store = secure()
        val auth = AuthManager(prod, store, FakeClock(0))
        auth.completeLogin(auth.callback("id=x&secret=y"))
        auth.logout()
        assertEquals(AuthState.NeedsLogin, auth.state.value)
        assertEquals(emptyMap(), auth.headers())
        assertEquals(AuthState.NeedsLogin, AuthManager(prod, store, FakeClock(0)).state.value)
    }

    @Test
    fun loginStateIsRandomPerLogin() {
        val auth = AuthManager(prod, secure(), FakeClock(0))
        val a = Url(auth.loginUrl()).parameters["state"]
        val b = Url(auth.loginUrl()).parameters["state"]
        assertNotEquals(a, b)
    }

    @Test
    fun callbackWithWrongSchemeOrHostIsRejected() = runTest {
        val auth = AuthManager(prod, secure(), FakeClock(0))
        val state = Url(auth.loginUrl()).parameters["state"]
        val bad = listOf(
            "https://auth#id=x&secret=y&state=$state",
            "dgbus2://auth#id=x&secret=y&state=$state",
            "dgbus://evil.example#id=x&secret=y&state=$state",
            "dgbus://auth.evil.example#id=x&secret=y&state=$state",
            "dgbus://auth/evil#id=x&secret=y&state=$state",
            "dgbus://user@auth#id=x&secret=y&state=$state",
        )
        for (url in bad) {
            assertTrue(runCatching { auth.completeLogin(url) }.isFailure, url)
            assertEquals(AuthState.NeedsLogin, auth.state.value, url)
        }
        // the rejected callbacks did not use up the login in progress
        auth.completeLogin("dgbus://auth#id=x&secret=y&state=$state")
        assertEquals(AuthState.Authenticated(null), auth.state.value)
    }

    @Test
    fun callbackWithoutOrWithWrongStateIsRejected() = runTest {
        val auth = AuthManager(prod, secure(), FakeClock(0))
        val wrong = listOf("", "&state=", "&state=abc", "&state=${"0".repeat(32)}")
        for (extra in wrong) {
            auth.loginUrl()
            assertTrue(runCatching { auth.completeLogin("dgbus://auth#id=x&secret=y$extra") }.isFailure, extra)
            assertEquals(AuthState.NeedsLogin, auth.state.value, extra)
            assertEquals(emptyMap(), auth.headers(), extra)
        }
        // the state of an earlier login is not valid after a newer loginUrl()
        val old = Url(auth.loginUrl()).parameters["state"]
        auth.loginUrl()
        assertTrue(runCatching { auth.completeLogin("dgbus://auth#id=x&secret=y&state=$old") }.isFailure)
    }

    @Test
    fun callbackWithoutLoginInProgressIsRejected() = runTest {
        val auth = AuthManager(prod, secure(), FakeClock(0))
        assertTrue(runCatching { auth.completeLogin("dgbus://auth#id=x&secret=y&state=abc") }.isFailure)
        assertTrue(runCatching { auth.completeLogin("dgbus://auth#id=x&secret=y&state=") }.isFailure)
        assertEquals(AuthState.NeedsLogin, auth.state.value)
    }

    @Test
    fun loginStateIsSingleUse() = runTest {
        val auth = AuthManager(prod, secure(), FakeClock(0))
        val callback = auth.callback("id=x&secret=y")
        auth.completeLogin(callback)
        assertEquals(AuthState.Authenticated(null), auth.state.value)
        auth.logout()
        // the same callback again (replay) does nothing
        assertTrue(runCatching { auth.completeLogin(callback) }.isFailure)
        assertEquals(AuthState.NeedsLogin, auth.state.value)
    }

    @Test
    fun pendingLoginSurvivesAManagerRestart() = runTest {
        val store = secure()
        val state = Url(AuthManager(prod, store, FakeClock(0)).loginUrl()).parameters["state"]
        val restarted = AuthManager(prod, store, FakeClock(0))
        restarted.completeLogin("dgbus://auth#id=x&secret=y&state=$state")
        assertEquals(AuthState.Authenticated(null), restarted.state.value)
    }

    @Test
    fun headersDoNotReadTheStoreOnEveryRequest() = runTest {
        val store = secure()
        val auth = AuthManager(prod, store, FakeClock(0))
        auth.completeLogin(auth.callback("id=x&secret=y&expiresAt=5000000000000"))
        val before = store.getCount
        repeat(50) { assertEquals(2, auth.headers().size) }
        assertEquals(before, store.getCount)

        // a manager that starts on a stored token reads it once, not per request
        val restarted = AuthManager(prod, store, FakeClock(0))
        val afterStart = store.getCount
        repeat(50) { assertEquals(2, restarted.headers().size) }
        assertEquals(afterStart, store.getCount)
    }

    @Test
    fun logoutAndNewLoginReplaceTheCachedToken() = runTest {
        val auth = AuthManager(prod, secure(), FakeClock(0))
        auth.completeLogin(auth.callback("id=one&secret=1"))
        assertEquals("one", auth.headers()["CF-Access-Client-Id"])
        auth.completeLogin(auth.callback("id=two&secret=2"))
        assertEquals("two", auth.headers()["CF-Access-Client-Id"])
        auth.logout()
        assertEquals(emptyMap(), auth.headers())
    }

    @Test
    fun failedStoreLeavesNoSessionAndKeepsThePreviousOne() = runTest {
        val store = secure()
        val auth = AuthManager(prod, store, FakeClock(0))
        auth.completeLogin(auth.callback("id=old&secret=oldsecret"))
        store.beforePut = { key -> if (key == "auth.secret") throw IllegalStateException("keychain refused") }
        val failure = runCatching { auth.completeLogin(auth.callback("id=new&secret=newsecret")) }
        assertTrue(failure.isFailure)
        store.beforePut = {}
        assertEquals(AuthState.Authenticated(null), auth.state.value)
        assertEquals("old", auth.headers()["CF-Access-Client-Id"])
        // nothing half-written: a restart sees the old token, not a mix
        val restarted = AuthManager(prod, store, FakeClock(0))
        assertEquals("old", restarted.headers()["CF-Access-Client-Id"])
        assertEquals("oldsecret", restarted.headers()["CF-Access-Client-Secret"])
    }

    @Test
    fun failedStoreWithoutPreviousSessionStaysLoggedOut() = runTest {
        val store = secure()
        val auth = AuthManager(prod, store, FakeClock(0))
        store.beforePut = { key -> if (key == "auth.secret") throw IllegalStateException("keychain refused") }
        assertTrue(runCatching { auth.completeLogin(auth.callback("id=new&secret=newsecret")) }.isFailure)
        store.beforePut = {}
        assertEquals(AuthState.NeedsLogin, auth.state.value)
        assertEquals(emptyMap(), auth.headers())
        assertEquals(AuthState.NeedsLogin, AuthManager(prod, store, FakeClock(0)).state.value)
    }

    @Test
    fun serverRejectionExpiresAnAuthenticatedSession() = runTest {
        val auth = AuthManager(prod, secure(), FakeClock(0))
        auth.completeLogin(auth.callback("id=x&secret=y"))
        auth.onServerRejected()
        assertEquals(AuthState.Expired, auth.state.value)
        assertEquals(emptyMap(), auth.headers())
        auth.onServerRejected() // idempotent
        assertEquals(AuthState.Expired, auth.state.value)
        // logging in again recovers
        auth.completeLogin(auth.callback("id=x&secret=y"))
        assertEquals(AuthState.Authenticated(null), auth.state.value)
        assertEquals(2, auth.headers().size)
    }

    @Test
    fun serverRejectionChangesNothingElse() = runTest {
        val loggedOut = AuthManager(prod, secure(), FakeClock(0))
        loggedOut.onServerRejected()
        assertEquals(AuthState.NeedsLogin, loggedOut.state.value)

        val open = AuthManager(DgbusConfig(), secure(), FakeClock(0))
        open.onServerRejected()
        assertEquals(AuthState.NotRequired, open.state.value)
    }
}
