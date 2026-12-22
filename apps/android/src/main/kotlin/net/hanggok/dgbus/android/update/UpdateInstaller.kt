package net.hanggok.dgbus.android.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.hanggok.dgbus.update.AppUpdate
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Copies [input] to [output], reports the bytes so far and returns the SHA-256 in hex. */
internal inline fun copyHashed(input: InputStream, output: OutputStream, onBytes: (Long) -> Unit): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        output.write(buffer, 0, n)
        digest.update(buffer, 0, n)
        total += n
        onBytes(total)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Downloads a new APK, checks it and hands it to the system installer, which asks the user. */
class UpdateInstaller(private val app: Context, private val scope: CoroutineScope) {
    sealed interface State {
        data object Idle : State

        /** [progress] is 0..1. */
        data class Downloading(val progress: Float) : State
        data object Failed : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    fun start(update: AppUpdate) {
        if (job?.isActive == true) return
        _state.value = State.Downloading(0f)
        job = scope.launch(Dispatchers.IO) {
            try {
                val apk = download(update)
                val uri = FileProvider.getUriForFile(app, app.packageName + ".files", apk)
                withContext(Dispatchers.Main) {
                    app.startActivity(
                        Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    )
                }
                _state.value = State.Idle
            } catch (e: CancellationException) {
                _state.value = State.Idle
                throw e
            } catch (_: Exception) {
                _state.value = State.Failed
            }
        }
    }

    fun cancel() {
        job?.cancel()
        _state.value = State.Idle
    }

    private suspend fun download(update: AppUpdate): File {
        val dir = File(app.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "dgbus-${update.build}.apk")
        val connection = URL(update.fileUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        try {
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            val length = connection.contentLengthLong
            val context = kotlin.coroutines.coroutineContext
            val hash = connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    copyHashed(input, output) { bytes ->
                        context.ensureActive()
                        if (length > 0) _state.value = State.Downloading(bytes.toFloat() / length)
                    }
                }
            }
            if (!hash.equals(update.sha256, ignoreCase = true)) throw IOException("checksum")
            return file
        } catch (e: Throwable) {
            file.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }
}
