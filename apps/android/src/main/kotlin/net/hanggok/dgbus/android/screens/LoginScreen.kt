package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.ui.DgHaptic
import net.hanggok.dgbus.android.ui.rememberDgHaptics
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import net.hanggok.dgbus.android.ui.dgClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.hanggok.dgbus.auth.AuthManager
import net.hanggok.dgbus.auth.AuthState
import net.hanggok.dgbus.android.ui.Dg
import net.hanggok.dgbus.android.ui.DgIcons
import net.hanggok.dgbus.android.ui.DgTokens
import net.hanggok.dgbus.android.ui.GlassPanel

@Composable
fun LoginScreen(
    auth: AuthManager,
    state: AuthState,
    onDone: () -> Unit,
) {
    val colors = Dg.colors
    val context = LocalContext.current
    val failed by loginFailed.collectAsState()
    val haptics = rememberDgHaptics()
    LaunchedEffect(failed) { if (failed) haptics.perform(DgHaptic.Error) }

    LaunchedEffect(state) {
        if (state is AuthState.Authenticated || state is AuthState.NotRequired) {
            onDone()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .systemBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassPanel(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 360.dp),
            shape = RoundedCornerShape(DgTokens.Radius.panel),
            strong = true,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(DgTokens.Radius.block))
                        .background(colors.sign),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = DgIcons.Bus,
                        contentDescription = null,
                        tint = colors.signFg,
                        modifier = Modifier.size(30.dp),
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "대구버스",
                    color = colors.fg,
                    fontSize = 22.sp,
                    fontWeight = DgTokens.Type.strongWeight,
                )

                if (state is AuthState.Expired) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "세션 만료",
                        color = colors.warn,
                        fontSize = DgTokens.Type.smallSize,
                        fontWeight = FontWeight.Medium,
                    )
                }

                if (failed) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "로그인 실패",
                        color = colors.err,
                        fontSize = DgTokens.Type.smallSize,
                        fontWeight = FontWeight.Medium,
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))

                val buttonShape = RoundedCornerShape(DgTokens.Radius.control)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(buttonShape)
                        .background(colors.accent)
                        .dgClickable(role = Role.Button) {
                            loginFailed.value = false
                            val uri = Uri.parse(auth.loginUrl())
                            val customTabs = CustomTabsIntent.Builder()
                                .setShowTitle(true)
                                .build()
                            runCatching { customTabs.launchUrl(context, uri) }
                                .onFailure {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                                    }
                                }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (state is AuthState.Expired) "다시 로그인" else "로그인",
                        color = colors.onAccent,
                        fontSize = DgTokens.Type.bodySize,
                        fontWeight = DgTokens.Type.strongWeight,
                    )
                }
            }
        }
    }
}
