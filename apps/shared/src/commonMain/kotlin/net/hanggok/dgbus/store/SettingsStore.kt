package net.hanggok.dgbus.store

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ThemePref { System, Light, Dark }

class SettingsStore(private val settings: Settings) {
    private val _theme = MutableStateFlow(loadTheme())
    val theme: StateFlow<ThemePref> = _theme.asStateFlow()

    private val _layers = MutableStateFlow(loadLayers())
    /** Persisted as a JSON object under the settings key `layers`, with the web key names. */
    val layers: StateFlow<MapLayers> = _layers.asStateFlow()

    fun setLayer(key: LayerKey, value: Boolean) {
        var changed = false
        _layers.update { before -> before.with(key, value).also { changed = it != before } }
        if (changed) settings.putString(LAYERS_KEY, encodeLayers(_layers.value))
    }

    private fun loadLayers(): MapLayers =
        settings.getStringOrNull(LAYERS_KEY)?.let { decodeLayers(it) } ?: MapLayers()

    fun setTheme(t: ThemePref) {
        settings.putString(THEME_KEY, t.name)
        _theme.value = t
    }

    private fun loadTheme(): ThemePref =
        settings.getStringOrNull(THEME_KEY)?.let { name -> ThemePref.entries.firstOrNull { it.name == name } }
            ?: ThemePref.System

    private companion object {
        const val THEME_KEY = "theme"
        const val LAYERS_KEY = "layers"
    }
}
