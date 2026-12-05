package net.hanggok.dgbus.android.nav

import net.hanggok.dgbus.store.RecentItem

/** Recent-search entry for an opened route; null without a number (the store keys routes by number). */
fun recentRouteOf(routeNo: String?, routeId: String?, routeTCd: String? = null): RecentItem.Route? {
    val no = routeNo?.trim().orEmpty()
    if (no.isEmpty()) return null
    return RecentItem.Route(no, routeId.orEmpty(), routeTCd?.takeIf { it.isNotBlank() })
}

/** Recent-search entry for an opened stop; null without an id or a name to show. */
fun recentStopOf(bsId: String?, name: String?): RecentItem.Stop? {
    val id = bsId?.trim().orEmpty()
    val label = name?.trim().orEmpty()
    if (id.isEmpty() || label.isEmpty()) return null
    return RecentItem.Stop(id, label)
}

/**
 * [candidate] unless it already is the newest entry of [current] (same stop id / route number): a screen that
 * knows more (a favourite's alias, the route type) pushed first, and the generic push after it must not overwrite it.
 */
fun recentUnlessNewest(current: List<RecentItem>, candidate: RecentItem?): RecentItem? {
    if (candidate == null) return null
    val top = current.firstOrNull() ?: return candidate
    val same = when (candidate) {
        is RecentItem.Stop -> top is RecentItem.Stop && top.bsId == candidate.bsId
        is RecentItem.Route -> top is RecentItem.Route && top.routeNo == candidate.routeNo
    }
    return if (same) null else candidate
}
