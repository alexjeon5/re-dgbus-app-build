package net.hanggok.dgbus

import com.russhwolf.settings.Settings
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import net.hanggok.dgbus.auth.AuthState
import net.hanggok.dgbus.api.DgbusApi
import net.hanggok.dgbus.api.createHttpClient
import net.hanggok.dgbus.auth.AccessGateway
import net.hanggok.dgbus.auth.AuthManager
import net.hanggok.dgbus.live.LiveHub
import net.hanggok.dgbus.platform.PlatformDeps
import net.hanggok.dgbus.platform.SecureStore
import net.hanggok.dgbus.platform.createSettings
import net.hanggok.dgbus.store.FavoritesStore
import net.hanggok.dgbus.store.HomeStore
import net.hanggok.dgbus.store.RouteStore
import net.hanggok.dgbus.store.SearchStore
import net.hanggok.dgbus.store.SettingsStore
import net.hanggok.dgbus.store.StopCatalogCache
import net.hanggok.dgbus.store.StopStore
import net.hanggok.dgbus.store.systemNowMs
import net.hanggok.dgbus.update.AppUpdates

/**
 * Entry point of the shared module, one per app process:
 * `SecureStore -> AuthManager -> HttpClient (auth headers) -> DgbusApi -> LiveHub`.
 * The stores it hands out share the one live connection.
 *
 * Lifetime: every screen store that was started keeps its live subscription (and counts against
 * the server's subscription limit) until the UI calls its `stop()` (or `close()`) when the screen
 * goes away. [close] ends the whole module and is only for the end of the process or a test.
 */
class Dgbus private constructor(parts: Parts) : AutoCloseable {

    /** Production wiring. */
    constructor(config: DgbusConfig, platform: PlatformDeps) : this(Parts.create(config, platform))

    /** Test wiring: every collaborator is given. */
    internal constructor(
        auth: AuthManager,
        feed: LiveFeed,
        api: DgbusApi,
        favorites: FavoritesStore,
        settings: SettingsStore,
        scope: CoroutineScope,
        closeables: List<AutoCloseable> = emptyList(),
        prefs: Settings? = null,
        nowMs: () -> Long = ::systemNowMs,
    ) : this(Parts(auth, feed, api, favorites, settings, scope, closeables, prefs, nowMs))

