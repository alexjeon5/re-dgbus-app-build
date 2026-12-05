package net.hanggok.dgbus.android.ride

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.hanggok.dgbus.android.location.LocationHub
import net.hanggok.dgbus.android.nav.RideNotifier
import net.hanggok.dgbus.store.RideController
import net.hanggok.dgbus.store.RideUiState
import net.hanggok.dgbus.store.RouteStore

/**
 * The ride of this process, from the moment the rider is picking a stop until it ends.
 *
 * It outlives the route screen: it holds the route store (so live positions keep coming), keeps GPS
 * running, and feeds fixes and one-second ticks into the [RideController] while the screen is off or
 * the app is in the background (the [RideService] keeps the process allowed to do so). It also fires the
 * drop-off alert (vibration, and the heads-up notification when the app is not visible).
 */
object RideSession {
    class Handle internal constructor(
        val store: RouteStore,
        val rc: RideController,
        internal val appContext: Context,
        internal val release: () -> Unit,
    ) {
        internal var job: Job? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _current = MutableStateFlow<Handle?>(null)

    /** The running session, null when there is no ride (or the service could not be allowed to run). */
    val current: StateFlow<Handle?> = _current.asStateFlow()

    /** True while an activity of the app is started (set by `MainActivity`). */
    @Volatile
    var appVisible: Boolean = false

    /** The activity (and its view model) is gone while the ride goes on: the session runs the store itself. */
    @Volatile
    private var orphaned = false

    /**
     * Starts the session of [rc] once; a second call for the same controller is a no-op. [hold] takes a hold
     * on the route store and returns the function that lets it go again.
     */
    fun begin(context: Context, store: RouteStore, rc: RideController, hold: () -> () -> Unit) {
        val app = context.applicationContext
        val cur = _current.value
        if (cur != null && cur.rc === rc) return
        if (cur != null) end()
        if (!hasLocationPermission(app)) return
        val handle = Handle(store, rc, app, hold())
        LocationHub.acquire(app, highAccuracy = true)
        handle.job = scope.launch {
            launch {
                LocationHub.fix.collect { f ->
                    if (f != null) {
                        store.updateMe(f.lat, f.lng)
                        rc.onFix(f.lat, f.lng, f.accM, f.atMs)
                    }
                }
            }
            launch {
                while (true) {
                    delay(1_000)
                    rc.tick(System.currentTimeMillis())
                }
            }
            launch {
                var prev: RideUiState? = null
                rc.state.collect { s ->
                    if (rideSessionEnded(s)) {
                        end(handle)
                        return@collect
                    }
                    if (rideAlertFires(prev, s)) alert(app, s)
                    prev = s
                }
            }
        }
        _current.value = handle
        RideService.start(app)
    }

    /** Ends the session of the ride that is running. */
    fun end() {
        end(_current.value ?: return)
    }

    private fun end(handle: Handle) {
        if (!_current.compareAndSet(handle, null)) return
        handle.job?.cancel()
        LocationHub.release()
        handle.release()
        if (orphaned) {
            orphaned = false
            handle.store.stop()
        }
        RideService.stop(handle.appContext)
    }

    /** The ride ends by hand ("종료" in the notification). */
    fun endRide() {
        _current.value?.rc?.end("탑승을 종료했어요")
    }

    /** The view model that held the stores is gone: keep the route store of the ride running on our own. */
    fun onHostCleared() {
        val h = _current.value ?: return
        orphaned = true
        h.store.start()
    }

    private fun alert(app: Context, s: RideUiState) {
        vibrateRideAlert(app)
        if (shouldNotifyRide(s, appVisible)) {
            RideNotifier.notify(app, RIDE_ALERT_TITLE, rideAlertSub(s))
        }
    }
}
