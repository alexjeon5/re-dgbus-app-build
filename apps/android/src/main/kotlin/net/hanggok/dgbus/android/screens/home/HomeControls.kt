package net.hanggok.dgbus.android

import androidx.compose.foundation.background
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.FlatIconButton
import net.hanggok.dgbus.android.ui.IconButtonGlass
import net.hanggok.dgbus.android.ui.glass

/** Search field of the home screen: a floating glass pill over the map, a flat field inside a side panel. */
@Composable
internal fun HomeSearchField(onClick: () -> Unit, flat: Boolean, modifier: Modifier = Modifier) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.pill)
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = DgTokens.Size.touch)
            .then(if (flat) Modifier.clip(shape).background(colors.bg2) else Modifier.glass(shape = shape))
            .dgClickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(DgIcons.Search, contentDescription = null, tint = colors.fg, modifier = Modifier.size(18.dp))
        Text(
            text = "노선 · 정류장",
            color = colors.muted,
            fontSize = DgTokens.Type.bodySize,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Locate button: off, busy (spinner), on (accent icon) and tracking (accent fill). */
@Composable
internal fun HomeLocateButton(state: HomeLocateUi, onClick: () -> Unit, flat: Boolean, modifier: Modifier = Modifier) {
    val colors = Dg.colors
    val label = when (state) {
        HomeLocateUi.Off -> "내 위치"
        HomeLocateUi.Busy -> "내 위치 찾는 중"
        HomeLocateUi.On -> "내 위치 켜짐"
        HomeLocateUi.Tracking -> "내 위치 따라가는 중"
    }
    if (state == HomeLocateUi.Busy) {
        Box(
            modifier = modifier
                .size(DgTokens.Size.touch)
                .then(if (flat) Modifier.clip(CircleShape) else Modifier.glass(shape = CircleShape))
                .dgClickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.accent)
        }
        return
    }
    val tracking = state == HomeLocateUi.Tracking
    val tint = if (state == HomeLocateUi.On) colors.accent else null
    if (flat) {
        Box(
            modifier = modifier
                .size(DgTokens.Size.touch)
                .clip(CircleShape)
                .then(if (tracking) Modifier.background(colors.accent) else Modifier)
                .dgClickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label; selected = state != HomeLocateUi.Off },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                DgIcons.Locate,
                contentDescription = null,
                tint = if (tracking) colors.onAccent else (tint ?: colors.fg),
                modifier = Modifier.size(20.dp),
            )
        }
    } else {
        IconButtonGlass(
            icon = DgIcons.Locate,
            onClick = onClick,
            modifier = modifier,
            contentDescription = label,
            active = tracking,
            tint = tint,
        )
    }
}

@Composable
internal fun HomeSettingsButton(onClick: () -> Unit, flat: Boolean, modifier: Modifier = Modifier) {
    if (flat) {
        FlatIconButton(DgIcons.Gear, onClick, modifier, contentDescription = "설정")
    } else {
        IconButtonGlass(DgIcons.Gear, onClick, modifier, contentDescription = "설정")
    }
}

/** Chip that brings the map back to the own position ("내 주변으로" / "내 위치 따라가기"). */
@Composable
internal fun HomeBackChip(text: String, onClick: () -> Unit, flat: Boolean, modifier: Modifier = Modifier) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.pill)
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = DgTokens.Size.touch)
            .then(if (flat) Modifier.clip(shape).background(colors.accentSoft) else Modifier.glass(shape = shape, strong = true))
            .dgClickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = colors.accent,
            fontSize = DgTokens.Type.smallSize,
            fontWeight = DgTokens.Type.strongWeight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Two-way switch between the favourites list and the around list (mockup AndHome `.seg`). */
@Composable
internal fun HomeSegment(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.control)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(shape)
            .background(colors.bg2)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        labels.forEachIndexed { i, label ->
            val on = i == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 38.dp)
                    .clip(RoundedCornerShape(DgTokens.Radius.control - 2.dp))
                    .then(if (on) Modifier.background(colors.bg) else Modifier)
                    .dgClickable(role = Role.Tab) { onSelect(i) }
                    .semantics { selected = on },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (on) colors.fg else colors.muted,
                    fontSize = DgTokens.Type.smallSize,
                    fontWeight = DgTokens.Type.strongWeight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }
}
