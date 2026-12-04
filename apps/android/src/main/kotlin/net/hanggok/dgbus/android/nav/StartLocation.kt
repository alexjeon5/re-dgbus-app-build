package net.hanggok.dgbus.android.nav

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.suspendCancellableCoroutine
import net.hanggok.dgbus.android.location.LocationHub
import kotlin.coroutines.resume

/** One-off GPS position for the start-position lookup (A12); null when permission is missing or nothing is known. */
@SuppressLint("MissingPermission")
suspend fun oneShotLocation(context: Context): Pair<Double, Double>? {
    LocationHub.fix.value?.let { return it.lat to it.lng }
    val granted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    if (!granted) return null
    return suspendCancellableCoroutine { cont ->
        try {
            LocationServices.getFusedLocationProviderClient(context.applicationContext).lastLocation
                .addOnSuccessListener { l -> if (cont.isActive) cont.resume(l?.let { it.latitude to it.longitude }) }
                .addOnFailureListener { if (cont.isActive) cont.resume(null) }
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(null)
        }
    }
}
