package net.hanggok.dgbus.android.nav

/**
 * Tablet two-pane threshold per apps/design/tokens.json (layout.twoPaneMinWidth = 1000).
 */
const val TWO_PANE_MIN_WIDTH_DP: Float = 1000f

/** One-shot request to center the home map on coordinates (e.g., from a stop search hit). */
data class MapFocus(val lat: Double, val lng: Double, val seq: Int)

sealed interface Dest {
    data class Route(val id: String, val routeNo: String? = null) : Dest
    data class Stop(val id: String) : Dest
    data object Search : Dest
    data object Settings : Dest

    val isModal: Boolean
        get() = this is Search || this is Settings

    fun encode(): String = when (this) {
        is Route -> if (routeNo == null) {
            "route:$id"
        } else {
            "route-no:${escapePart(id)}:${escapePart(routeNo)}"
        }
        is Stop -> "stop:$id"
        Search -> "search"
        Settings -> "settings"
    }

    companion object {
        private fun escapePart(value: String): String =
            value.replace("%", "%25").replace(":", "%3A")

        private fun unescapePart(value: String): String {
            val sb = StringBuilder(value.length)
            var i = 0
            while (i < value.length) {
                if (value[i] == '%' && i + 2 < value.length) {
                    when (value.substring(i, i + 3)) {
                        "%3A" -> {
                            sb.append(':')
                            i += 3
                            continue
                        }
                        "%25" -> {
                            sb.append('%')
                            i += 3
                            continue
                        }
                    }
                }
                sb.append(value[i])
                i += 1
            }
            return sb.toString()
        }

        fun decode(encoded: String): Dest? = when {
            encoded == "search" -> Search
            encoded == "settings" -> Settings
            encoded.startsWith("route-no:") -> {
                val body = encoded.removePrefix("route-no:")
                val sep = body.indexOf(':')
                if (sep <= 0) {
                    null
                } else {
                    val id = unescapePart(body.substring(0, sep))
                    val routeNo = unescapePart(body.substring(sep + 1))
                    if (id.isNotEmpty()) Route(id, routeNo) else null
                }
            }
            encoded.startsWith("route:") -> {
                val id = encoded.removePrefix("route:")
                if (id.isNotEmpty()) Route(id) else null
            }
            encoded.startsWith("stop:") -> {
                val id = encoded.removePrefix("stop:")
                if (id.isNotEmpty()) Stop(id) else null
            }
            else -> null
        }
    }
}

sealed interface Pane {
    data object Home : Pane
    data class Detail(val dest: Dest) : Pane
    data object Empty : Pane
}

data class NavState(val stack: List<Dest> = emptyList()) {
    val top: Dest?
        get() = stack.lastOrNull()

    val isHome: Boolean
        get() = stack.isEmpty()

    fun push(dest: Dest): NavState {
        val currentTop = top
        if (dest == currentTop) return this
        if (dest is Dest.Route && currentTop is Dest.Route && dest.id == currentTop.id) {
            return if (dest.routeNo == null || dest.routeNo == currentTop.routeNo) {
                this
            } else {
                copy(stack = stack.dropLast(1) + dest)
            }
        }
        if (dest.isModal && currentTop?.isModal == true) {
            return copy(stack = stack.dropLast(1) + dest)
        }
        return copy(stack = stack + dest)
    }

    fun pop(): NavState =
        if (stack.isEmpty()) this else copy(stack = stack.dropLast(1))

    fun remove(dest: Dest): NavState {
        val index = stack.lastIndexOf(dest)
        if (index < 0) return this
        return copy(stack = stack.subList(0, index) + stack.subList(index + 1, stack.size))
    }

    fun panes(widthDp: Float): List<Pane> {
        if (widthDp < TWO_PANE_MIN_WIDTH_DP) {
            val currentTop = top
            return listOf(if (currentTop == null) Pane.Home else Pane.Detail(currentTop))
        }
        val currentTop = top
        if (currentTop != null && currentTop.isModal) {
            return listOf(Pane.Home, Pane.Detail(currentTop))
        }
        val latestRoute = stack.lastOrNull { it is Dest.Route }
        val latestStop = stack.lastOrNull { it is Dest.Stop }
        return when {
            latestRoute != null && latestStop != null ->
                listOf(Pane.Detail(latestRoute), Pane.Detail(latestStop))
            latestRoute != null ->
                listOf(Pane.Home, Pane.Detail(latestRoute))
            latestStop != null ->
                listOf(Pane.Home, Pane.Detail(latestStop))
            else ->
                listOf(Pane.Home, Pane.Empty)
        }
    }

    fun encode(): List<String> = stack.map { it.encode() }

    companion object {
        fun decode(encoded: List<String>?): NavState =
            NavState(encoded.orEmpty().mapNotNull { Dest.decode(it) })
    }
}
