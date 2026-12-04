package net.hanggok.dgbus.store

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import net.hanggok.dgbus.Region

enum class FavoriteKind { Route, Stop }

@Serializable
data class Favorite(
    val id: String,
    val kind: FavoriteKind,
    val title: String,
    val subtitle: String? = null,
    val region: Region = Region.Unknown,
    /** Stop favourites: the stop id (also in [id]-less old entries it is derived from [id]). */
    val bsId: String? = null,
    /** Stop favourite alias, at most 12 characters. */
    val alias: String = "",
    /** Stop favourite route-number filter; empty = all routes. */
    val routes: List<String> = emptyList(),
    val lat: Double? = null,
    val lng: Double? = null,
    /** Route favourite fields. */
    val routeNo: String? = null,
    val routeTCd: String? = null,
    val dir: String? = null,
    val routeId: String? = null,
)

enum class FavSort { Near, Custom }

/** Web `fav-sort.js sortStopFavs`: Near sorts by distance to the position (no coordinates last, ties keep order); Custom or no position keeps the order. */
fun sortStopFavs(favs: List<Favorite>, lat: Double?, lng: Double?, mode: FavSort): List<Favorite> {
    if (mode != FavSort.Near || lat == null || lng == null) return favs.toList()
    return favs.withIndex().map { (i, f) ->
        val fl = f.lat
        val fg = f.lng
        val d = if (fl != null && fg != null && fl.isFinite() && fg.isFinite()) geoDistanceM(lat, lng, fl, fg) else Double.POSITIVE_INFINITY
        Triple(f, i, d)
    }.sortedWith(compareBy<Triple<Favorite, Int, Double>> { it.third }.thenBy { it.second }).map { it.first }
}

/** Web `shouldResort`: true when the position moved more than [thresholdM], or appeared/disappeared. */
fun shouldResort(prev: net.hanggok.dgbus.model.LatLng?, next: net.hanggok.dgbus.model.LatLng?, thresholdM: Double = 100.0): Boolean {
    if (prev == null || next == null) return (prev != null) != (next != null)
    return geoDistanceM(prev.lat, prev.lng, next.lat, next.lng) > thresholdM
}

/**
 * Ordered favorites, persisted as one JSON string in [Settings]. Safe to call from any thread:
 * changes are applied with compare-and-set and the persisted copy is written one at a time from
 * the latest value, so it cannot end up older than memory.
 */
class FavoritesStore(private val settings: Settings) {
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Favorite>> = _items.asStateFlow()
    private val persist = Serialized { settings.putString(KEY, json.encodeToString(serializer, _items.value)) }

    /** Adds [f] at the end; an entry with the same id is replaced in place instead. */
    fun add(f: Favorite) = update { list ->
        val at = list.indexOfFirst { it.id == f.id }
        if (at >= 0) list.toMutableList().also { it[at] = f } else list + f
    }

    private val _sort = MutableStateFlow(loadSort())
    /** Persisted under the settings key `favSort` ("near" / "custom"). */
    val sort: StateFlow<FavSort> = _sort.asStateFlow()
    fun setSort(s: FavSort) {
        if (_sort.value == s) return
        _sort.value = s
        settings.putString(SORT_KEY, if (s == FavSort.Custom) "custom" else "near")
    }

    private fun loadSort(): FavSort = if (settings.getStringOrNull(SORT_KEY) == "custom") FavSort.Custom else FavSort.Near

    /** Alias (<=12 chars) and/or route filter of a stop favourite. */
    fun update(id: String, alias: String? = null, routes: List<String>? = null) = update { list ->
        list.map { f ->
            if (f.id != id || f.kind != FavoriteKind.Stop) f
            else f.copy(
                alias = alias?.take(ALIAS_MAX) ?: f.alias,
                routes = routes?.filter { it.isNotEmpty() }?.distinct() ?: f.routes,
            )
        }
    }

