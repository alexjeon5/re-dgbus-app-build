package net.hanggok.dgbus.android.ride

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import net.hanggok.dgbus.android.nav.RideNotifier

/**
 * Foreground (location) service of a ride: the ongoing notification with the next stop and the stops left,
 * and the permission for GPS to keep running with the screen off. The work itself is [RideSession]'s;
 * this service lives exactly as long as that session and stops when it ends.
 *
 * Without the notification permission the service still runs; only the notification is not shown.
 */
class RideService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) RideSession.endRide()
        val first = RideSession.current.value?.rc?.state?.value?.let(::rideProgress)
            ?: RideProgress("탑승 중", "")
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                RideNotifier.PROGRESS_NOTIFICATION_ID,
                RideNotifier.progressNotification(this, first.title, first.text, endIntent(this)),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        }.isSuccess
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }
        job?.cancel()
        job = scope.launch {
            RideSession.current.collectLatest { handle ->
                if (handle == null) {
                    stopSelf()
                    return@collectLatest
                }
                handle.rc.state.map(::rideProgress).distinctUntilChanged().collect { p ->
                    RideNotifier.updateProgress(
                        this@RideService,
                        RideNotifier.progressNotification(this@RideService, p.title, p.text, endIntent(this@RideService)),
                    )
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        internal const val ACTION_END = "net.hanggok.dgbus.android.ride.END"

        private fun endIntent(context: Context): PendingIntent = PendingIntent.getService(
            context,
            1,
            Intent(context, RideService::class.java).setAction(ACTION_END),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        /** Starts the foreground service; a refusal of the system (background start limits) leaves the session running without it. */
        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, RideService::class.java)) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, RideService::class.java)) }
        }
    }
}
