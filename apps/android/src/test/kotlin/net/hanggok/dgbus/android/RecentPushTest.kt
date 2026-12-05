package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.nav.recentRouteOf
import net.hanggok.dgbus.android.nav.recentStopOf
import net.hanggok.dgbus.android.nav.recentUnlessNewest
import net.hanggok.dgbus.store.RecentItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecentPushTest {

    @Test
    fun aRouteNeedsANumber() {
        assertEquals(RecentItem.Route("401", "r1", "3"), recentRouteOf(" 401 ", "r1", "3"))
        assertEquals(RecentItem.Route("401", "", null), recentRouteOf("401", null, " "))
        assertNull(recentRouteOf(null, "r1"))
        assertNull(recentRouteOf("  ", "r1"))
    }

    @Test
    fun aStopNeedsAnIdAndAName() {
        assertEquals(RecentItem.Stop("s1", "반월당"), recentStopOf("s1", "반월당"))
        assertNull(recentStopOf("s1", null))
        assertNull(recentStopOf("s1", " "))
        assertNull(recentStopOf("", "반월당"))
        assertNull(recentStopOf(null, "반월당"))
    }

    @Test
    fun theGenericPushNeverOverwritesTheNewestEntry() {
        val alias = RecentItem.Stop("s1", "집 앞")
        val route = RecentItem.Route("401", "r1", "3")
        val current = listOf(alias, route)
        // same stop: the card's alias stays
        assertNull(recentUnlessNewest(current, RecentItem.Stop("s1", "반월당")))
        // an older entry or another kind still moves to the front
        assertEquals(RecentItem.Route("401", "r1", null), recentUnlessNewest(current, RecentItem.Route("401", "r1", null)))
        assertEquals(RecentItem.Stop("s2", "서문시장"), recentUnlessNewest(current, RecentItem.Stop("s2", "서문시장")))
        // route and stop ids never collide, and an empty list takes anything
        assertNull(recentUnlessNewest(listOf(route), RecentItem.Route("401", "other", null)))
        assertEquals(alias, recentUnlessNewest(emptyList(), alias))
        assertNull(recentUnlessNewest(current, null))
    }
}
