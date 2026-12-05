package net.hanggok.dgbus.android.nav

import androidx.compose.runtime.staticCompositionLocalOf
import net.hanggok.dgbus.Dgbus

/** The app's Dgbus instance for screens that need recents(), notices(), rideController(), stopCatalog(), startPosition(). Provided by AppNav. */
val LocalDgbus = staticCompositionLocalOf<Dgbus> { error("LocalDgbus not provided") }
