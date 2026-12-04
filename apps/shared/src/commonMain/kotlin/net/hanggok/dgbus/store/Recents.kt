package net.hanggok.dgbus.store

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlin.time.Clock

/** A recent search entry. */
sealed interface RecentItem {
    data class Stop(val bsId: String, val bsNm: String) : RecentItem
    data class Route(val routeNo: String, val routeId: String, val routeTCd: String?) : RecentItem
}

/**
 * Last 6 opened stops/routes, newest first, de-duplicated (stop by bsId, route by routeNo).
 * Persisted under `recentSearch` as `{"v":1,"items":[...]}` like the web; without [settings] it stays in memory.
 */
class RecentStore internal constructor(private val settings: Settings? = null) {
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<RecentItem>> = _items.asStateFlow()

    fun push(item: RecentItem) {
        if (!valid(item)) return
        _items.update { list -> (listOf(item) + list.filterNot { same(it, item) }).take(MAX) }
        save()
    }

    fun remove(item: RecentItem) {
        val before = _items.value
        _items.update { list -> list.filterNot { same(it, item) } }
        if (_items.value != before) save()
    }

    fun clear() {
        if (_items.value.isEmpty()) return
        _items.value = emptyList()
        save()
    }

    private fun save() {
        val s = settings ?: return
        val now = Clock.System.now().toEpochMilliseconds()
        val rows = _items.value.mapIndexed { i, it ->
            // The web keeps a timestamp per entry; newest first, so older rows get a smaller one.
            val t = JsonPrimitive(now - i)
            when (it) {
                is RecentItem.Stop -> JsonObject(mapOf("type" to JsonPrimitive("stop"), "bsId" to JsonPrimitive(it.bsId), "bsNm" to JsonPrimitive(it.bsNm), "t" to t))
                is RecentItem.Route -> JsonObject(
                    mapOf(
                        "type" to JsonPrimitive("route"), "routeNo" to JsonPrimitive(it.routeNo), "routeId" to JsonPrimitive(it.routeId),
                        "routeTCd" to JsonPrimitive(it.routeTCd.orEmpty()), "t" to t,
                    ),
                )
            }
        }
        s.putString(KEY, JsonObject(mapOf("v" to JsonPrimitive(1), "items" to JsonArray(rows))).toString())
    }

    private fun load(): List<RecentItem> {
        val raw = settings?.getStringOrNull(KEY) ?: return emptyList()
        return try {
            val root = Json.parseToJsonElement(raw).jsonObject
            if ((root["v"] as? JsonPrimitive)?.longOrNull != 1L) return emptyList()
            root["items"]!!.jsonArray.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                val item = when (str("type")) {
                    "stop" -> RecentItem.Stop(str("bsId") ?: return@mapNotNull null, str("bsNm") ?: return@mapNotNull null)
                    "route" -> RecentItem.Route(str("routeNo") ?: return@mapNotNull null, str("routeId") ?: "", str("routeTCd")?.ifEmpty { null })
                    else -> return@mapNotNull null
                }
                item.takeIf(::valid)
            }.distinctBy { key(it) }.take(MAX)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun valid(i: RecentItem) = when (i) {
        is RecentItem.Stop -> i.bsId.isNotEmpty()
        is RecentItem.Route -> i.routeNo.isNotEmpty()
    }

    private fun key(i: RecentItem) = when (i) {
        is RecentItem.Stop -> "s:" + i.bsId
        is RecentItem.Route -> "r:" + i.routeNo
    }

    private fun same(a: RecentItem, b: RecentItem) = key(a) == key(b)

    private companion object {
        const val KEY = "recentSearch"
        const val MAX = 6
    }
}
