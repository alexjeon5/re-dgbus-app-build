package net.hanggok.dgbus.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.hanggok.dgbus.map.MapDefaults
import net.hanggok.dgbus.model.GeoIpResponse
import net.hanggok.dgbus.model.LatLng
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Public stop catalog: downloaded once by [ensure], then viewport and opposite-stop queries. */
class StopCatalog internal constructor(private val cache: StopCatalogCache) {
    private val _entries = MutableStateFlow<List<CatalogStopUi>>(emptyList())
    val entries: StateFlow<List<CatalogStopUi>> = _entries.asStateFlow()

    /** Never throws (a Kotlin exception escaping a suspend call into Swift terminates the app); retries on the next call. */
    @Throws(kotlin.coroutines.cancellation.CancellationException::class)
    suspend fun ensure() {
        if (_entries.value.isNotEmpty()) return
        try {
            _entries.value = cache.entries().map { CatalogStopUi(it.bsId, it.bsNm, it.lat, it.lng) }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (t: Throwable) { net.hanggok.dgbus.store.recordSwiftSafeError(t)
        }
    }

    /** Same-name stop (normalised, ±건너/앞N) on the other side within 300 m; null unless exactly one. */
    fun opposite(bsId: String): CatalogStopUi? = oppositeStop(_entries.value, bsId)

    /** Stops inside the box, at most [max] (the first ones in catalog order). */
    fun inBounds(sw: LatLng, ne: LatLng, max: Int = MapDefaults.CAT_MAX_MARKERS): List<CatalogStopUi> {
        val out = ArrayList<CatalogStopUi>()
        for (c in _entries.value) {
            if (c.lat < sw.lat || c.lat > ne.lat || c.lng < sw.lng || c.lng > ne.lng) continue
            out += c
            if (out.size >= max) break
        }
        return out
    }
}

data class StartPosition(val lat: Double, val lng: Double, val source: String)

private const val OPPOSITE_MAX_M = 300.0
private val whitespace = Regex("\\s")
private val sideSuffix = Regex("(?:건너|앞)\\d*$")

private fun normalizedName(name: String) = name.replace(whitespace, "").replace(sideSuffix, "")

/** Web `stop-card.js oppositeStop`: ambiguous same-name platforms are not necessarily opposite stops. */
internal fun oppositeStop(catalog: List<CatalogStopUi>, bsId: String): CatalogStopUi? {
    val here = catalog.firstOrNull { it.bsId == bsId } ?: return null
    val key = normalizedName(here.name)
    var found: CatalogStopUi? = null
    for (c in catalog) {
        if (c === here || c.name == here.name || normalizedName(c.name) != key) continue
        if (geoDistanceM(here.lat, here.lng, c.lat, c.lng) > OPPOSITE_MAX_M) continue
        if (found != null) return null
        found = c
    }
    return found
}

internal fun geoDistanceM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
    val p1 = lat1 * PI / 180
    val p2 = lat2 * PI / 180
    val dp = p2 - p1
    val dl = (lng2 - lng1) * PI / 180
    val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
    return 2 * 6_371_000.0 * asin(sqrt(a))
}

internal const val GEO_IP_MAX_KM = 60.0

private fun validLatLng(lat: Double?, lng: Double?): Boolean =
    lat != null && lng != null && lat.isFinite() && lng.isFinite() && kotlin.math.abs(lat) <= 90 && kotlin.math.abs(lng) <= 180

/** Web `position.js`: a valid GPS fix wins, else the IP lookup when source is cf|ipwho and within 60 km of the default centre. */
internal suspend fun resolveStartPosition(gpsLat: Double?, gpsLng: Double?, geoIp: suspend () -> GeoIpResponse?): StartPosition? {
    if (validLatLng(gpsLat, gpsLng)) return StartPosition(gpsLat!!, gpsLng!!, "gps")
    val r = try {
        geoIp()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) { recordSwiftSafeError(e)
        null
    } ?: return null
    if (r.source != "cf" && r.source != "ipwho") return null
    if (!validLatLng(r.lat, r.lng)) return null
    if (geoDistanceM(MapDefaults.CENTER_LAT, MapDefaults.CENTER_LNG, r.lat!!, r.lng!!) > GEO_IP_MAX_KM * 1000) return null
    return StartPosition(r.lat, r.lng, "ip")
}
