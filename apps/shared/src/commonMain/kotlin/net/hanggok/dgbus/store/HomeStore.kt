package net.hanggok.dgbus.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import net.hanggok.dgbus.LiveFeed
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.model.toLiveSnapshot

/**
 * Buses around the user (Nearby target, GPS fix) or inside the visible map (Area target, map
 * move). The latest of the two intents wins. All methods are safe to call from any thread; the
 * hub coalesces rapid [onMapMoved] calls. The UI must call [stop] (or [close]) when the screen
 * goes away, otherwise the subscription stays open and counts against the server's limit.
 *
 * Intents given before [start] are remembered and used to open the subscription. A switch
 * between Nearby and Area opens a fresh subscription, so views of the old kind that are still
 * in flight never show up under the new source.
 */
class HomeStore internal constructor(
    feed: LiveFeed,
    scope: CoroutineScope,
    private val nearbyRadius: Double = DEFAULT_NEARBY_RADIUS,
) : AutoCloseable {
    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private class Intent(val target: LiveTarget? = null, val started: Boolean = false)

    private val intent = MutableStateFlow(Intent())
    private val binding = LiveBinding(
        feed, scope,
        reopenOnKindChange = true,
        wanted = { intent.value.let { if (it.started) it.target else null } },
        onUpdate = ::onUpdate,
        onBadUpdate = ::onBadUpdate,
    )

    /** Opens the subscription for the last known position; without one it waits for an intent. */
    fun start() {
        intent.update { Intent(it.target, started = true) }
        binding.sync()
    }

    fun stop() {
        intent.update { Intent(it.target, started = false) }
        binding.sync()
    }

    /** Same as [stop]. */
    override fun close() = stop()

    /** A new GPS fix: switches to the Nearby target. */
    fun onLocation(lat: Double, lng: Double) = moveTo(LiveTarget.Nearby(lat, lng, nearbyRadius), HomeSource.Nearby)

    /** The map settled on a new view (center and radius in meters): switches to the Area target. */
    fun onMapMoved(lat: Double, lng: Double, r: Double) {
        // Same rules as the web (around.js): a view wider than AREA_ZOOM_OUT_R asks for a closer
        // map without subscribing; otherwise only the middle (at most AREA_MAX_R) is queried, and a
        // small move keeps the previous circle so the server starts fewer scanners.
        if (r > AREA_ZOOM_OUT_R) {
            intent.update { Intent(null, it.started) }
            binding.sync()
            _state.value = HomeUiState(source = HomeSource.Area, mode = LiveMode.Zoom, zoom = true)
            return
        }
        val nr = maxOf(1.0, kotlin.math.round(minOf(r, AREA_MAX_R)))
        val prev = intent.value.target as? LiveTarget.Area
        if (prev != null && distanceMeters(prev.lat, prev.lng, lat, lng) <= prev.r * 0.1 &&
            kotlin.math.abs(nr - prev.r) <= prev.r * 0.15
        ) return
        moveTo(LiveTarget.Area(lat, lng, nr), HomeSource.Area)
    }

    private fun moveTo(next: LiveTarget, source: HomeSource) {
        val before = intent.getAndUpdate { Intent(next, it.started) }.target
        val kindChanged = before?.let { it::class != next::class } ?: true
        if (kindChanged) _state.value = HomeUiState(source = source)
        // The first intent of a started store opens the subscription; later ones move it.
        binding.sync()
    }

    private fun onUpdate(obj: JsonObject) {
        val snap = obj.toLiveSnapshot()
        val mode = LiveMode.of(snap.mode)
        // Second line of defense next to the reopen on a kind switch: only nearby items carry `inRadius`, only area has `zoom`.
        val source = _state.value.source
        if (source == HomeSource.Area && snap.vehicles.any { it.inRadius != null }) return
        if (source == HomeSource.Nearby && mode == LiveMode.Zoom) return
        val vehicles = if (mode == LiveMode.Zoom) {
            emptyList()
        } else {
            // Stable sort by distance; vehicles without a distance go last.
            snap.vehicles.map { it.toUi() }.sortedBy { it.distM ?: Int.MAX_VALUE }
        }
        _state.update {
            it.copy(
                mode = mode,
                message = snap.message,
                zoom = mode == LiveMode.Zoom,
                refreshing = snap.refreshing == true,
                radius = snap.radius,
                vehicles = vehicles,
                updatedAt = snap.updatedAt,
            )
        }
    }

    /** A payload that does not decode: the last view stays; with none yet the screen gets an error. */
    private fun onBadUpdate(e: Exception) {
        _state.update {
            if (it.updatedAt != null || it.vehicles.isNotEmpty() || it.mode != LiveMode.Starting) it
            else it.copy(mode = LiveMode.Error, message = e.message ?: "error")
        }
    }

    internal companion object {
        const val DEFAULT_NEARBY_RADIUS = 100.0
    }
}

/** Web `AREA_MAX_R`: the largest radius the server accepts for an area query (m). */
internal const val AREA_MAX_R = 1000.0

/** Web `AREA_ZOOM_OUT_R`: a half-diagonal wider than this asks the user to zoom in (m). */
internal const val AREA_ZOOM_OUT_R = 2500.0

private fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val rad = kotlin.math.PI / 180
    val dLat = (lat2 - lat1) * rad
    val dLng = (lng2 - lng1) * rad
    val a = kotlin.math.sin(dLat / 2).let { it * it } +
        kotlin.math.cos(lat1 * rad) * kotlin.math.cos(lat2 * rad) * kotlin.math.sin(dLng / 2).let { it * it }
    return 6_371_000.0 * 2 * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1 - a))
}
