package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.nav.Dest
import net.hanggok.dgbus.android.nav.NavState
import net.hanggok.dgbus.android.nav.Pane
import net.hanggok.dgbus.android.nav.PhoneScene
import net.hanggok.dgbus.android.nav.stopRouteContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavStateTest {

    @Test
    fun paneCountsAcrossWidthsAndStackCombinations() {
        val stacks = listOf(
            NavState(),
            NavState(listOf(Dest.Route("r1"))),
            NavState(listOf(Dest.Stop("s1"))),
            NavState(listOf(Dest.Route("r1"), Dest.Stop("s1"))),
            NavState(listOf(Dest.Stop("s1"), Dest.Route("r1"))),
            NavState(listOf(Dest.Route("r1"), Dest.Stop("s1"), Dest.Search)),
            NavState(listOf(Dest.Route("r1"), Dest.Stop("s1"), Dest.Settings)),
            NavState(listOf(Dest.Route("r1"), Dest.Stop("s1"), Dest.Route("r2"), Dest.Stop("s2"))),
        )

        for (state in stacks) {
            assertEquals("Expected 1 pane at 999dp for $state", 1, state.panes(999f).size)
            assertEquals("Expected 2 panes at 1000dp for $state", 2, state.panes(1000f).size)
            assertEquals("Expected 2 panes at 1280dp for $state", 2, state.panes(1280f).size)
        }
    }

    @Test
    fun wideModeLayoutRules() {
        assertEquals(
            listOf(Pane.Home, Pane.Empty),
            NavState().panes(1000f),
        )
        assertEquals(
            listOf(Pane.Home, Pane.Detail(Dest.Route("649"))),
            NavState(listOf(Dest.Route("649"))).panes(1000f),
        )
        assertEquals(
            listOf(Pane.Home, Pane.Detail(Dest.Stop("700100"))),
            NavState(listOf(Dest.Stop("700100"))).panes(1000f),
        )
        assertEquals(
            listOf(Pane.Detail(Dest.Route("649")), Pane.Detail(Dest.Stop("700100"))),
            NavState(listOf(Dest.Route("649"), Dest.Stop("700100"))).panes(1000f),
        )
        // Route stays left and stop stays right regardless of push order.
        assertEquals(
            listOf(Pane.Detail(Dest.Route("649")), Pane.Detail(Dest.Stop("700100"))),
            NavState(listOf(Dest.Stop("700100"), Dest.Route("649"))).panes(1280f),
        )
        // Deep stack picks most recent route and most recent stop.
        assertEquals(
            listOf(Pane.Detail(Dest.Route("r2")), Pane.Detail(Dest.Stop("s2"))),
            NavState(listOf(Dest.Route("r1"), Dest.Stop("s1"), Dest.Route("r2"), Dest.Stop("s2"))).panes(1280f),
        )
        // Modal on top shows Home + modal, hiding route/stop until dismissed.
        assertEquals(
            listOf(Pane.Home, Pane.Detail(Dest.Search)),
            NavState(listOf(Dest.Route("r1"), Dest.Stop("s1"), Dest.Search)).panes(1280f),
        )
        assertEquals(
            listOf(Pane.Home, Pane.Detail(Dest.Settings)),
            NavState(listOf(Dest.Route("r1"), Dest.Settings)).panes(1000f),
        )
    }

    @Test
    fun narrowModeShowsTopOrHome() {
        assertEquals(listOf(Pane.Home), NavState().panes(999f))
        assertEquals(
            listOf(Pane.Detail(Dest.Stop("s1"))),
            NavState(listOf(Dest.Route("r1"), Dest.Stop("s1"))).panes(999f),
        )
        assertEquals(
            listOf(Pane.Detail(Dest.Search)),
            NavState(listOf(Dest.Route("r1"), Dest.Search)).panes(400f),
        )
    }

    @Test
    fun pushSingleTopAndModalReplacement() {
        val s0 = NavState()
        assertTrue(s0.isHome)
        assertNull(s0.top)

        val s1 = s0.push(Dest.Route("649"))
        assertFalse(s1.isHome)
        assertEquals(Dest.Route("649"), s1.top)
        // SingleTop: duplicate push on top is ignored.
        assertEquals(s1, s1.push(Dest.Route("649")))

        val s2 = s1.push(Dest.Search)
        assertEquals(listOf(Dest.Route("649"), Dest.Search), s2.stack)
        // Duplicate modal on top is ignored.
        assertEquals(s2, s2.push(Dest.Search))
        // Switching modal replaces top modal.
        val s3 = s2.push(Dest.Settings)
        assertEquals(listOf(Dest.Route("649"), Dest.Settings), s3.stack)
    }

    @Test
    fun popAndRemove() {
        assertEquals(NavState(), NavState().pop())

        val state = NavState(listOf(Dest.Route("r1"), Dest.Stop("s1")))
        assertEquals(NavState(listOf(Dest.Route("r1"))), state.pop())

        // Removing the left route pane leaves the stop pane intact.
        val afterRemoveRoute = state.remove(Dest.Route("r1"))
        assertEquals(NavState(listOf(Dest.Stop("s1"))), afterRemoveRoute)
        assertEquals(
            listOf(Pane.Home, Pane.Detail(Dest.Stop("s1"))),
            afterRemoveRoute.panes(1200f),
        )

        // Removing a destination not in stack is a no-op.
        assertEquals(state, state.remove(Dest.Route("missing")))

        // Removing removes the most recent occurrence when duplicated.
        val dup = NavState(listOf(Dest.Route("r1"), Dest.Stop("s1"), Dest.Route("r1")))
        assertEquals(
            NavState(listOf(Dest.Route("r1"), Dest.Stop("s1"))),
            dup.remove(Dest.Route("r1")),
        )
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val original = NavState(
            listOf(
                Dest.Route("3000001000"),
                Dest.Stop("7001001000"),
                Dest.Search,
                Dest.Settings,
                Dest.Route("id:with:colon"),
            ),
        )
        val encoded = original.encode()
        assertEquals(original, NavState.decode(encoded))

        assertNull(Dest.decode(""))
        assertNull(Dest.decode("unknown"))
        assertNull(Dest.decode("route:"))
        assertNull(Dest.decode("route-no:"))
        assertNull(Dest.decode("route-no:onlyid"))
        assertNull(Dest.decode("route-no::401"))
        assertNull(Dest.decode("stop:"))
        assertEquals(NavState(), NavState.decode(null))
        assertEquals(
            NavState(listOf(Dest.Search)),
            NavState.decode(listOf("bad", "search", "route:")),
        )
    }

    @Test
    fun routeWithRouteNoRoundTripsAndEscapesDelimiters() {
        val original = NavState(
            listOf(
                Dest.Route("3000001000", "401"),
                Dest.Route("3000001001", "급행1"),
                Dest.Route("id:with:colon", "급행:1"),
                Dest.Route("r1", "%3A%25"),
                Dest.Route("r2"),
            ),
        )
        val encoded = original.encode()
        assertEquals(original, NavState.decode(encoded))
    }

    @Test
    fun pushRouteUpgradesRouteNoWithoutDuplicatingTop() {
        val withoutNo = NavState().push(Dest.Route("r1"))
        val upgraded = withoutNo.push(Dest.Route("r1", "401"))
        assertEquals(NavState(listOf(Dest.Route("r1", "401"))), upgraded)
        assertEquals(upgraded, upgraded.push(Dest.Route("r1")))
        assertEquals(upgraded, upgraded.push(Dest.Route("r1", "401")))
    }

    @Test
    fun propertyWideNeverExceedsTwoPanes() {
        val alphabet = listOf(
            Dest.Route("r1"),
            Dest.Route("r2"),
            Dest.Stop("s1"),
            Dest.Stop("s2"),
            Dest.Search,
            Dest.Settings,
        )
        val widths = listOf(320f, 600f, 999f, 999.9f, 1000f, 1000.1f, 1280f, 1600f)

        var state = NavState()
        for (step in 0 until 120) {
            state = when (step % 5) {
                0, 1, 2 -> state.push(alphabet[(step * 7 + 3) % alphabet.size])
                3 -> state.pop()
                else -> state.remove(alphabet[(step * 5 + 1) % alphabet.size])
            }
            for (w in widths) {
                val panes = state.panes(w)
                if (w < 1000f) {
                    assertEquals("Expected 1 pane at ${w}dp", 1, panes.size)
                } else {
                    assertTrue("Expected <= 2 panes at ${w}dp, got ${panes.size}", panes.size <= 2)
                    assertEquals("Expected exactly 2 panes at ${w}dp", 2, panes.size)
                }
            }
        }
    }

    @Test
    fun shouldCompleteLoginDecisionRules() {
        assertTrue(
            shouldCompleteLogin(
                scheme = "dgbus",
                host = "auth",
                authIsLoginState = true,
                fromRecreation = false,
            ),
        )
        assertFalse(
            shouldCompleteLogin(
                scheme = "dgbus",
                host = "auth",
                authIsLoginState = true,
                fromRecreation = true,
            ),
        )
        assertFalse(
            shouldCompleteLogin(
                scheme = "dgbus",
                host = "other",
                authIsLoginState = true,
                fromRecreation = false,
            ),
        )
        assertFalse(
            shouldCompleteLogin(
                scheme = "https",
                host = "auth",
                authIsLoginState = true,
                fromRecreation = false,
            ),
        )
        assertFalse(
            shouldCompleteLogin(
                scheme = "dgbus",
                host = "auth",
                authIsLoginState = false,
                fromRecreation = false,
            ),
        )
        assertFalse(
            shouldCompleteLogin(
                scheme = null,
                host = null,
                authIsLoginState = true,
                fromRecreation = false,
            ),
        )
    }

    @Test
    fun aStopOpenedFromARouteKnowsThatRoute() {
        val a = Dest.Route("a")
        val b = Dest.Route("b", "401")
        assertEquals(a, stopRouteContext(listOf(a, Dest.Stop("s1")), "s1"))
        // stop after stop on the tablet: still the route below them
        assertEquals(a, stopRouteContext(listOf(a, Dest.Stop("s1"), Dest.Stop("s2")), "s2"))
        assertEquals(b, stopRouteContext(listOf(a, Dest.Stop("s1"), b, Dest.Stop("s2")), "s2"))
    }

    @Test
    fun aStopFromSearchOrTheMapHasNoRouteContext() {
        assertNull(stopRouteContext(listOf(Dest.Stop("s1")), "s1"))
        assertNull(stopRouteContext(listOf(Dest.Route("a"), Dest.Search, Dest.Stop("s1")), "s1"))
        assertNull(stopRouteContext(listOf(Dest.Route("a")), "s1"))
    }

    @Test
    fun popToClosesTheStopsAboveTheRoute() {
        val route = Dest.Route("a")
        val s = NavState(listOf(Dest.Route("z"), route, Dest.Stop("s1"), Dest.Stop("s2")))
        assertEquals(listOf<Dest>(Dest.Route("z"), route), s.popTo(route).stack)
        assertEquals(s, s.popTo(Dest.Route("nope")))
        assertEquals(s, s.popTo(Dest.Stop("s2")))
    }

    @Test
    fun aPhoneSheetsSearchAndSettingsOverHome() {
        assertEquals(PhoneScene(Pane.Home, null), NavState().phoneScene())
        assertEquals(PhoneScene(Pane.Home, Dest.Search), NavState(listOf(Dest.Search)).phoneScene())
        assertEquals(PhoneScene(Pane.Home, Dest.Settings), NavState(listOf(Dest.Settings)).phoneScene())
        // a modal swapped for another one keeps one sheet
        assertEquals(PhoneScene(Pane.Home, Dest.Settings), NavState(listOf(Dest.Search)).push(Dest.Settings).phoneScene())
    }

    @Test
    fun aRouteOpenedFromTheSheetLeavesTheSheetAndBackBringsItBack() {
        val route = Dest.Route("r1", "401")
        val opened = NavState(listOf(Dest.Search)).push(route)
        assertEquals(PhoneScene(Pane.Detail(route), null), opened.phoneScene())
        assertEquals(PhoneScene(Pane.Home, Dest.Search), opened.pop().phoneScene())
        assertEquals(PhoneScene(Pane.Home, null), opened.pop().pop().phoneScene())
    }
}
