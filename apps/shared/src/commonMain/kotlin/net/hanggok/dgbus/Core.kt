package net.hanggok.dgbus

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

/** Fixed core types shared by all parts of the shared module. Do not rename (see apps/ARCHITECTURE.md). */
data class DgbusConfig(
    val baseUrl: String = "https://test.hanggok.net",
    val protocolVersion: Int = 2,
    /** False for a server without the v2 WebSocket: the hub uses v1 polling only. */
    val liveSocket: Boolean = true,
    /** Build number of this app, 0 when unknown (then no update check runs). */
    val appBuild: Int = 0,
    /** Folder with `latest.json` for the update check; blank turns the check off. */
    val updateBaseUrl: String = "",
)

sealed interface ConnectionState {
    data object Connecting : ConnectionState
    data object Live : ConnectionState
    /** v1 polling fallback is active. */
    data object Polling : ConnectionState
    data object Offline : ConnectionState
    data object UpdateRequired : ConnectionState
}

/** Region is taken from the server's `co` field (dg/gs/yc), never inferred from route-number shape. */
enum class Region { Daegu, Gyeongsan, Yeongcheon, Unknown }

data class RouteSpec(val routeId: String, val routeTCd: String? = null)

/** What a live subscription watches. Mirrors v2 `sub.target`. */
sealed interface LiveTarget {
    data class Routes(val routes: List<RouteSpec>) : LiveTarget
    data class Area(val lat: Double, val lng: Double, val r: Double) : LiveTarget
    data class Nearby(val lat: Double, val lng: Double, val r: Double) : LiveTarget
    data class Stop(val bsId: String) : LiveTarget
}

/** Fetches one v1 response for a target (used for polling fallback and for stop/one-shot reads). */
fun interface V1Fetcher {
    suspend fun fetch(target: LiveTarget): JsonObject
}

/** Entry point of the live data layer. Implemented by the v2 hub (WebSocket + v1 polling fallback). */
interface LiveFeed {
    val connection: StateFlow<ConnectionState>

    /** Opens a subscription. Collecting `updates` is optional; call `close()` to end it. */
    fun open(target: LiveTarget): LiveSubscription

    /** Reconnect right now instead of waiting for the backoff. Default: nothing. */
    fun retryNow() {}

    /** The app came to the foreground: reconnect / re-sync if needed. Default: nothing. */
    fun onForeground() {}

    /** The app went to the background. Default: nothing. */
    fun onBackground() {}
}

interface LiveSubscription {
    /**
     * The complete v1 response object (same shape as the matching `GET /api/...`) every time the
     * reduced state changes, plus a re-delivery about once per second while connected
     * (protocol.md "When to run it"). For `Stop` targets: each snap is the whole response.
     */
    val updates: Flow<JsonObject>

    /** Replace the target (map move / new GPS fix) with the same id and a fresh gen. */
    fun replace(target: LiveTarget)

    fun close()
}
