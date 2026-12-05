package net.hanggok.dgbus.android.nav

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI

/** Where a `dgbus://` link wants to go (DL1). `dgbus://auth` is the login callback and not handled here. */
sealed interface DeepLink {
    /** [token] is a routeId or, like the web `?route=NNN`, a route number. */
    data class Route(val token: String) : DeepLink
    data class Stop(val bsId: String) : DeepLink
}

/**
 * Parses `dgbus://route/<routeId or routeNo>`, `dgbus://stop/<bsId>` and the web form
 * `dgbus://route?route=<routeNo>`. Anything else, an empty token or another host gives null.
 */
fun parseDeepLink(uri: String?): DeepLink? {
    if (uri.isNullOrBlank()) return null
    val parsed = try {
        URI(uri.trim())
    } catch (_: Exception) {
        return null
    }
    if (!"dgbus".equals(parsed.scheme, ignoreCase = true)) return null
    val host = parsed.host?.lowercase() ?: return null
    val segment = parsed.path.orEmpty().trim('/').substringBefore('/')
    val token = segment.ifEmpty { queryValue(parsed.rawQuery, "route") ?: queryValue(parsed.rawQuery, "no") }
        ?.trim()
        .orEmpty()
    if (token.isEmpty()) return null
    return when (host) {
        "route" -> DeepLink.Route(token)
        "stop" -> DeepLink.Stop(token)
        else -> null
    }
}

private fun queryValue(rawQuery: String?, name: String): String? {
    if (rawQuery.isNullOrEmpty()) return null
    for (part in rawQuery.split('&')) {
        val eq = part.indexOf('=')
        if (eq <= 0 || part.substring(0, eq) != name) continue
        return try {
            java.net.URLDecoder.decode(part.substring(eq + 1), "UTF-8")
        } catch (_: Exception) {
            null
        }
    }
    return null
}

/** Daegu/Gyeongsan/Yeongcheon route ids are long digit strings; a route number is short or has letters. */
fun looksLikeRouteId(token: String): Boolean = token.length >= 8 && token.all { it.isDigit() }

/** A link that arrived while no screen could take it (activity intent before the shell is composed). */
object DeepLinkInbox {
    private val _pending = MutableStateFlow<DeepLink?>(null)
    val pending: StateFlow<DeepLink?> = _pending.asStateFlow()

    fun offer(link: DeepLink) {
        _pending.value = link
    }

    /** Takes the link out so it opens once. */
    fun consume(link: DeepLink) {
        _pending.compareAndSet(link, null)
    }
}
