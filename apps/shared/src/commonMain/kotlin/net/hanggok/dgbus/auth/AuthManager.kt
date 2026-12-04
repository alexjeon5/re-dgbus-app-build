package net.hanggok.dgbus.auth

import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.parseQueryString
import io.ktor.http.takeFrom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.platform.SecureStore
import net.hanggok.dgbus.platform.secureRandomBytes
import kotlin.time.Clock

/**
 * Cloudflare Access service-token auth. The user signs in once in the system browser
 * ([loginUrl]); the browser returns to the app with a callback URL that carries the issued
 * token, which [completeLogin] stores in the [SecureStore]. From then on [headers] adds
 * `CF-Access-Client-Id` / `CF-Access-Client-Secret` to every request.
 *
 * Callback URL (the server-side issuing endpoint is not built yet; this is the agreed shape):
 * `dgbus://auth#id=<client id>&secret=<client secret>&state=<state>&expiresAt=<epoch>`. The
 * scheme and host must be exactly `dgbus` and `auth`. `state` is the random value that
 * [loginUrl] put into the login page URL; the server echoes it back, and it is accepted once.
 * The parameters are read from the fragment, or from the query when there is no fragment.
 * `expiresAt` is optional; values below 100_000_000_000 are read as epoch seconds, larger ones
 * as epoch milliseconds, and it is kept as epoch milliseconds.
 *
 * The open test host `test.hanggok.net` needs no login: the state is [AuthState.NotRequired]
 * and no headers are sent.
 *
 * The token is read from the [SecureStore] once and kept in memory, so [headers] is cheap on
 * every request. Safe to call from any thread.
 */
