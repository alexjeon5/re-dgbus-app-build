package net.hanggok.dgbus.platform

import com.russhwolf.settings.NSUserDefaultsSettings
import com.russhwolf.settings.Settings
import platform.Foundation.NSUserDefaults

actual fun createSettings(deps: PlatformDeps): Settings =
    NSUserDefaultsSettings(NSUserDefaults.standardUserDefaults)
