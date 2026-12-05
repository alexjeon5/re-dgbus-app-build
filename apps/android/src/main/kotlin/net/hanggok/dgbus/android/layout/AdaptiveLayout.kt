package net.hanggok.dgbus.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.hanggok.dgbus.android.nav.TWO_PANE_MIN_WIDTH_DP
import net.hanggok.dgbus.android.ui.Dg

/**
 * Tablet two-pane threshold per apps/design/tokens.json (layout.twoPaneMinWidth = 1000).
 */
fun isTwoPane(widthDp: Float): Boolean = widthDp >= TWO_PANE_MIN_WIDTH_DP

/** Widths of the two side panels of the tablet layout (the map keeps the rest). */
internal data class TwoPaneWidths(val first: Dp, val second: Dp, val coveredDp: Dp)

/** First panel is wider while it stands alone (home with the empty hint beside it). */
internal fun twoPaneWidths(secondPaneEmpty: Boolean): TwoPaneWidths {
    val first = if (secondPaneEmpty) 400.dp else 340.dp
    val second = 380.dp
    return TwoPaneWidths(first, second, if (secondPaneEmpty) first else first + second)
}

@Composable
internal fun TwoPaneSplit(
    leftWeight: Float,
    rightWeight: Float,
    modifier: Modifier = Modifier,
    leftPane: @Composable () -> Unit,
    rightPane: @Composable () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(Dg.colors.bg),
    ) {
        Box(
            modifier = Modifier
                .weight(leftWeight)
                .fillMaxHeight(),
        ) {
            leftPane()
        }
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(1.dp)
                .background(Dg.colors.line),
        )
        Box(
            modifier = Modifier
                .weight(rightWeight)
                .fillMaxHeight(),
        ) {
            rightPane()
        }
    }
}
