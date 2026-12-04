package net.hanggok.dgbus.platform

import android.content.Context

actual class PlatformDeps(val context: Context) {
    internal val appContext: Context get() = context.applicationContext ?: context
}
