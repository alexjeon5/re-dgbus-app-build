package net.hanggok.dgbus.platform

import com.russhwolf.settings.Settings

/** Non-secret persistent preferences (favorites, theme). */
expect fun createSettings(deps: PlatformDeps): Settings
