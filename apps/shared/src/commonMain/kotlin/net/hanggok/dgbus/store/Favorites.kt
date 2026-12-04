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
)

enum class FavSort { Near, Custom }

/** Web `fav-sort.js sortStopFavs`. STUB: keeps the order. */
fun sortStopFavs(favs: List<Favorite>, lat: Double?, lng: Double?, mode: FavSort): List<Favorite> = favs

/** Web `shouldResort`: true when the position moved more than [thresholdM]. STUB. */
fun shouldResort(prev: net.hanggok.dgbus.model.LatLng?, next: net.hanggok.dgbus.model.LatLng?, thresholdM: Double = 100.0): Boolean = false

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

    private val _sort = MutableStateFlow(FavSort.Near)
    /** STUB: not persisted yet. */
    val sort: StateFlow<FavSort> = _sort.asStateFlow()
    fun setSort(s: FavSort) { _sort.value = s }

    /** Alias (<=12 chars) and/or route filter of a stop favourite. STUB. */
    fun update(id: String, alias: String? = null, routes: List<String>? = null) {}

    /** Adds or removes the stop favourite; returns true when it is a favourite afterwards. STUB. */
    fun toggleStop(bsId: String, name: String, lat: Double?, lng: Double?): Boolean = false

    /** Adds or removes the route favourite; returns true when it is a favourite afterwards. STUB. */
    fun toggleRoute(routeNo: String, routeId: String, routeTCd: String, dir: String?): Boolean = false

    fun isStopFav(bsId: String): Boolean = _items.value.any { it.kind == FavoriteKind.Stop && (it.bsId ?: it.id) == bsId }
    fun isRouteFav(routeNo: String): Boolean = _items.value.any { it.kind == FavoriteKind.Route && it.routeNo == routeNo }

    fun remove(id: String) = update { list -> list.filterNot { it.id == id } }

    /** Moves the entry at [from] so that it ends up at index [to]. Out-of-range indexes are ignored. */
    fun move(from: Int, to: Int) = update { list ->
        if (from !in list.indices || to !in list.indices || from == to) {
            list
        } else {
            list.toMutableList().also { it.add(to, it.removeAt(from)) }
        }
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
        val serializer = ListSerializer(Favorite.serializer())
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
