package net.hanggok.dgbus.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Public stop catalog: downloads once, viewport/opposite queries. STUB. */
class StopCatalog internal constructor(private val cache: StopCatalogCache) {
    private val _entries = MutableStateFlow<List<CatalogStopUi>>(emptyList())
    val entries: StateFlow<List<CatalogStopUi>> = _entries.asStateFlow()
    suspend fun ensure() {}
    /** Same-name stop (normalised, ±건너/앞N) on the other side within 300 m; null unless exactly one. */
    fun opposite(bsId: String): CatalogStopUi? = null
}

data class StartPosition(val lat: Double, val lng: Double, val source: String)
