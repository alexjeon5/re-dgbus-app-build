package net.hanggok.dgbus.android.nav

/**
 * Tablet two-pane threshold per apps/design/tokens.json (layout.twoPaneMinWidth = 1000).
 */
const val TWO_PANE_MIN_WIDTH_DP: Float = 1000f

sealed interface Dest {
    data class Route(val id: String) : Dest
    data class Stop(val id: String) : Dest
    data object Search : Dest
    data object Settings : Dest

    val isModal: Boolean
        get() = this is Search || this is Settings

    fun encode(): String = when (this) {
        is Route -> "route:$id"
        is Stop -> "stop:$id"
        Search -> "search"
        Settings -> "settings"
    }

    companion object {
        fun decode(encoded: String): Dest? = when {
            encoded == "search" -> Search
            encoded == "settings" -> Settings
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
        if (dest == top) return this
        if (dest.isModal && top?.isModal == true) {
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
