package net.hanggok.dgbus.android.update

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.dgClickable
import net.hanggok.dgbus.update.AppUpdate

/** Full screen: the new version, what changed, install or later. */
@Composable
fun UpdateScreen(update: AppUpdate, installer: UpdateInstaller, onLater: () -> Unit) {
    val colors = Dg.colors
    val state by installer.state.collectAsStateWithLifecycle()
    val close = { installer.cancel(); onLater() }
    BackHandler(onBack = close)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .pointerInput(Unit) {} // nothing below gets the touches
            .systemBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(modifier = Modifier.fillMaxHeight().widthIn(max = 480.dp).fillMaxWidth().padding(24.dp)) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier.size(56.dp).clip(RoundedCornerShape(DgTokens.Radius.block)).background(colors.sign),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(DgIcons.Bus, contentDescription = null, tint = colors.signFg, modifier = Modifier.size(30.dp))
                }
                Text(
                    text = "새 버전이 나왔어요",
                    modifier = Modifier.padding(top = 12.dp).semantics { heading() },
                    color = colors.fg,
                    fontSize = 24.sp,
                    lineHeight = 30.sp,
                    fontWeight = DgTokens.Type.strongWeight,
                )
                Text(text = update.versionName, color = colors.muted, fontSize = DgTokens.Type.bodySize)
                if (update.notes.isNotEmpty()) {
                    Text(
                        text = "바뀐 점",
                        modifier = Modifier.padding(top = 20.dp).semantics { heading() },
                        color = colors.fg,
                        fontSize = DgTokens.Type.bodySize,
                        fontWeight = DgTokens.Type.strongWeight,
                    )
                    update.notes.forEach { note ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.padding(top = 9.dp).size(5.dp).clip(CircleShape).background(colors.accent))
                            Text(text = note, color = colors.fg, fontSize = DgTokens.Type.bodySize, lineHeight = 23.sp)
                        }
                    }
                }
            }
            val downloading = state as? UpdateInstaller.State.Downloading
            if (state is UpdateInstaller.State.Failed) {
                Text(
                    text = "내려받지 못했어요",
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp),
                    color = colors.err,
                    fontSize = DgTokens.Type.smallSize,
                )
            }
            val shape = RoundedCornerShape(DgTokens.Radius.control)
            Box(
                modifier = Modifier
                    .padding(top = 12.dp)
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(shape)
                    .background(if (downloading == null) colors.accent else colors.bg2)
                    .dgClickable(enabled = downloading == null, role = Role.Button) { installer.start(update) },
            ) {
                if (downloading != null) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(downloading.progress.coerceIn(0f, 1f)).background(colors.accent.copy(alpha = 0.3f)))
                }
                Text(
                    text = downloading?.let { "${(it.progress * 100).toInt()}%" } ?: "업데이트",
                    modifier = Modifier.align(Alignment.Center),
                    color = if (downloading == null) colors.onAccent else colors.fg,
                    fontSize = DgTokens.Type.bodySize,
                    fontWeight = DgTokens.Type.strongWeight,
                )
            }
            Box(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(shape)
                    .border(1.dp, colors.line, shape)
                    .dgClickable(role = Role.Button, onClick = close),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (downloading == null) "나중에" else "취소",
                    color = colors.fg,
                    fontSize = DgTokens.Type.bodySize,
                )
            }
        }
    }
}
