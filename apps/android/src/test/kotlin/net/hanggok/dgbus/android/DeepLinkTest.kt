package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.nav.DeepLink
import net.hanggok.dgbus.android.nav.DeepLinkInbox
import net.hanggok.dgbus.android.nav.looksLikeRouteId
import net.hanggok.dgbus.android.nav.parseDeepLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepLinkTest {
    @Test
    fun routeAndStopLinks() {
        assertEquals(DeepLink.Route("401"), parseDeepLink("dgbus://route/401"))
        assertEquals(DeepLink.Route("3000401000"), parseDeepLink("dgbus://route/3000401000/"))
        assertEquals(DeepLink.Stop("7001234"), parseDeepLink("dgbus://stop/7001234"))
        assertEquals(DeepLink.Route("401"), parseDeepLink("  dgbus://route/401  "))
    }

    @Test
    fun webStyleRouteQuery() {
        assertEquals(DeepLink.Route("401"), parseDeepLink("dgbus://route?route=401"))
        assertEquals(DeepLink.Route("급행1"), parseDeepLink("dgbus://route?route=%EA%B8%89%ED%96%891"))
        assertEquals(DeepLink.Route("401"), parseDeepLink("dgbus://route/401?route=999"))
    }

    @Test
    fun authCallbackAndGarbageAreNotDeepLinks() {
        assertNull(parseDeepLink("dgbus://auth#id=a&secret=b"))
        assertNull(parseDeepLink("dgbus://auth?id=a"))
        assertNull(parseDeepLink("dgbus://route"))
        assertNull(parseDeepLink("dgbus://route/"))
        assertNull(parseDeepLink("dgbus://stop"))
        assertNull(parseDeepLink("https://example.com/route/401"))
        assertNull(parseDeepLink("route/401"))
        assertNull(parseDeepLink(""))
        assertNull(parseDeepLink(null))
        assertNull(parseDeepLink("dgbus://route/ bad space"))
    }

    @Test
    fun routeIdVersusRouteNumber() {
        assertTrue(looksLikeRouteId("3000401000"))
        assertFalse(looksLikeRouteId("401"))
        assertFalse(looksLikeRouteId("급행1"))
        assertFalse(looksLikeRouteId("1234567a"))
    }

    @Test
    fun inboxDeliversOnceAndKeepsALaterLink() {
        val first = DeepLink.Route("401")
        val second = DeepLink.Stop("1")
        DeepLinkInbox.offer(first)
        assertEquals(first, DeepLinkInbox.pending.value)
        DeepLinkInbox.offer(second)
        DeepLinkInbox.consume(first)
        assertEquals(second, DeepLinkInbox.pending.value)
        DeepLinkInbox.consume(second)
        assertNull(DeepLinkInbox.pending.value)
    }
}
