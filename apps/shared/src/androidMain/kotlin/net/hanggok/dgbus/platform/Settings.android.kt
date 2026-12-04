package net.hanggok.dgbus.platform

import android.content.Context
import com.russhwolf.settings.Settings
import com.russhwolf.settings.SharedPreferencesSettings

actual fun createSettings(deps: PlatformDeps): Settings =
    SharedPreferencesSettings(deps.appContext.getSharedPreferences("net.hanggok.dgbus", Context.MODE_PRIVATE))
