package net.hanggok.dgbus.android.login

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.hanggok.dgbus.android.MainActivity
import net.hanggok.dgbus.auth.AuthManager

/** Login in a browser tab: opens the page, waits for the token and brings the app back to the front. */
class LoginFlow(private val app: Context, private val auth: AuthManager, private val scope: CoroutineScope) {
    enum class Phase { Idle, Opening, Waiting, Failed }

    private val _phase = MutableStateFlow(Phase.Idle)
    val phase: StateFlow<Phase> = _phase.asStateFlow()
    private var job: Job? = null

    /** [activity] opens the tab, so the way back leads to the app. A second call starts over. */
    fun start(activity: Context) {
        job?.cancel()
        _phase.value = Phase.Opening
        job = scope.launch(Dispatchers.Main) {
            try {
                val login = withContext(Dispatchers.Default) { auth.beginLogin() }
                open(activity, Uri.parse(login.url))
                _phase.value = Phase.Waiting
                withContext(Dispatchers.Default) { auth.awaitLogin(login) }
                _phase.value = Phase.Idle
                app.startActivity(
                    Intent(app, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _phase.value = Phase.Failed
            }
        }
    }

    fun cancel() {
        job?.cancel()
        _phase.value = Phase.Idle
    }

    private fun open(activity: Context, page: Uri) {
        try {
            CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(activity, page)
        } catch (_: Exception) {
            activity.startActivity(Intent(Intent.ACTION_VIEW, page))
        }
    }
}
