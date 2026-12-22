package net.hanggok.dgbus.auth

import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.platform.SecureStore
import kotlin.time.Clock

/**
 * Cloudflare Access session of the server in use. The user signs in once in the system browser
 * ([beginLogin], [awaitLogin]); the tokens stay in the [SecureStore] and [headers] adds the app token to every
 * request. When the app token runs out it is renewed in the background with the org token, so the login page
 * comes back only when that one has run out too.
 *
 * The open test host `test.hanggok.net` needs no login: the state is [AuthState.NotRequired] and no headers are
 * sent. [current] is read each time, and [onServerChanged] follows a change of the server; the tokens of the
 * other server are kept.
 *
 * The tokens are read from the [SecureStore] once and kept in memory. Safe to call from any thread.
 */
class AuthManager(
    config: DgbusConfig,
    private val secure: SecureStore,
    private val clock: Clock = Clock.System,
    private val gateway: AccessGateway? = null,
    /** Runs the silent renewal; without it a token that ran out needs a new login. */
    private val scope: CoroutineScope? = null,
    private val current: () -> DgbusConfig = { config },
) {
    /** The tokens in memory; expiries are epoch milliseconds, null when a token carries none. */
    private class Session(val app: String?, val org: String?) {
        val appExpiresAt = app?.let(AccessGateway::expiryOf)
        val orgExpiresAt = org?.let(AccessGateway::expiryOf)
        val headers: Map<String, String> = if (app != null) mapOf(TOKEN_HEADER to app) else emptyMap()
    }

    private val session = MutableStateFlow(Session(secure.get(KEY_APP), secure.get(KEY_ORG)))
    private val renewing = MutableStateFlow(false)

    /** Start times of the last renewals; written only while [renewing] is held. */
    private var renewals: List<Long> = emptyList()
    private val _state = MutableStateFlow(stateNow())
    val state: StateFlow<AuthState> = _state.asStateFlow()

    init {
        renewIfRunOut()
    }

    /** First step of a login: the page to open in the system browser is [PendingLogin.url]. */
    @Throws(Exception::class)
    suspend fun beginLogin(): PendingLogin {
        check(!notRequired()) { "login is not required for this server" }
        return (gateway ?: error("no login gateway")).beginLogin(current().baseUrl)
    }

    /** Second step: returns once the user has signed in and the tokens are stored. Cancel it to give up. */
    @Throws(Exception::class)
    suspend fun awaitLogin(login: PendingLogin) {
        val tokens = (gateway ?: error("no login gateway")).awaitTokens(login)
        store(tokens.app, tokens.org)
    }

    @Throws(Exception::class)
    suspend fun logout() {
        // The tokens in memory go first so no request is signed with them while the store clears.
        session.value = Session(null, null)
        secure.remove(KEY_APP)
        secure.remove(KEY_ORG)
        _state.value = stateNow()
    }

    /**
     * Headers for the next request to [host]: the app token for the server that needs it, otherwise empty.
     * Starts the renewal once the token has run out. Reads only memory.
     */
    fun headers(host: String): Map<String, String> {
        if (host != hostOf(current().baseUrl) || host == OPEN_HOST) return emptyMap()
        if (_state.value !is AuthState.Authenticated) return emptyMap()
        val s = session.value
        if (isOver(s.appExpiresAt)) {
            renewOrExpire()
            return emptyMap()
        }
        return s.headers
    }

    /**
     * The gateway refused a request (401, 403 or a redirect to its login page). Renews the token, or moves
     * [AuthState.Authenticated] to [AuthState.Expired] when that is not possible. Any other state stays.
     */
    fun onServerRejected() {
        if (_state.value is AuthState.Authenticated) renewOrExpire()
    }

    /** The server in use changed. */
    fun onServerChanged() {
        _state.value = stateNow()
        renewIfRunOut()
    }

    private fun renewIfRunOut() {
        if (_state.value is AuthState.Authenticated && isOver(session.value.appExpiresAt)) renewOrExpire()
    }

    private fun renewOrExpire() {
        val before = session.value
        val org = before.org
        if (scope == null || gateway == null || org == null || isOver(before.orgExpiresAt)) return expire()
        if (!renewing.compareAndSet(expect = false, update = true)) return
        // A gateway that keeps refusing fresh tokens (access withdrawn) must not renew forever.
        val now = clock.now().toEpochMilliseconds()
        renewals = renewals.filter { now - it < RENEW_WINDOW_MS } + now
        if (renewals.size > RENEW_MAX) {
            renewing.value = false
            return expire()
        }
        scope.launch {
            try {
                var wait = RETRY_MS
                while (!notRequired() && session.value === before) {
                    val result = try {
                        gateway.exchange(current().baseUrl, org)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null // no network: try again, the session is still good
                    }
                    if (session.value !== before) return@launch // a login or logout was faster
                    when (result) {
                        is Exchange.Ok ->
                            if (result.app == before.app) expire() else runCatching { store(result.app, org) }.onFailure { expire() }
                        Exchange.Refused -> expire()
                        null -> {
                            delay(wait)
                            wait = (wait * 2).coerceAtMost(RETRY_MAX_MS)
                            continue
                        }
                    }
                    return@launch
                }
            } finally {
                renewing.value = false
            }
        }
    }

    private fun expire() {
        _state.update { if (it is AuthState.Authenticated) AuthState.Expired else it }
    }

    /** Stores both tokens or none; a failed store leaves the previous session. */
    private fun store(app: String, org: String?) {
        val previous = session.value
        try {
            write(app, org)
        } catch (e: Throwable) {
            runCatching { write(previous.app, previous.org) }
            throw e
        }
        session.value = Session(app, org)
        _state.value = stateNow()
    }

    private fun write(app: String?, org: String?) {
        if (app != null) secure.put(KEY_APP, app) else secure.remove(KEY_APP)
        if (org != null) secure.put(KEY_ORG, org) else secure.remove(KEY_ORG)
    }

    private fun stateNow(): AuthState {
        if (notRequired()) return AuthState.NotRequired
        val s = session.value
        if (s.app == null) return AuthState.NeedsLogin
        val renewable = scope != null && gateway != null && s.org != null && !isOver(s.orgExpiresAt)
        return if (isOver(s.appExpiresAt) && !renewable) AuthState.Expired else AuthState.Authenticated(s.appExpiresAt)
    }

    private fun notRequired() = hostOf(current().baseUrl) == OPEN_HOST

    private fun isOver(expiresAt: Long?) = expiresAt != null && clock.now().toEpochMilliseconds() >= expiresAt

    internal companion object {
        const val TOKEN_HEADER = "cf-access-token"
        const val OPEN_HOST = "test.hanggok.net"
        const val KEY_APP = "access.app"
        const val KEY_ORG = "access.org"
        const val RENEW_WINDOW_MS = 60_000L
        const val RENEW_MAX = 3
        const val RETRY_MS = 2_000L
        const val RETRY_MAX_MS = 60_000L

        fun hostOf(baseUrl: String): String? = runCatching { Url(baseUrl).host }.getOrNull()
    }
}
