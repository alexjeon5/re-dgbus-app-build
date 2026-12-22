package net.hanggok.dgbus

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The servers the app can talk to. */
enum class ServerId(val label: String, internal val baseUrl: String, internal val liveSocket: Boolean) {
    /** The Rust rewrite: v2 WebSocket, no login. */
    Test("테스트", "https://test.hanggok.net", true),

    /** The running service: v1 REST only, behind Cloudflare Access. */
    Original("오리지널", "https://bus.hanggok.net", false),
}

/**
 * The server in use, kept in the preferences. [config] is what the HTTP client, the live hub and the
 * auth manager read on every request, so a change needs no new [Dgbus].
 *
 * A [base] whose address is not one of [ServerId] (tests, a local server) is used as it is.
 */
class ServerStore(private val prefs: Settings?, private val base: DgbusConfig = DgbusConfig()) {
    private val fixed = ServerId.entries.none { it.baseUrl == base.baseUrl }
    private val _current = MutableStateFlow(load())
    val current: StateFlow<ServerId> = _current.asStateFlow()

    internal val config: DgbusConfig
        get() = if (fixed) base else _current.value.let { base.copy(baseUrl = it.baseUrl, liveSocket = it.liveSocket) }

    fun select(server: ServerId) {
        if (fixed) return
        prefs?.putString(KEY, server.name)
        _current.value = server
    }

    private fun load(): ServerId =
        prefs?.getStringOrNull(KEY)?.let { name -> ServerId.entries.firstOrNull { it.name == name } }
            ?: ServerId.entries.firstOrNull { it.baseUrl == base.baseUrl }
            ?: ServerId.Test

    private companion object {
        const val KEY = "server"
    }
}
