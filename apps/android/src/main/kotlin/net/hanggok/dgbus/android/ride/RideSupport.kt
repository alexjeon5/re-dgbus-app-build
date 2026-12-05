package net.hanggok.dgbus.android.ride

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import net.hanggok.dgbus.Dgbus
import net.hanggok.dgbus.store.RidePhase
import net.hanggok.dgbus.store.RideController
import net.hanggok.dgbus.store.RideUiState
import net.hanggok.dgbus.store.RouteStopUi
import net.hanggok.dgbus.store.RouteStore
import net.hanggok.dgbus.store.StopRef
import java.util.WeakHashMap

/** Web `navigator.vibrate([200, 100, 200])`: on, off, on (the leading 0 is the start delay). */
internal val RIDE_VIBRATE_TIMINGS: LongArray = longArrayOf(0, 200, 100, 200)

/** The one-stop-before alert title, same wording as the web banner. */
internal const val RIDE_ALERT_TITLE = "다음 정류장에서 내리세요"

/** Dots of the riding track (web `TRACK_SPAN` + 1): the bus and up to four stops ending at the target. */
internal const val RIDE_TRACK_DOTS = 5

/** Second line of the background notification: the stop to get off at (title is [RIDE_ALERT_TITLE]). */
internal fun rideAlertSub(s: RideUiState): String? = s.targetName?.takeIf { it.isNotBlank() }

/** Text of the ongoing "riding" notification: title and one line. */
internal data class RideProgress(val title: String, val text: String)

/**
 * What the foreground service notification says: the stop to get off at, and how far it is
 * ("{N}정거장 · 다음 {stop}"); while picking, a prompt to choose.
 */
internal fun rideProgress(s: RideUiState): RideProgress = when (s.phase) {
    RidePhase.Riding -> RideProgress(
        title = s.targetName?.takeIf { it.isNotBlank() }?.let { "${it}에서 내리기" } ?: "${s.routeNo} 탑승 중",
        text = listOfNotNull(
            rideLeftText(s.stopsLeft).takeIf { it.isNotEmpty() },
            s.nextStopName?.takeIf { it.isNotBlank() }?.let { "다음 $it" },
        ).joinToString(" · "),
    )
    else -> RideProgress(title = "${s.routeNo} 탑승 중", text = "내릴 정류장을 골라 주세요")
}

/** The one-stop-before alert starts when [cur] is alerting and [prev] was not alerting for the same target. */
internal fun rideAlertFires(prev: RideUiState?, cur: RideUiState): Boolean {
    if (cur.phase != RidePhase.Riding || !cur.vibrate) return false
    return !(prev != null && prev.phase == RidePhase.Riding && prev.vibrate && prev.targetBsId == cur.targetBsId)
}

/** The ride is over for the session (back to no ride, or only a boarding prompt). */
internal fun rideSessionEnded(s: RideUiState): Boolean = s.phase == RidePhase.Idle || s.phase == RidePhase.Prompt

/**
 * Whether the alert should also go out as a system notification: only while the app is not in
 * the foreground, and only once per alert (the controller keeps `vibrate` set until the target changes).
 */
internal fun shouldNotifyRide(s: RideUiState, foreground: Boolean): Boolean =
    s.phase == RidePhase.Riding && s.alerted && s.vibrate && !foreground

/** Android 13+ asks for POST_NOTIFICATIONS at runtime. */
internal fun needsNotificationPermission(sdkInt: Int, granted: Boolean): Boolean =
    sdkInt >= Build.VERSION_CODES.TIRAMISU && !granted

/** Pick list: the stops the bus has not reached yet, with their index in `RideUiState.stops`. */
internal fun ridePickStops(s: RideUiState): List<Pair<Int, RouteStopUi>> =
    s.stops.withIndex()
        .filter { (i, st) -> i >= s.nextIndex && st.bsId != null }
        .map { (i, st) -> i to st }

/** Recent drop-offs the bus has not passed yet (web `ride-recent` chips), in the order they were saved. */
internal fun rideRecentChips(s: RideUiState): List<StopRef> =
    s.recents.filter { r -> s.stops.withIndex().any { (i, st) -> i >= s.nextIndex && st.bsId == r.bsId } }

/** Label of the confirm button of the pick phase. */
internal fun rideConfirmLabel(s: RideUiState): String =
    s.targetName?.let { "${it}에서 내리기" } ?: "내릴 정류장을 골라 주세요"

/** Hero text of the riding block: "다음 정류장" at one stop left, else "{N}정거장". */
internal fun rideLeftText(stopsLeft: Int?): String = when {
    stopsLeft == null -> ""
    stopsLeft <= 1 -> "다음 정류장"
    else -> "${stopsLeft}정거장"
}

/**
 * Indices (into `RideUiState.stops`) of the track dots: from the stop the bus is at (just before
 * [RideUiState.nextIndex]) to the target, at most [RIDE_TRACK_DOTS] ending at the target.
 */
internal fun rideTrackIndices(s: RideUiState): List<Int> {
    val target = s.targetBsId?.let { id -> s.stops.indexOfFirst { it.bsId == id } }?.takeIf { it >= 0 } ?: return emptyList()
    val from = maxOf(s.nextIndex - 1, target - (RIDE_TRACK_DOTS - 1), 0)
    if (from > target) return listOf(target)
    return (from..target).toList()
}

/** Remembers one [RideController] per [RouteStore], so a ride survives opening a stop from the route and coming back. */
private val controllers = WeakHashMap<RouteStore, RideController>()

internal fun rideControllerFor(dgbus: Dgbus, store: RouteStore): RideController =
    synchronized(controllers) { controllers.getOrPut(store) { dgbus.rideController(store) } }

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** One alert vibration; silent when the device has no vibrator or the permission is missing. */
internal fun vibrateRideAlert(context: Context): Boolean = runCatching {
    val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
    if (vibrator == null || !vibrator.hasVibrator()) return@runCatching false
    vibrator.vibrate(VibrationEffect.createWaveform(RIDE_VIBRATE_TIMINGS, -1))
    true
}.getOrDefault(false)

internal fun hasNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** The foreground location service (and the session feeding the ride) needs a granted location permission. */
internal fun hasLocationPermission(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** Keeps the screen on while [enabled] (ride mode), via the activity window flag. */
@Composable
internal fun KeepScreenOn(enabled: Boolean) {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity, enabled) {
        val window = activity?.window
        if (enabled) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { if (enabled) window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}
