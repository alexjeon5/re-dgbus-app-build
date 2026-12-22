package net.hanggok.dgbus.update

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.hanggok.dgbus.model.DgbusJson
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** `latest.json` of the update folder. The file is named relative to that folder: `ipa` on iOS, `apk` on Android. */
@Serializable
internal data class LatestBuild(
    @SerialName("version_name") val versionName: String = "",
    val commit: String = "",
    @SerialName("build_version") val buildVersion: String = "",
    val ipa: String? = null,
    val apk: String? = null,
    val sha256: String? = null,
    val notes: String = "",
)

/**
 * A newer build. [notes] holds one change per line. [manifestUrl] is the itms-services manifest (iOS),
 * [sha256] the checksum of the file (Android).
 */
data class AppUpdate(
    val build: Int,
    val versionName: String,
    val notes: List<String>,
    val fileUrl: String,
    val manifestUrl: String,
    val sha256: String?,
)

enum class UpdateCheck { Newer, UpToDate, Failed, Off }

/**
 * Looks for a newer build of this app in `<baseUrl>latest.json`. A blank address turns it off.
 * [prompt] is the update to announce; one put off with [later] is not announced again until the next start.
 */
class AppUpdates internal constructor(
    private val baseUrl: String,
    private val appBuild: Int,
    private val client: HttpClient,
    private val scope: CoroutineScope,
    private val time: TimeSource = TimeSource.Monotonic,
) {
    private val _prompt = MutableStateFlow<AppUpdate?>(null)
    val prompt: StateFlow<AppUpdate?> = _prompt.asStateFlow()

    val enabled: Boolean get() = appBuild > 0 && baseUrl.isNotBlank()

    private var lastCheck: TimeMark? = null
    private var putOff = 0

    /** Called whenever the app comes to the foreground; asks at most every [CHECK_EVERY_MIN] minutes. */
    internal fun checkSometimes() {
        val last = lastCheck
        if (!enabled || (last != null && last.elapsedNow().inWholeMinutes < CHECK_EVERY_MIN)) return
        lastCheck = time.markNow()
        scope.launch {
            val found = load()
            if (found == null) lastCheck = null else found.update?.takeIf { it.build > putOff }?.let { _prompt.value = it }
        }
    }

    /** The check of the settings: announces a newer build even when it was put off. Never fails with an exception. */
    @Throws(CancellationException::class)
    suspend fun checkNow(): UpdateCheck {
        if (!enabled) return UpdateCheck.Off
        val found = load() ?: return UpdateCheck.Failed
        _prompt.value = found.update
        return if (found.update == null) UpdateCheck.UpToDate else UpdateCheck.Newer
    }

    /** Closes the announcement for this build. */
    fun later() {
        putOff = _prompt.value?.build ?: putOff
        _prompt.value = null
    }

    private class Found(val update: AppUpdate?)

    /** Null when there was no readable answer (404 included). */
    private suspend fun load(): Found? {
        val latest = try {
            val response = client.get(baseUrl + "latest.json")
            if (response.status.value != 200) return null
            DgbusJson.json.decodeFromString(LatestBuild.serializer(), response.bodyAsText())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        val build = latest.buildVersion.toIntOrNull() ?: return null
        val file = (latest.ipa ?: latest.apk)?.takeIf(FILE_NAME::matches) ?: return null
        if (build <= appBuild) return Found(null)
        return Found(
            AppUpdate(
                build = build,
                versionName = latest.versionName.substringBefore('-') + " ($build)",
                notes = latest.notes.lines().map { it.trim().removePrefix("- ").removePrefix("* ").trim() }.filter { it.isNotEmpty() },
                fileUrl = baseUrl + file,
                // the manifest may be cached by its address, so the build is part of it
                manifestUrl = baseUrl + "dgbus.plist?b=" + latest.commit.filter { it.isLetterOrDigit() },
                sha256 = latest.sha256,
            ),
        )
    }

    companion object {
        internal const val CHECK_EVERY_MIN = 30L

        /** A plain name, so the file always comes from the update folder itself. */
        private val FILE_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")

        /** Release files redirect to a download host, so redirects are followed; nothing secret is sent. */
        internal fun httpClient(): HttpClient = HttpClient {
            install(HttpTimeout) { requestTimeoutMillis = 15_000; connectTimeoutMillis = 15_000 }
        }
    }
}
