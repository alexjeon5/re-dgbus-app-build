package net.hanggok.dgbus.platform

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** In-memory only: the JVM target exists for host tests. */
actual class SecureStore actual constructor(deps: PlatformDeps) {
    private val map = ConcurrentHashMap<String, String>()
    private val reads = AtomicInteger()

    /** Number of [get] calls so far (tests check that hot paths do not hit the store). */
    internal val getCount: Int get() = reads.get()

    /** Runs before every [put]; a test throws from it to simulate a store that refuses a write. */
    @Volatile
    internal var beforePut: (key: String) -> Unit = {}

    actual fun get(key: String): String? {
        reads.incrementAndGet()
        return map[key]
    }

    @Throws(Exception::class)
    actual fun put(key: String, value: String) {
        beforePut(key)
        map[key] = value
    }

    actual fun remove(key: String) {
        map.remove(key)
    }
}