    /** Adds or removes the stop favourite; returns true when it is a favourite afterwards. */
    fun toggleStop(bsId: String, name: String, lat: Double?, lng: Double?): Boolean {
        if (bsId.isEmpty()) return false
        var now = false
        update { list ->
            val had = list.any { it.kind == FavoriteKind.Stop && (it.bsId ?: it.id) == bsId }
            now = !had
            if (had) list.filterNot { it.kind == FavoriteKind.Stop && (it.bsId ?: it.id) == bsId }
            else list.filterNot { it.id == bsId } + Favorite(
                id = bsId, kind = FavoriteKind.Stop, title = name, bsId = bsId,
                lat = lat?.takeIf { it.isFinite() }, lng = lng?.takeIf { it.isFinite() },
            )
        }
        return now
    }

    /** Adds or removes the route favourite; returns true when it is a favourite afterwards. */
    fun toggleRoute(routeNo: String, routeId: String, routeTCd: String, dir: String?): Boolean {
        if (routeNo.isEmpty()) return false
        var now = false
        update { list ->
            val had = list.any { it.kind == FavoriteKind.Route && (it.routeNo ?: it.title) == routeNo }
            now = !had
            if (had) list.filterNot { it.kind == FavoriteKind.Route && (it.routeNo ?: it.title) == routeNo }
            else list.filterNot { it.id == favRouteId(routeNo) } + Favorite(
                id = favRouteId(routeNo), kind = FavoriteKind.Route, title = routeNo, region = regionOfRouteTCd(routeTCd.ifEmpty { null }),
                routeNo = routeNo, routeId = routeId.ifEmpty { null }, routeTCd = routeTCd.ifEmpty { null },
                dir = dir?.takeIf { it == "0" || it == "1" },
            )
        }
        return now
    }

    fun isStopFav(bsId: String): Boolean = _items.value.any { it.kind == FavoriteKind.Stop && (it.bsId ?: it.id) == bsId }
    fun isRouteFav(routeNo: String): Boolean = _items.value.any { it.kind == FavoriteKind.Route && (it.routeNo ?: it.title) == routeNo }

    fun remove(id: String) = update { list -> list.filterNot { it.id == id } }

    /**
     * Moves the entry at [from] so that it ends up at index [to]. Out-of-range indexes are ignored,
     * and so is a target that holds the other kind: a favourite never crosses kinds.
     */
    fun move(from: Int, to: Int) = update { list ->
        if (from !in list.indices || to !in list.indices || from == to || list[from].kind != list[to].kind) {
            list
        } else {
            list.toMutableList().also { it.add(to, it.removeAt(from)) }
        }
    }

    /** Web `moveFav`: swaps with the next entry of the same kind in the direction of [delta] (negative = up). */
    fun moveFav(id: String, delta: Int) = update { list ->
        val i = list.indexOfFirst { it.id == id }
        if (i < 0 || delta == 0) return@update list
        val step = if (delta < 0) -1 else 1
        var j = i + step
        while (j in list.indices && list[j].kind != list[i].kind) j += step
        if (j !in list.indices) list
        else list.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t }
    }

    private fun update(change: (List<Favorite>) -> List<Favorite>) {
        var changed = false
        _items.update { before -> change(before).also { changed = it != before } }
        if (changed) persist.run()
    }

    /** Entries are decoded one by one: an entry that does not decode (unknown kind...) is skipped, the others stay. */
    private fun load(): List<Favorite> {
        val raw = settings.getStringOrNull(KEY) ?: return emptyList()
        val rows = try {
            json.parseToJsonElement(raw).jsonArray
        } catch (_: Exception) {
            return emptyList()
        }
        return rows.mapNotNull {
            try {
                json.decodeFromJsonElement(Favorite.serializer(), it)
            } catch (_: Exception) {
                null
            }
        }.distinctBy { it.id }
    }

    private companion object {
        const val KEY = "favorites"
        const val SORT_KEY = "favSort"
        const val ALIAS_MAX = 12
        fun favRouteId(routeNo: String) = "route:$routeNo"
        val serializer = ListSerializer(Favorite.serializer())
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
