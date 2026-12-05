package net.hanggok.dgbus.android

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import net.hanggok.dgbus.store.CatalogStopUi
import net.hanggok.dgbus.store.StopCatalog

/**
 * The one map of the app: whatever the screens publish in [scene] (route over stop over home), padded by the sheet or
 * side panels covering it. [catalog] feeds the catalog dots, the stopped-stop rings and the picked stop.
 */
@Composable
fun SharedMap(scene: MapScene, catalog: StopCatalog? = null) {
    val entries: List<CatalogStopUi> =
        if (catalog != null) {
            val state by catalog.entries.collectAsStateWithLifecycle()
            state
        } else {
            emptyList()
        }
    if (catalog != null) {
        LaunchedEffect(catalog) {
            try {
                catalog.ensure()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The dots simply stay off until the next start.
            }
        }
    }
    NaverMapView(modifier = Modifier.fillMaxSize(), scene = scene, catalog = entries)
}
