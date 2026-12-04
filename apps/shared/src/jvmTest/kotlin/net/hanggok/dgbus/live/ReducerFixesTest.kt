package net.hanggok.dgbus.live

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReducerFixesTest {
    private val target = SubTarget.Routes(listOf(WireRoute("3000326000")))

    private fun snap(id: String, gen: Long, seq: Long, reason: String = "sub") = LiveCodec.decodeServer(
        """{"type":"snap","id":"$id","gen":$gen,"seq":$seq,"reason":"$reason","kind":"routes",
            "data":{"updatedAt":1.0,"mode":"precise","message":"","vehicles":[{"id":"x"}]}}""",
    )

    private fun delta(id: String, gen: Long, seq: Long) =
        LiveCodec.decodeServer("""{"type":"delta","id":"$id","gen":$gen,"seq":$seq,"updatedAt":2.0,"del":["x"]}""")

    private fun error(id: String, gen: Long, code: String = "capacity") = LiveCodec.decodeServer(
        """{"type":"error","code":"$code","message":"m","id":"$id","gen":$gen,"fatal":false}""",
    )

    private fun staleSet(): ReducerSet {
        val r = ReducerSet()
        r.onSend(SubMsg("a", 1, target))
        r.onReceive(snap("a", 1, 0))
        val gap = r.onReceive(delta("a", 1, 9))
        assertNotNull(gap.resubscribe)
        assertTrue(r.isStale("a"))
        return r
    }

    @Test
    fun aRefusedResyncIsReportedAndLeavesTheOldViewInPlace() {
        val r = staleSet()
        val refused = r.onReceive(error("a", 2))
        assertTrue(refused.resyncRefused)
        assertTrue(r.isStale("a"))
        assertNotNull(r.view("a"))
        assertNull(r.pendingGen("a"))
        // a refusal that is not about a resync does not set the flag
        val plain = ReducerSet()
        plain.onSend(SubMsg("b", 1, target))
        plain.onReceive(snap("b", 1, 0))
        plain.onSend(SubMsg("b", 2, target))
        assertFalse(plain.onReceive(error("b", 2)).resyncRefused)
    }

    @Test
    fun resyncAsksAgainWithAFreshGenAndTheSnapEndsTheStaleState() {
        val r = staleSet()
        r.onReceive(error("a", 2))
        val again = r.resync("a")
        assertNotNull(again)
        assertEquals(3, again.gen)
        assertEquals(target, again.target)
        assertEquals(3, r.pendingGen("a"))
        assertTrue(r.isStale("a"))
        r.onReceive(snap("a", 3, 0))
        assertFalse(r.isStale("a"))
        assertEquals(setOf("a"), r.onReceive(delta("a", 3, 1)).changedIds)
    }

    @Test
    fun resyncOfAnUnknownIdIsNull() {
        assertNull(ReducerSet().resync("nope"))
    }

    @Test
    fun aGapAlwaysComesWithAResyncSoStaleNeverStaysSetOnItsOwn() {
        val r = ReducerSet()
        r.onSend(SubMsg("a", 1, target))
        r.onReceive(snap("a", 1, 0))
        val res = r.onReceive(delta("a", 1, 4))
        assertNotNull(res.resubscribe)
        assertEquals(r.pendingGen("a"), res.resubscribe.gen)
        assertTrue(r.isStale("a"))
    }
}
