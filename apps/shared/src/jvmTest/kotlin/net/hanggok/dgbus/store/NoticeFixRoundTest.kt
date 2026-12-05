package net.hanggok.dgbus.store

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import net.hanggok.dgbus.Dgbus
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.auth.AuthManager
import net.hanggok.dgbus.platform.PlatformDeps
import net.hanggok.dgbus.platform.SecureStore
import net.hanggok.dgbus.stores.FakeLiveFeed
import net.hanggok.dgbus.stores.json
import net.hanggok.dgbus.stores.mockApi
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NoticeFixRoundTest {
    private fun n(kind: NoticeKind, key: String = kind.name) = Notice(kind, key, kind.name)

    @Test
    fun defaultClockExpiresTheToast() {
        val nc = NoticeCenter()
        nc.show(n(NoticeKind.Status))
        nc.show(n(NoticeKind.Toast))
        nc.tick()
        assertEquals(NoticeKind.Toast, nc.current.value?.kind)
        Thread.sleep(3900)
        nc.tick()
        assertEquals(NoticeKind.Status, nc.current.value?.kind)
    }

    @Test
    fun dgbusNoticesUseTheInjectedClock() = runTest {
        var now = 10_000L
        val prefs = MapSettings()
        val dgbus = Dgbus(
            AuthManager(DgbusConfig(baseUrl = "https://example.test"), SecureStore(PlatformDeps())),
            FakeLiveFeed(),
            mockApi { json("{}") }.api,
            FavoritesStore(prefs),
            SettingsStore(prefs),
            backgroundScope,
            nowMs = { now },
        )
        val nc = dgbus.notices()
        nc.show(n(NoticeKind.Update))
        nc.show(n(NoticeKind.Toast))
        now += 3_799
        nc.tick()
        assertEquals(NoticeKind.Toast, nc.current.value?.kind)
        now += 1
        nc.tick()
        assertEquals(NoticeKind.Update, nc.current.value?.kind)
    }

    @Test
    fun concurrentShowsClearsAndTicksLoseNothing() {
        var now = 0L
        val nc = NoticeCenter { now }
        val failures = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val workers = (0 until 6).map { w ->
            thread {
                try {
                    repeat(2000) { i ->
                        val kind = NoticeKind.entries[(i + w) % NoticeKind.entries.size]
                        nc.show(n(kind, "k$w-$i"))
                        nc.current.value
                        nc.riding = (i % 3 == 0)
                        nc.clear("k$w-$i")
                        nc.tick()
                    }
                } catch (e: Throwable) {
                    failures += e
                }
            }
        }
        workers.forEach { it.join() }
        assertTrue(failures.isEmpty(), failures.firstOrNull()?.toString())
        // every shown notice was cleared again by its own key
        nc.riding = false
        assertNull(nc.current.value)
    }
}
