package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.nav.StoreRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreRegistryTest {

    private class FakeStore(val id: String, val routeNo: String? = null) {
        var startCount = 0
        var stopCount = 0
        var running = false
        val events = mutableListOf<String>()

        fun start() {
            check(!running) { "Double start on $id" }
            running = true
            startCount += 1
            events += "start"
        }

        fun stop() {
            check(running) { "Double stop on $id" }
            running = false
            stopCount += 1
            events += "stop"
        }
    }

    private fun newRegistry() = StoreRegistry<FakeStore>(
        start = { it.start() },
        stop = { it.stop() },
    )

    @Test
    fun acquireTwiceCallsFactoryAndStartOnce() {
        val registry = newRegistry()
        var factoryCalls = 0

        val first = registry.acquire("home") {
            factoryCalls += 1
            FakeStore("home-$factoryCalls")
        }
        val second = registry.acquire("home") {
            factoryCalls += 1
            FakeStore("home-$factoryCalls")
        }

        assertSame(first, second)
        assertEquals(1, factoryCalls)
        assertEquals(1, first.startCount)
        assertEquals(0, first.stopCount)
        assertEquals(2, registry.holderCount("home"))
    }

    @Test
    fun stopCalledOnlyAfterLastReleaseAndInstanceSurvives() {
        val registry = newRegistry()
        var factoryCalls = 0
        val factory = {
            factoryCalls += 1
            FakeStore("home-$factoryCalls")
        }

        val store = registry.acquire("home", factory)
        registry.acquire("home", factory)

        registry.release("home")
        assertTrue(store.running)
        assertEquals(0, store.stopCount)
        assertEquals(1, registry.holderCount("home"))

        registry.release("home")
        assertFalse(store.running)
        assertEquals(1, store.stopCount)
        assertEquals(0, registry.holderCount("home"))
        assertTrue(registry.contains("home"))

        // Extra release is ignored; no double stop.
        registry.release("home")
        assertEquals(1, store.stopCount)

        // Re-acquire reuses the same cached instance without calling factory again.
        val reacquired = registry.acquire("home", factory)
        assertSame(store, reacquired)
        assertEquals(1, factoryCalls)
        assertTrue(store.running)
        assertEquals(2, store.startCount)
        assertEquals(listOf("start", "stop", "start"), store.events)
    }

    @Test
    fun getOrCreateCachesWithoutStartingUntilAcquire() {
        val registry = newRegistry()
        var factoryCalls = 0
        val factory = {
            factoryCalls += 1
            FakeStore("r1")
        }

        val peeked = registry.getOrCreate("r1", factory)
        assertEquals(1, factoryCalls)
        assertEquals(0, peeked.startCount)
        assertFalse(peeked.running)

        val acquired = registry.acquire("r1", factory)
        assertSame(peeked, acquired)
        assertEquals(1, factoryCalls)
        assertEquals(1, acquired.startCount)
        assertTrue(acquired.running)
    }

    @Test
    fun retainOnlyEvictsUnheldUnreferencedAndNeverDoubleStops() {
        val registry = newRegistry()

        val kept = registry.acquire("r1") { FakeStore("r1") }
        val evicted = registry.acquire("r2") { FakeStore("r2") }
        val heldUnreferenced = registry.acquire("r3") { FakeStore("r3") }

        registry.release("r1")
        registry.release("r2")
        // r3 remains held (holders = 1, started = true).

        registry.retainOnly(setOf("r1"))

        assertTrue(registry.contains("r1"))
        assertFalse(registry.contains("r2"))
        assertTrue(registry.contains("r3"))

        // r2 was already stopped on release; retainOnly must not stop it a second time.
        assertEquals(1, evicted.stopCount)
        // r3 is still held so it stays running.
        assertTrue(heldUnreferenced.running)
        assertEquals(0, heldUnreferenced.stopCount)
        // r1 stays cached.
        assertSame(kept, registry.getOrCreate("r1") { FakeStore("r1-new") })
        // r2 was evicted so acquiring it creates a fresh instance.
        val r2Fresh = registry.acquire("r2") { FakeStore("r2-new") }
        assertNotSame(evicted, r2Fresh)
    }

    @Test
    fun clearStopsAllStartedStoresOnceAndEmptiesCache() {
        val registry = newRegistry()

        val runningA = registry.acquire("a") { FakeStore("a") }
        val runningB = registry.acquire("b") { FakeStore("b") }
        val stoppedC = registry.acquire("c") { FakeStore("c") }
        registry.release("c")
        val neverStartedD = registry.getOrCreate("d") { FakeStore("d") }

        registry.clear()

        assertEquals(0, registry.size())
        assertFalse(runningA.running)
        assertFalse(runningB.running)
        assertFalse(stoppedC.running)
        assertFalse(neverStartedD.running)

        assertEquals(1, runningA.stopCount)
        assertEquals(1, runningB.stopCount)
        assertEquals(1, stoppedC.stopCount)
        assertEquals(0, neverStartedD.stopCount)

        // Calling clear again is a no-op.
        registry.clear()
        assertEquals(1, runningA.stopCount)
        assertEquals(1, runningB.stopCount)
        assertEquals(1, stoppedC.stopCount)
    }

    @Test
    fun routeNoHintPassedToFactoryAndRefreshedAfterEviction() {
        val registry = newRegistry()

        val created = registry.getOrCreate("r1") { FakeStore("r1", "401") }
        assertEquals("401", created.routeNo)

        val acquired = registry.acquire("r1") { FakeStore("r1", "ignored") }
        assertSame(created, acquired)
        assertEquals("401", acquired.routeNo)

        registry.release("r1")
        registry.retainOnly(emptySet())

        val recreated = registry.acquire("r1") { FakeStore("r1", "급행1") }
        assertNotSame(created, recreated)
        assertEquals("급행1", recreated.routeNo)
    }
}
