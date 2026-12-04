package net.hanggok.dgbus.store

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemePref { System, Light, Dark }

class SettingsStore(private val settings: Settings) {
    private val _theme = MutableStateFlow(loadTheme())
    val theme: StateFlow<ThemePref> = _theme.asStateFlow()

    fun setTheme(t: ThemePref) {
        settings.putString(THEME_KEY, t.name)
        _theme.value = t
    }

    private fun loadTheme(): ThemePref =
        settings.getStringOrNull(THEME_KEY)?.let { name -> ThemePref.entries.firstOrNull { it.name == name } }
            ?: ThemePref.System

    private companion object {
        const val THEME_KEY = "theme"
    }
}
