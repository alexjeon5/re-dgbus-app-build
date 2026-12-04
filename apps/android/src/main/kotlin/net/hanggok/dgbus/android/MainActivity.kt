package net.hanggok.dgbus.android

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.hanggok.dgbus.auth.AuthState
import net.hanggok.dgbus.android.nav.DeepLinkInbox
import net.hanggok.dgbus.android.nav.parseDeepLink
import net.hanggok.dgbus.android.ride.RideSession
import net.hanggok.dgbus.android.ui.DgTheme
import net.hanggok.dgbus.android.ui.isDarkTheme

internal fun shouldCompleteLogin(
    scheme: String?,
    host: String?,
    authIsLoginState: Boolean,
    fromRecreation: Boolean,
): Boolean = !fromRecreation &&
    authIsLoginState &&
    scheme == "dgbus" &&
    host == "auth"

/** Set when a login callback was rejected; the login screen shows a short error until the next try. */
internal val loginFailed = kotlinx.coroutines.flow.MutableStateFlow(false)

class MainActivity : ComponentActivity() {

    private val dgbus by lazy { DgbusApp.from(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    RideSession.appVisible = true
                    dgbus.onForeground()
                }

                override fun onStop(owner: LifecycleOwner) {
                    RideSession.appVisible = false
                    dgbus.onBackground()
                }
            },
        )
        handleAuthIntent(intent, fromRecreation = savedInstanceState != null)
        handleDeepLinkIntent(intent, fromRecreation = savedInstanceState != null)

        setContent {
            val pref by dgbus.settings.theme.collectAsState()
            DgTheme(pref = pref) {
                val dark = isDarkTheme()
                LaunchedEffect(dark) {
                    val barStyle = if (dark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                    enableEdgeToEdge(
                        statusBarStyle = barStyle,
                        navigationBarStyle = barStyle,
                    )
                }
                AppRoot(dgbus = dgbus)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthIntent(intent, fromRecreation = false)
        handleDeepLinkIntent(intent, fromRecreation = false)
    }

    /** `dgbus://route/<id or no>` and `dgbus://stop/<bsId>` (DL1): hand over to the shell once, never on recreation. */
    private fun handleDeepLinkIntent(intent: Intent?, fromRecreation: Boolean) {
        val data = intent?.data ?: return
        val link = parseDeepLink(data.toString()) ?: return
        setIntent(Intent(intent).apply { setData(null) })
        if (!fromRecreation) DeepLinkInbox.offer(link)
    }

    private fun handleAuthIntent(intent: Intent?, fromRecreation: Boolean) {
        val data = intent?.data ?: return
        val scheme = data.scheme
        val host = data.host
        val authState = dgbus.auth.state.value
        val authIsLoginState = authState is AuthState.NeedsLogin || authState is AuthState.Expired
        if (scheme == "dgbus" && host == "auth") {
            setIntent(Intent(intent).apply { setData(null) })
        }
        if (shouldCompleteLogin(
                scheme = scheme,
                host = host,
                authIsLoginState = authIsLoginState,
                fromRecreation = fromRecreation,
            )
        ) {
            val callbackUrl = data.toString()
            lifecycleScope.launch {
                try {
                    dgbus.auth.completeLogin(callbackUrl)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Rejected callback: stay on the login screen.
                    loginFailed.value = true
                }
            }
        }
    }
}
