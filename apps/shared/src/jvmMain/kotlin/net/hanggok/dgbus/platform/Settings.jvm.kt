package net.hanggok.dgbus.platform

import com.russhwolf.settings.PropertiesSettings
import com.russhwolf.settings.Settings
import java.util.Properties

/** In-memory (a fresh `Properties` that is never written to disk). */
actual fun createSettings(deps: PlatformDeps): Settings = PropertiesSettings(Properties())
