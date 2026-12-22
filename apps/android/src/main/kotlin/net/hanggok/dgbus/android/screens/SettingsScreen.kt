package net.hanggok.dgbus.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.hanggok.dgbus.auth.AuthManager
import net.hanggok.dgbus.auth.AuthState
import net.hanggok.dgbus.android.screens.settings.SERVER_OPTIONS
import net.hanggok.dgbus.android.screens.settings.THEME_OPTIONS
import net.hanggok.dgbus.android.screens.settings.SettingsRow
import net.hanggok.dgbus.android.screens.settings.ToggleSpec
import net.hanggok.dgbus.android.screens.settings.settingsRows
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.FlatIconButton
import net.hanggok.dgbus.android.ui.SectionHeader
import net.hanggok.dgbus.store.SettingsStore
import net.hanggok.dgbus.ServerStore
import net.hanggok.dgbus.update.AppUpdates
import net.hanggok.dgbus.update.UpdateCheck
import net.hanggok.dgbus.store.get

@Composable
fun SettingsScreen(
    settings: SettingsStore,
    auth: AuthManager,
    servers: ServerStore,
    updates: AppUpdates?,
    onBack: () -> Unit,
    /** Drawn inside a sheet over the map: the sheet supplies the surface and the status bar room. */
    overlay: Boolean = false,
) {
    val colors = Dg.colors
    val themePref by settings.theme.collectAsState()
    val layers by settings.layers.collectAsState()
    val authState by auth.state.collectAsState()
    val scope = rememberCoroutineScope()
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    val server by servers.current.collectAsState()
    val loggedIn = authState is AuthState.Authenticated
    val canUpdate = updates?.enabled == true
    val rows = remember(advancedOpen, loggedIn, canUpdate) {
        settingsRows(advancedOpen, "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", loggedIn, canUpdate)
    }
    var checking by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf<UpdateCheck?>(null) }

    Column(
        modifier = if (overlay) {
            Modifier.fillMaxSize()
        } else {
            Modifier
                .fillMaxSize()
                .background(colors.bg)
                .statusBarsPadding()
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlatIconButton(icon = DgIcons.Back, onClick = onBack, contentDescription = "뒤로")
            Text(
                text = "설정",
                color = colors.fg,
                fontSize = 18.sp,
                fontWeight = DgTokens.Type.strongWeight,
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            items(items = rows, key = { it.key }) { row ->
                when (row) {
                    SettingsRow.Theme -> SegmentedControl(
                        options = THEME_OPTIONS,
                        selected = themePref,
                        onSelect = settings::setTheme,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    SettingsRow.Server -> SegmentedControl(
                        options = SERVER_OPTIONS,
                        selected = server,
                        onSelect = servers::select,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    SettingsRow.Update -> ActionRow(
                        text = "업데이트 확인",
                        color = colors.fg,
                        value = when {
                            checking -> "확인 중"
                            checked == UpdateCheck.UpToDate -> "최신 버전"
                            checked == UpdateCheck.Failed -> "확인 실패"
                            else -> null
                        },
                        enabled = !checking,
                        onClick = {
                            checking = true
                            scope.launch {
                                checked = updates?.checkNow()
                                checking = false
                            }
                        },
                    )
                    is SettingsRow.Header -> SectionHeader(row.text)
                    is SettingsRow.Toggle -> ToggleRow(
                        spec = row.spec,
                        checked = layers.get(row.spec.key),
                        onChange = { settings.setLayer(row.spec.key, it) },
                    )
                    SettingsRow.AdvancedFold -> FoldRow(
                        text = "고급",
                        open = advancedOpen,
                        onClick = { advancedOpen = !advancedOpen },
                    )
                    SettingsRow.Logout -> ActionRow(
                        text = "로그아웃",
                        color = colors.err,
                        onClick = { scope.launch { auth.logout() } },
                    )
                    is SettingsRow.Version -> Text(
                        text = row.text,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                        color = colors.muted,
                        fontSize = DgTokens.Type.chipSize,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(spec: ToggleSpec, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = Dg.colors
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = spec.label,
                    color = colors.fg,
                    fontSize = DgTokens.Type.bodySize,
                    lineHeight = 20.sp,
                )
                if (spec.hint != null) {
                    Text(
                        text = spec.hint,
                        color = colors.muted,
                        fontSize = DgTokens.Type.chipSize,
                        lineHeight = 16.sp,
                    )
                }
            }
            Switch(
                checked = checked,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = colors.accent,
                    checkedThumbColor = colors.onAccent,
                    uncheckedTrackColor = colors.bg2,
                    uncheckedThumbColor = colors.muted,
                    uncheckedBorderColor = colors.line,
                ),
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.line, modifier = Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
private fun FoldRow(text: String, open: Boolean, onClick: () -> Unit) {
    val colors = Dg.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .dgClickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = text,
            color = colors.muted,
            fontSize = DgTokens.Type.chipSize,
            fontWeight = DgTokens.Type.strongWeight,
        )
        Icon(
            imageVector = DgIcons.Chevron,
            contentDescription = if (open) "접기" else "펼치기",
            tint = colors.muted,
            modifier = Modifier.size(16.dp).rotate(if (open) 90f else 0f),
        )
    }
}

@Composable
private fun ActionRow(text: String, color: Color, value: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .dgClickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = text, color = color, fontSize = DgTokens.Type.bodySize, fontWeight = FontWeight.Medium)
        if (value != null) Text(text = value, color = Dg.colors.muted, fontSize = DgTokens.Type.bodySize)
    }
}

@Composable
private fun <T> SegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Dg.colors
    val shape = RoundedCornerShape(DgTokens.Radius.control)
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
                    .border(width = 1.dp, color = if (isSelected) colors.fg else colors.line, shape = shape)
                    .semantics { this.selected = isSelected }
                    .dgClickable(role = Role.RadioButton) { onSelect(pref) },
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
