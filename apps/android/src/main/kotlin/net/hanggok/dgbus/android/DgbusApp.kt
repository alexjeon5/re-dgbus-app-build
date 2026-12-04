package net.hanggok.dgbus.android

import android.app.Application
import android.content.Context
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import net.hanggok.dgbus.Dgbus
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.platform.PlatformDeps
import net.hanggok.dgbus.android.nav.RideNotifier
import net.hanggok.dgbus.android.widget.FavoriteArrivalWidget
import net.hanggok.dgbus.android.widget.WidgetUpdater

class DgbusApp : Application() {
    val dgbus: Dgbus by lazy {
        Dgbus(
            config = DgbusConfig(baseUrl = BuildConfig.BASE_URL),
            platform = PlatformDeps(this),
        )
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        RideNotifier.ensureChannel(this)
        WidgetUpdater.schedule(this)
        appScope.launch {
            dgbus.favorites.items
                .drop(1)
                .distinctUntilChanged()
                .collect {
                    try {
                        FavoriteArrivalWidget().updateAll(this@DgbusApp)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Periodic WorkManager job will retry widget refresh.
                    }
                }
        }
    }

    companion object {
        fun from(context: Context): Dgbus =
            (context.applicationContext as DgbusApp).dgbus
    }
}
