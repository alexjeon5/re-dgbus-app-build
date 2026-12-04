package net.hanggok.dgbus.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.hanggok.dgbus.auth.AuthManager
import net.hanggok.dgbus.auth.AuthState
import net.hanggok.dgbus.store.SettingsStore
import net.hanggok.dgbus.store.ThemePref
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.GlassPanel
import net.hanggok.dgbus.android.ui.IconButtonGlass
import net.hanggok.dgbus.android.ui.SectionHeader

@Composable
fun SettingsScreen(
    settings: SettingsStore,
    auth: AuthManager,
    onBack: () -> Unit,
) {
    val colors = Dg.colors
    val themePref by settings.theme.collectAsState()
    val authState by auth.state.collectAsState()
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconButtonGlass(
                icon = DgIcons.Back,
                onClick = onBack,
                contentDescription = "뒤로",
            )
            Text(
                text = "설정",
                color = colors.fg,
                fontSize = 17.sp,
                fontWeight = DgTokens.Type.strongWeight,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        SectionHeader(text = "화면")

        ThemeSegmentedControl(
            selected = themePref,
            onSelect = settings::setTheme,
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        Spacer(modifier = Modifier.height(12.dp))

        SectionHeader(text = "계정")

        GlassPanel(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            shape = RoundedCornerShape(DgTokens.Radius.block),
        ) {
            val canLogout = authState !is AuthState.NeedsLogin
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .clickable(enabled = canLogout, role = Role.Button) {
                        scope.launch { auth.logout() }
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "로그아웃",
                    color = if (canLogout) colors.err else colors.muted,
                    fontSize = DgTokens.Type.bodySize,
                    fontWeight = FontWeight.Medium,
                )
                Icon(
                    imageVector = DgIcons.Chevron,
                    contentDescription = null,
                    tint = colors.muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun ThemeSegmentedControl(
    selected: ThemePref,
    onSelect: (ThemePref) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.control)
    val options = listOf(
        ThemePref.System to "시스템",
        ThemePref.Light to "라이트",
        ThemePref.Dark to "다크",
    )

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { (pref, label) ->
            val isSelected = pref == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(DgTokens.Size.touch)
                    .clip(shape)
                    .background(if (isSelected) colors.fg else colors.bg2)
                    .border(
                        width = 1.dp,
                        color = if (isSelected) colors.fg else colors.line,
                        shape = shape,
                    )
                    .semantics { this.selected = isSelected }
                    .clickable(role = Role.RadioButton) { onSelect(pref) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (isSelected) colors.bg else colors.fg,
                    fontSize = DgTokens.Type.bodySize,
                    fontWeight = if (isSelected) DgTokens.Type.strongWeight else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}
