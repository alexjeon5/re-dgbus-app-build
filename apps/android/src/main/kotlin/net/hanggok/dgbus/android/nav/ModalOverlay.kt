package net.hanggok.dgbus.android.nav

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import net.hanggok.dgbus.android.ui.DgSheet

/** Snap heights of the search / settings sheet (fractions of the room above the keyboard): half and tall. */
internal val MODAL_SNAP_FRACTIONS = listOf(0.5f, 0.92f)
internal const val MODAL_INITIAL_SNAP = 1

/**
 * Search and settings on a phone: a bottom sheet over the map (web `.panel` / `#settings`) instead of a screen
 * of their own. The map and the screen under it stay live; a tap on the map above the sheet closes it. The sheet
 * rises above the keyboard so the result list is never hidden behind it.
 */
@Composable
fun ModalOverlay(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
        Box(modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            DgSheet(
                snapFractions = MODAL_SNAP_FRACTIONS,
                initialIndex = MODAL_INITIAL_SNAP,
                content = content,
            )
        }
    }
}
