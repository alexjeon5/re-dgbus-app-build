package net.hanggok.dgbus.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import net.hanggok.dgbus.store.Notice
import net.hanggok.dgbus.store.NoticeCenter
import net.hanggok.dgbus.store.NoticeKind

/**
 * Who answers the buttons of a notice. A screen that owns the state behind a notice (the route screen's
 * ride prompt) registers a handler for the notice key while it is composed; [NoticeHost] dispatches the
 * pressed action text to it. Notices nobody handles are dismissed so no button is ever dead.
 */
class NoticeActions {
    private val handlers = HashMap<String, (String) -> Unit>()

    fun register(key: String, handler: (action: String) -> Unit): () -> Unit {
        handlers[key] = handler
        return { if (handlers[key] === handler) handlers.remove(key) }
    }

    /** True when a handler took the action. */
    fun dispatch(key: String, action: String): Boolean {
        val h = handlers[key] ?: return false
        h(action)
        return true
    }
}

val LocalNoticeActions = staticCompositionLocalOf { NoticeActions() }

/** Handle the buttons of the notice with [key] for as long as the caller is composed. */
@Composable
fun NoticeActionHandler(key: String, handler: (action: String) -> Unit) {
    val actions = LocalNoticeActions.current
    val latest by rememberUpdatedState(handler)
    DisposableEffect(actions, key) {
        val unregister = actions.register(key) { latest(it) }
        onDispose(unregister)
    }
}

/** Key of the ride prompt notice (shared `RideController`); the route screen draws its own prompt card for it. */
internal const val RIDE_PROMPT_NOTICE_KEY = "ride-prompt"

/** The notice the bar draws: the ride prompt is left to the route screen's own card. */
internal fun noticeToShow(n: Notice?): Notice? = n?.takeIf { it.key != RIDE_PROMPT_NOTICE_KEY }

/** Notice bar width cap (web `.notice` max-width). */
private val NOTICE_MAX_WIDTH = 420.dp

/** Phone layout breakpoint of the web (`@media (max-width: 600px)`). */
private val PHONE_MAX_WIDTH = 600.dp

/** Clearance below the floating search/map buttons on phones for short notices. */
private val BELOW_SEARCH_TOP = 64.dp
private val EDGE_TOP = 12.dp

/** Where the notice bar goes: urgent ones cover the top edge, short ones sit under the search bar on phones. */
internal fun noticeTopOffset(kind: NoticeKind, phone: Boolean): Dp =
    if (phone && kind != NoticeKind.Alert && kind != NoticeKind.Prompt) BELOW_SEARCH_TOP else EDGE_TOP

/** Alert and prompt use the wide card (full width up to the cap); the others hug their text. */
internal fun noticeIsWide(kind: NoticeKind): Boolean = kind == NoticeKind.Alert || kind == NoticeKind.Prompt

/**
 * The one notice bar of the web (`#notice`): [NoticeCenter] picks the most urgent notice
 * (alert > prompt > toast > update > status); this draws it top-centre of the visible map area.
 * [leftInsetDp] is the width of side panels covering the map on two-pane layouts.
 */
@Composable
fun NoticeHost(
    notices: NoticeCenter,
    modifier: Modifier = Modifier,
    leftInsetDp: Dp = 0.dp,
    onAction: (key: String, action: String) -> Unit = { _, _ -> },
) {
    val current by notices.current.collectAsStateWithLifecycle()

    // Toasts expire on the shared clock: advance it about twice a second while the host is on screen.
    LaunchedEffect(notices) {
        while (true) {
            delay(500)
            notices.tick()
        }
    }

    val n = noticeToShow(current) ?: return
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val phone = maxWidth <= PHONE_MAX_WIDTH
        val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val width = (maxWidth - leftInsetDp - 24.dp).coerceAtMost(NOTICE_MAX_WIDTH)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = statusBar + noticeTopOffset(n.kind, phone))
                .offset(x = leftInsetDp / 2),
        ) {
            NoticeBar(n = n, maxWidth = width, onAction = onAction)
        }
    }
}

@Composable
private fun NoticeBar(n: Notice, maxWidth: Dp, onAction: (String, String) -> Unit) {
    val colors = Dg.colors
    val status = n.kind == NoticeKind.Status
    val inverse = status || n.kind == NoticeKind.Toast
    val alert = n.kind == NoticeKind.Alert
    val bg = when {
        inverse -> colors.fg
        alert -> colors.accent
        else -> colors.bg
    }
    val fg = when {
        inverse -> colors.bg
        alert -> colors.onAccent
        else -> colors.fg
    }
    val shape = if (status) RoundedCornerShape(DgTokens.Radius.pill) else RoundedCornerShape(DgTokens.Radius.block)
    val urgent = n.kind == NoticeKind.Alert || n.kind == NoticeKind.Prompt
    var box = Modifier
        .then(if (noticeIsWide(n.kind)) Modifier.widthIn(min = maxWidth, max = maxWidth) else Modifier.widthIn(max = maxWidth))
        .shadow(8.dp, shape, clip = false)
        .clip(shape)
        .background(bg)
    if (n.kind == NoticeKind.Prompt) box = box.border(BorderStroke(2.dp, colors.accent), shape)
    box = box
        .semantics { liveRegion = if (urgent) LiveRegionMode.Assertive else LiveRegionMode.Polite }
        .padding(horizontal = 16.dp, vertical = if (status) 8.dp else 12.dp)

    Column(modifier = box, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = n.text,
            color = fg,
            fontSize = if (status) 12.sp else 15.sp,
            lineHeight = if (status) 16.sp else 20.sp,
            fontWeight = when {
                status || n.kind == NoticeKind.Toast -> FontWeight.Medium
                else -> FontWeight.Bold
            },
            textAlign = if (status) TextAlign.Center else TextAlign.Start,
        )
        n.sub?.let {
            Text(text = it, color = fg.copy(alpha = 0.85f), fontSize = 12.sp, lineHeight = 16.sp)
        }
        if (n.actions.isNotEmpty() && !status) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                n.actions.forEachIndexed { i, label ->
                    NoticeButton(
                        label = label,
                        primary = i == 0,
                        modifier = Modifier.weight(1f),
                        onClick = { onAction(n.key, label) },
                    )
                }
            }
        }
    }
}

@Composable
private fun NoticeButton(label: String, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.control)
    Box(
        modifier = modifier
            .height(DgTokens.Size.touch)
            .clip(shape)
            .then(
                if (primary) Modifier.background(colors.accent)
                else Modifier.border(BorderStroke(1.dp, colors.line), shape),
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (primary) colors.onAccent else colors.fg,
            fontSize = 14.sp,
            fontWeight = DgTokens.Type.strongWeight,
            maxLines = 1,
        )
    }
}
