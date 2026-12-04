package net.hanggok.dgbus.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A recent search entry. */
sealed interface RecentItem {
    data class Stop(val bsId: String, val bsNm: String) : RecentItem
    data class Route(val routeNo: String, val routeId: String, val routeTCd: String?) : RecentItem
}

/** Last 6 opened stops/routes, newest first, de-duplicated, persisted. STUB: memory only. */
class RecentStore internal constructor(private val settings: com.russhwolf.settings.Settings? = null) {
    private val _items = MutableStateFlow<List<RecentItem>>(emptyList())
    val items: StateFlow<List<RecentItem>> = _items.asStateFlow()
    fun push(item: RecentItem) {}
    fun remove(item: RecentItem) {}
    fun clear() {}
}
