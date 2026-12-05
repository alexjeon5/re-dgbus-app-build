package net.hanggok.dgbus.android.nav

/**
 * Tablet two-pane threshold per apps/design/tokens.json (layout.twoPaneMinWidth = 1000).
 */
const val TWO_PANE_MIN_WIDTH_DP: Float = 1000f

/** One-shot request to center the home map on coordinates (e.g., from a stop search hit). */
data class MapFocus(val lat: Double, val lng: Double, val seq: Int)

/** A stop of a route to scroll to and centre on once the route screen shows the right direction. */
data class StopFocus(val routeId: String, val bsId: String, val lat: Double?, val lng: Double?, val seq: Int)

/**
 * The route screen a stop was opened from: the nearest route below it in the stack, looking past other stops
 * (stop after stop on the tablet) but not past a search or settings screen. Null when it was opened from elsewhere.
 */
fun stopRouteContext(stack: List<Dest>, stopId: String): Dest.Route? {
    var i = stack.lastIndexOf(Dest.Stop(stopId)) - 1
    while (i >= 0) {
        when (val d = stack[i]) {
            is Dest.Route -> return d
            is Dest.Stop -> i -= 1
            else -> return null
        }
    }
    return null
}

/** A bus the route screen of [routeId] should follow (keeping the zoom) once the bus is in its data. */
data class RouteFollow(val routeId: String, val vehicleId: String, val seq: Int)

sealed interface Dest {
    /**
     * [followVehicleId]: a bus to follow once the route shows it (opened from a bus on home). It only travels with
     * `NavViewModel.push`, which turns it into a one-shot [RouteFollow]; the stack never keeps it.
     */
    data class Route(val id: String, val routeNo: String? = null, val followVehicleId: String? = null) : Dest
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

/** What a phone draws: the [base] pane full screen and, when search or settings is on top, that [overlay] as a sheet over it. */
data class PhoneScene(val base: Pane, val overlay: Dest?)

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

    /** Drops everything above the topmost [dest]; unchanged when it is not in the stack. */
    fun popTo(dest: Dest): NavState {
        val index = stack.lastIndexOf(dest)
        return if (index < 0 || index == stack.lastIndex) this else copy(stack = stack.subList(0, index + 1))
    }

    fun remove(dest: Dest): NavState {
        val index = stack.lastIndexOf(dest)
        if (index < 0) return this
        return copy(stack = stack.subList(0, index) + stack.subList(index + 1, stack.size))
    }

    /** Phone layout: a modal on top sheets over the home screen (map included) instead of replacing it. */
    fun phoneScene(): PhoneScene {
        val currentTop = top ?: return PhoneScene(Pane.Home, null)
        return if (currentTop.isModal) PhoneScene(Pane.Home, currentTop) else PhoneScene(Pane.Detail(currentTop), null)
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