class AuthManager(
    private val config: DgbusConfig,
    private val secure: SecureStore,
    private val clock: Clock = Clock.System,
) {
    /** What is stored: null parts mean "not stored". [headers] is prebuilt for the hot path. */
    private class Token(val id: String?, val secret: String?, val expiresAt: Long?) {
        val headers: Map<String, String> =
            if (id != null && secret != null) {
                mapOf("CF-Access-Client-Id" to id, "CF-Access-Client-Secret" to secret)
            } else {
                emptyMap()
            }
        val complete: Boolean get() = id != null && secret != null
    }

    private val notRequired = hostOf(config.baseUrl) == OPEN_HOST
    private val cache = MutableStateFlow<Token?>(null)
    private val pendingState = MutableStateFlow<String?>(null)
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<AuthState> = _state.asStateFlow()

    /**
     * Page that starts the login in the system browser. Adds a fresh random `state` that the
     * callback must return; a second call replaces the first one.
     */
    fun loginUrl(): String {
        val loginState = newLoginState()
        pendingState.value = loginState
        // Kept in the secure store too so a login survives the app being killed in the browser.
        // Memory alone still works when the store refuses the write.
        runCatching { secure.put(KEY_LOGIN_STATE, loginState) }
        val url = URLBuilder().takeFrom(config.baseUrl.trimEnd('/') + LOGIN_PATH)
        url.parameters.append("redirect", CALLBACK)
        url.parameters.append("state", loginState)
        return url.buildString()
    }

    /**
     * Stores the token carried by [callbackUrl]. Throws when the URL is not `dgbus://auth`, when
     * its `state` is missing or not the one from the last [loginUrl] (a state is accepted once),
     * when it has no id or no secret, when the host needs no login, or when the token cannot be
     * stored (callable from Swift as a throwing call). A failed store leaves the previous token.
     */
    @Throws(Exception::class)
    suspend fun completeLogin(callbackUrl: String) {
        if (notRequired) throw IllegalStateException("login is not required for this host")
        val url = Url(callbackUrl)
        if (!url.protocol.name.equals(CALLBACK_SCHEME, ignoreCase = true) ||
            !url.host.equals(CALLBACK_HOST, ignoreCase = true) ||
            url.user != null || url.password != null ||
            (url.encodedPath.isNotEmpty() && url.encodedPath != "/")
        ) {
            error("callback is not $CALLBACK")
        }
        val params = parse(url)
        val expectedState = consumeLoginState() ?: error("no login in progress")
        if (params["state"] != expectedState) error("callback state does not match")
        val id = params["id"]?.takeIf { it.isNotBlank() } ?: error("callback has no id")
        val secret = params["secret"]?.takeIf { it.isNotBlank() } ?: error("callback has no secret")
        val expiresAt = params["expiresAt"]?.let { raw ->
            val n = raw.toLongOrNull() ?: error("invalid expiresAt")
            if (n < SECONDS_LIMIT) n * 1000 else n
        }
        val previous = token()
        try {
            secure.put(KEY_ID, id)
            secure.put(KEY_SECRET, secret)
            if (expiresAt != null) secure.put(KEY_EXPIRES, expiresAt.toString()) else secure.remove(KEY_EXPIRES)
        } catch (e: Throwable) {
            restore(previous)
            throw e
        }
        cache.value = Token(id, secret, expiresAt)
        _state.value = AuthState.Authenticated(expiresAt)
    }

    suspend fun logout() {
        // The in-memory token goes first so no request is signed with it while the store clears.
        cache.value = Token(null, null, null)
        pendingState.value = null
        secure.remove(KEY_ID)
        secure.remove(KEY_SECRET)
        secure.remove(KEY_EXPIRES)
        secure.remove(KEY_LOGIN_STATE)
        if (!notRequired) _state.value = AuthState.NeedsLogin
    }

    /**
     * Headers for the next request: the service token while authenticated, otherwise empty.
     * Also moves the state to [AuthState.Expired] once the token has run out. Reads only memory.
     */
    fun headers(): Map<String, String> {
        if (notRequired) return emptyMap()
        val current = _state.value
        if (current !is AuthState.Authenticated) return emptyMap()
        val token = token()
        val expiresAt = token.expiresAt
        if (expiresAt != null && clock.now().toEpochMilliseconds() >= expiresAt) {
            _state.update { if (it is AuthState.Authenticated) AuthState.Expired else it }
            return emptyMap()
        }
        return token.headers
    }

    /**
     * The server refused the token (the access gateway answered 401/403 or a redirect to its login
     * page, or the WebSocket upgrade was refused). Moves [AuthState.Authenticated] to
     * [AuthState.Expired]; any other state stays. Idempotent; a later [completeLogin] recovers.
     */
    fun onServerRejected() {
        _state.update { if (it is AuthState.Authenticated) AuthState.Expired else it }
    }

    private fun initialState(): AuthState {
        if (notRequired) return AuthState.NotRequired
        val token = token()
        if (!token.complete) return AuthState.NeedsLogin
        val expiresAt = token.expiresAt
        if (expiresAt != null && clock.now().toEpochMilliseconds() >= expiresAt) return AuthState.Expired
        return AuthState.Authenticated(expiresAt)
    }

    /** The token in memory; the first call reads the store, a concurrent login or logout wins. */
    private fun token(): Token {
        cache.value?.let { return it }
        val loaded = Token(
            secure.get(KEY_ID),
            secure.get(KEY_SECRET),
            secure.get(KEY_EXPIRES)?.toLongOrNull(),
        )
        cache.compareAndSet(null, loaded)
        return cache.value ?: loaded
    }

    /** Takes the pending login state (memory first, then the store); it can be used only once. */
    private fun consumeLoginState(): String? {
        val inMemory = pendingState.getAndUpdate { null }
        val stored = runCatching { secure.get(KEY_LOGIN_STATE) }.getOrNull()
        runCatching { secure.remove(KEY_LOGIN_STATE) }
        return inMemory ?: stored
    }

    private fun restore(previous: Token) {
        runCatching {
            if (previous.id != null) secure.put(KEY_ID, previous.id) else secure.remove(KEY_ID)
            if (previous.secret != null) secure.put(KEY_SECRET, previous.secret) else secure.remove(KEY_SECRET)
            if (previous.expiresAt != null) secure.put(KEY_EXPIRES, previous.expiresAt.toString()) else secure.remove(KEY_EXPIRES)
        }
    }

    private fun parse(url: Url): Map<String, String> {
        val raw = url.encodedFragment.ifEmpty { url.encodedQuery }
        val out = HashMap<String, String>()
        parseQueryString(raw).forEach { name, values -> values.firstOrNull()?.let { out[name] = it } }
        return out
    }

    private fun newLoginState(): String =
        secureRandomBytes(LOGIN_STATE_BYTES).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    private companion object {
        const val OPEN_HOST = "test.hanggok.net"
        const val LOGIN_PATH = "/app/login"
        const val CALLBACK_SCHEME = "dgbus"
        const val CALLBACK_HOST = "auth"
        const val CALLBACK = "$CALLBACK_SCHEME://$CALLBACK_HOST"
        const val KEY_ID = "auth.id"
        const val KEY_SECRET = "auth.secret"
        const val KEY_EXPIRES = "auth.expiresAt"
        const val KEY_LOGIN_STATE = "auth.loginState"
        const val SECONDS_LIMIT = 100_000_000_000L
        const val LOGIN_STATE_BYTES = 16

        fun hostOf(baseUrl: String): String? = runCatching { Url(baseUrl).host }.getOrNull()
    }
}
