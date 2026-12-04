package net.hanggok.dgbus.android.location

import android.annotation.SuppressLint
import android.content.Context
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One GPS fix. */
data class Fix(val lat: Double, val lng: Double, val accM: Double?, val atMs: Long)

/**
 * Process-wide continuous location (shared by home me-dot, route near-me and ride mode).
 * Callers use [acquire]/[release] (reference counted); updates stop when nobody holds it.
 */
object LocationHub {
    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix.asStateFlow()

    private var holders = 0
    private var client: com.google.android.gms.location.FusedLocationProviderClient? = null
    private var callback: LocationCallback? = null

    @SuppressLint("MissingPermission")
    @Synchronized
    fun acquire(context: Context, highAccuracy: Boolean = false) {
        holders += 1
        if (callback != null) return
        runCatching {
            val c = LocationServices.getFusedLocationProviderClient(context.applicationContext)
            val cb = object : LocationCallback() {
                override fun onLocationResult(r: LocationResult) {
                    val l = r.lastLocation ?: return
                    _fix.value = Fix(l.latitude, l.longitude, if (l.hasAccuracy()) l.accuracy.toDouble() else null, System.currentTimeMillis())
                }
            }
            val prio = if (highAccuracy) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
            val req = LocationRequest.Builder(prio, if (highAccuracy) 2_000L else 5_000L).build()
            c.requestLocationUpdates(req, cb, Looper.getMainLooper())
            client = c
            callback = cb
        }
    }

    @Synchronized
    fun release() {
        holders = (holders - 1).coerceAtLeast(0)
        if (holders == 0) {
            callback?.let { cb -> runCatching { client?.removeLocationUpdates(cb) } }
            callback = null
            client = null
        }
    }

    /** Test / manual injection. */
    fun publish(f: Fix?) { _fix.value = f }
}
