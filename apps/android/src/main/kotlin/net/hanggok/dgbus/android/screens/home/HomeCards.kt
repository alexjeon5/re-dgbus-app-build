package net.hanggok.dgbus.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.hanggok.dgbus.android.ui.ArrivalLine
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.store.FavSort
import net.hanggok.dgbus.store.Favorite
import net.hanggok.dgbus.store.FavoritesStore
import net.hanggok.dgbus.store.StopCardUi

/** Section title row: title on the left, actions on the right (44 dp targets). */
@Composable
internal fun HomeSectionHead(
    title: String,
    modifier: Modifier = Modifier,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = DgTokens.Size.touch)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = Dg.colors.fg,
            fontSize = DgTokens.Type.bodySize,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        actions()
    }
}

/** Text button with a 44 dp target. */
@Composable
internal fun HomeTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color = Dg.colors.accent,
    selected: Boolean? = null,
) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.pill)
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = DgTokens.Size.touch, minWidth = DgTokens.Size.touch)
            .clip(shape)
            .then(if (selected == true) Modifier.background(colors.accentSoft) else Modifier)
            .dgClickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected == false) colors.muted else color,
            fontSize = DgTokens.Type.smallSize,
            fontWeight = DgTokens.Type.strongWeight,
            maxLines = 1,
        )
    }
}

/** Icon button with a 44 dp target; a disabled one is dimmed and ignores taps. */
@Composable
internal fun HomeIconAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: androidx.compose.ui.graphics.Color = Dg.colors.fg,
) {
    Box(
        modifier = modifier
            .size(DgTokens.Size.touch)
            .clip(RoundedCornerShape(DgTokens.Radius.pill))
            .dgClickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.3f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** One favourite or near-stop card: head (name, route filter), arrival rows or a status line, and the edit block. */
@Composable
internal fun HomeStopCard(
    card: StopCardUi,
    onOpenStop: () -> Unit,
    onOpenRoute: (routeId: String, routeNo: String?, moveDir: String?) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    editBlock: (@Composable () -> Unit)? = null,
) {
    val colors = Dg.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = DgTokens.Size.touch)
                .dgClickable(role = Role.Button, onClick = onOpenStop)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = card.title,
                color = colors.fg,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 22.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = card.subtitle,
                color = colors.muted,
                fontSize = DgTokens.Type.chipSize,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        for (row in card.arrivals) {
            val routeId = row.routeId
            ArrivalLine(
                row = row,
                onClick = if (routeId != null) ({ onOpenRoute(routeId, row.routeLabel.takeIf { it.isNotBlank() }, row.moveDir) }) else null,
            )
        }
        homeCardNote(card)?.let { note ->
            Text(
                text = note,
                color = colors.muted,
                fontSize = DgTokens.Type.smallSize,
                lineHeight = 18.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (homeCardRetryable(card)) Modifier.dgClickable(onClick = onRetry) else Modifier)
                    .defaultMinSize(minHeight = DgTokens.Size.touch)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        editBlock?.invoke()
    }
}

/** Edit mode of a stop favourite: alias, route filter, move and delete. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeStopEdit(
    favorite: Favorite,
    card: StopCardUi,
    sort: FavSort,
    drag: HomeFavDrag?,
    favorites: FavoritesStore,
) {
    val colors = Dg.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HomeAliasField(favorite, favorites)
        val options = homeRouteOptions(card, favorite)
        if (options.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (routeNo in options) {
                    val checked = routeNo in favorite.routes
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 52.dp, minHeight = DgTokens.Size.touch)
                            .clip(RoundedCornerShape(DgTokens.Radius.control))
                            .background(if (checked) colors.accentSoft else colors.bg2)
                            .border(1.dp, if (checked) colors.accent else colors.line, RoundedCornerShape(DgTokens.Radius.control))
                            .toggleable(value = checked, role = Role.Checkbox) { on ->
                                val current = favorite.routes
                                favorites.update(favorite.id, routes = homeToggledRoutes(current, routeNo, on))
                            }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = routeNo,
                            color = if (checked) colors.accent else colors.fg,
                            fontSize = DgTokens.Type.smallSize,
                            fontWeight = DgTokens.Type.strongWeight,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        HomeEditActions(favorite.id, favorite.kind, sort, drag, favorites)
    }
}

/** Callbacks of a long-press drag on a favourite's handle; the list owns the offset and the reorder. */
internal class HomeFavDrag(
    val onStart: (id: String) -> Unit,
    val onDrag: (id: String, dyPx: Float) -> Unit,
    val onEnd: () -> Unit,
)

/** Drag handle (three bars): a long press picks the favourite up, moving the finger reorders it. */
@Composable
private fun HomeDragHandle(id: String, drag: HomeFavDrag) {
    val haptics = LocalHapticFeedback.current
    val startNow by rememberUpdatedState(drag)
    Box(
        modifier = Modifier
            .size(DgTokens.Size.touch)
            .semantics { contentDescription = "길게 눌러 순서 바꾸기" }
            .pointerInput(id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        startNow.onStart(id)
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        startNow.onDrag(id, amount.y)
                    },
                    onDragEnd = { startNow.onEnd() },
                    onDragCancel = { startNow.onEnd() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(3) {
                Box(
                    modifier = Modifier
                        .size(width = 16.dp, height = 2.dp)
                        .clip(RoundedCornerShape(DgTokens.Radius.pill))
                        .background(Dg.colors.muted),
                )
            }
        }
    }
}

/** Drag handle (when the sort allows reordering) and delete of a favourite. */
@Composable
internal fun HomeEditActions(
    id: String,
    kind: net.hanggok.dgbus.store.FavoriteKind,
    sort: FavSort,
    drag: HomeFavDrag?,
    favorites: FavoritesStore,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        if (drag != null && homeShowMoveButtons(kind, sort)) HomeDragHandle(id, drag)
        Spacer(Modifier.weight(1f))
        HomeTextAction("삭제", { favorites.remove(id) }, color = Dg.colors.err)
    }
}

@Composable
private fun HomeAliasField(favorite: Favorite, favorites: FavoritesStore) {
    val colors = Dg.colors
    var text by remember(favorite.id, favorite.alias) { mutableStateOf(favorite.alias) }
    val focus = LocalFocusManager.current
    val currentText by rememberUpdatedState(text)
    val saved by rememberUpdatedState(favorite.alias)
    fun save() {
        if (currentText != saved) favorites.update(favorite.id, alias = currentText)
    }
    // Leaving edit mode while the field has focus must not drop the typed alias.
    DisposableEffect(favorite.id) { onDispose { save() } }
    val shape = RoundedCornerShape(DgTokens.Radius.control)
    BasicTextField(
        value = text,
        onValueChange = { text = homeClampAlias(it) },
        singleLine = true,
        textStyle = TextStyle(color = colors.fg, fontSize = DgTokens.Type.bodySize),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { save(); focus.clearFocus() }),
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { if (!it.isFocused) save() },
        interactionSource = remember { MutableInteractionSource() },
        decorationBox = { inner ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = DgTokens.Size.touch)
                    .clip(shape)
                    .background(colors.bg2)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (text.isEmpty()) {
                    Text("별명 (12자까지)", color = colors.muted, fontSize = DgTokens.Type.bodySize)
                }
                inner()
            }
        },
    )
}

@Composable
internal fun HomeDivider() {
    androidx.compose.material3.HorizontalDivider(
        thickness = 0.5.dp,
        color = Dg.colors.line,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}