    private class Parts(
        val auth: AuthManager,
        val feed: LiveFeed,
        val api: DgbusApi,
        val favorites: FavoritesStore,
        val settings: SettingsStore,
        val scope: CoroutineScope,
        /** Closed by [close] in this order before the scope ends (hub, HTTP client...). */
        val closeables: List<AutoCloseable> = emptyList(),
        /** Plain preferences, also used by the recent-search list; null keeps it in memory. */
        val prefs: Settings? = null,
        /** Wall clock of the notice bar (toast expiry); tests inject their own. */
        val nowMs: () -> Long = ::systemNowMs,
        val servers: ServerStore = ServerStore(prefs),
        val config: DgbusConfig = DgbusConfig(),
        val updateClient: HttpClient? = null,
    ) {
        companion object {
            fun create(config: DgbusConfig, platform: PlatformDeps): Parts {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + uncaughtHandler)
                val prefs: Settings = createSettings(platform)
                val servers = ServerStore(prefs, config)
                val current = { servers.config }
                val loginClient = AccessGateway.httpClient()
                val auth = AuthManager(
                    config, SecureStore(platform), gateway = AccessGateway(loginClient), scope = scope, current = current,
                )
                // The client adds the auth headers to every request, the WebSocket handshake included.
                val client = createHttpClient(config, auth::headers, onAuthRejected = auth::onServerRejected, current = current)
                val api = DgbusApi(client, config)
                val hub = LiveHub(config, client, api, scope, onAuthRejected = auth::onServerRejected, current = current)
                scope.launch {
                    servers.current.drop(1).collect {
                        auth.onServerChanged()
                        hub.onServerChanged()
                    }
                }
                // A new login wakes the hub out of its auth pause.
                scope.launch {
                    auth.state.collect { if (it is AuthState.Authenticated) hub.retryNow() }
                }
                val updateClient = AppUpdates.httpClient()
                return Parts(
                    auth, hub, api, FavoritesStore(prefs), SettingsStore(prefs), scope,
                    closeables = listOf(client, loginClient, updateClient).map { AutoCloseable { it.close() } }, prefs = prefs,
                    servers = servers, config = config, updateClient = updateClient,
                )
            }
        }
    }

    private val feed = parts.feed
    private val api = parts.api
    private val scope = parts.scope
    private val closeables = parts.closeables
    private val prefs = parts.prefs
    private val nowMs = parts.nowMs
    private val closed = MutableStateFlow(false)
    private val catalog = StopCatalogCache(api)
    private val timetable = net.hanggok.dgbus.store.TimetableRepository(api, scope = scope)

    val auth: AuthManager = parts.auth
    val favorites: FavoritesStore = parts.favorites
    val settings: SettingsStore = parts.settings

    /** The server in use; [ServerStore.select] switches the running app over. */
    val servers: ServerStore = parts.servers

    val connection: StateFlow<ConnectionState> get() = feed.connection

    fun homeStore(): HomeStore = HomeStore(feed, scope, api = api, catalog = catalog, favorites = favorites, settings = settings)

    fun routeStore(routeId: String): RouteStore =
        RouteStore(routeId, feed, api, scope, favorites = favorites, settings = settings, catalog = catalog)

    /** [routeNo] (e.g. from the search hit title) lets the store look up the branch labels and route types at once. */
    fun routeStore(routeId: String, routeNo: String?): RouteStore = RouteStore(routeId, feed, api, scope, routeNoHint = routeNo, favorites = favorites, settings = settings, catalog = catalog)

    /** The app came to the foreground: reconnects a dead socket. Call from the app lifecycle (Android onStart/onResume, iOS scenePhase active). */
    fun onForeground() {
        feed.onForeground()
        updates?.checkSometimes()
    }

    /** The app went to the background. */
    fun onBackground() = feed.onBackground()

    /** Reconnect now instead of waiting for the backoff (e.g. a "retry" button). */
    fun retryNow() = feed.retryNow()

    fun stopStore(bsId: String): StopStore = StopStore(
        bsId, feed, api, scope, catalog = catalog, timetable = timetable, favorites = favorites, settings = settings,
        stopCatalog = stopCatalogPublic,
    )

    fun searchStore(): SearchStore = SearchStore(api, scope)

    private val stopCatalogPublic by lazy { net.hanggok.dgbus.store.StopCatalog(catalog) }

    /** Public stop catalog (viewport query, opposite stop). */
    fun stopCatalog(): net.hanggok.dgbus.store.StopCatalog = stopCatalogPublic

    /** GPS fix if given, else `/api/geo/ip` (source cf|ipwho, within 60 km of the default centre). */
    /** Never throws: a failed geo-IP lookup gives null (an exception escaping into Swift terminates the app). */
    @Throws(kotlin.coroutines.cancellation.CancellationException::class)
    suspend fun startPosition(gpsLat: Double?, gpsLng: Double?): net.hanggok.dgbus.store.StartPosition? =
        try {
            net.hanggok.dgbus.store.resolveStartPosition(gpsLat, gpsLng) { api.geoIp() }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (t: Throwable) { net.hanggok.dgbus.store.recordSwiftSafeError(t)
            null
        }

    private val recentStore by lazy { net.hanggok.dgbus.store.RecentStore(prefs) }
    fun recents(): net.hanggok.dgbus.store.RecentStore = recentStore

    private val noticeCenter by lazy { net.hanggok.dgbus.store.NoticeCenter(nowMs) }
    fun notices(): net.hanggok.dgbus.store.NoticeCenter = noticeCenter

    /** Newer builds of the app; null in tests. */
    val updates: AppUpdates? = parts.updateClient?.let { client ->
        AppUpdates(parts.config.updateBaseUrl, parts.config.appBuild, client, scope)
    }

    fun rideController(routeStore: RouteStore): net.hanggok.dgbus.store.RideController =
        net.hanggok.dgbus.store.RideController(routeStore, prefs, settings.layers, noticeCenter)

    /** Closes the live connection and the HTTP client and cancels everything the stores run. Idempotent. */
    override fun close() {
        if (!closed.compareAndSet(expect = false, update = true)) return
        for (c in closeables) runCatching { c.close() }
        scope.cancel()
    }

    private companion object {
        /** A failure in a store coroutine must not take the app process down. */
        val uncaughtHandler = CoroutineExceptionHandler { _, _ -> }
    }
}
