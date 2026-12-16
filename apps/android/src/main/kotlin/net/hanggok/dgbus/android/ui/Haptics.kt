package net.hanggok.dgbus.android.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/** Feedback moments of the app (tokens.haptic), mapped to the richest constant the OS has. */
internal enum class DgHaptic { DetentChange, FavoriteOn, AlarmSet, Error }

internal fun hapticConstant(haptic: DgHaptic, sdk: Int): Int = when (haptic) {
    DgHaptic.DetentChange ->
        if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) HapticFeedbackConstants.SEGMENT_TICK
        else HapticFeedbackConstants.CLOCK_TICK
    DgHaptic.FavoriteOn, DgHaptic.AlarmSet ->
        if (sdk >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
        else HapticFeedbackConstants.CONTEXT_CLICK
    DgHaptic.Error ->
        if (sdk >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT
        else HapticFeedbackConstants.LONG_PRESS
}

internal class DgHaptics(private val view: View) {
    fun perform(haptic: DgHaptic) {
        view.performHapticFeedback(hapticConstant(haptic, Build.VERSION.SDK_INT))
    }
}

@Composable
internal fun rememberDgHaptics(): DgHaptics {
    val view = LocalView.current
    return remember(view) { DgHaptics(view) }
}
