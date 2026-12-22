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
import net.hanggok.dgbus.android.nav.DeepLinkInbox
import net.hanggok.dgbus.android.nav.parseDeepLink
import net.hanggok.dgbus.android.ride.RideSession
import net.hanggok.dgbus.android.ui.DgTheme
import net.hanggok.dgbus.android.ui.isDarkTheme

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
        handleDeepLinkIntent(intent, fromRecreation = false)
    }

    /** `dgbus://route/<id or no>` and `dgbus://stop/<bsId>` (DL1): hand over to the shell once, never on recreation. */
    private fun handleDeepLinkIntent(intent: Intent?, fromRecreation: Boolean) {
        val data = intent?.data ?: return
        val link = parseDeepLink(data.toString()) ?: return
        setIntent(Intent(intent).apply { setData(null) })
        if (!fromRecreation) DeepLinkInbox.offer(link)
    }
}
