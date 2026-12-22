package net.hanggok.dgbus.update

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

class AppUpdatesTest {
    private val base = "https://apps.example.com/u/key/"
    private var requests = 0
    private var status = HttpStatusCode.OK
    private var answer = latest(48)

    private fun latest(build: Int, file: String = "dgbus-37f5f08-1.ipa") =
        """{"version_name":"0.1.0-37f5f08","commit":"37f5f08","build_version":"$build","date":"2026-12-17T17:19:03Z",
           "ipa":"$file","bytes":1,"notes":"- 서버 전환\n- 앱 업데이트\n"}"""

    private fun engine(test: TestScope) = MockEngineConfig().apply {
        dispatcher = StandardTestDispatcher(test.testScheduler)
        addHandler { requests++; respond(answer, status) }
    }

    private fun TestScope.updates(appBuild: Int, base: String = this@AppUpdatesTest.base, scope: CoroutineScope = this) =
        AppUpdates(base, appBuild, HttpClient(MockEngine(engine(this))), scope, testScheduler.timeSource)

    @Test
    fun aNewerBuildIsAnnouncedWithItsNotesAndAddresses() = runTest {
        val u = updates(47)
        assertEquals(UpdateCheck.Newer, u.checkNow())
        val found = u.prompt.value!!
        assertEquals(48, found.build)
        assertEquals("0.1.0 (48)", found.versionName)
        assertEquals(listOf("서버 전환", "앱 업데이트"), found.notes)
        assertEquals(base + "dgbus-37f5f08-1.ipa", found.fileUrl)
        assertEquals(base + "dgbus.plist?b=37f5f08", found.manifestUrl)
    }

    @Test
    fun theSameOrAnOlderBuildIsNot() = runTest {
        for (mine in listOf(48, 49)) {
            val u = updates(mine)
            assertEquals(UpdateCheck.UpToDate, u.checkNow())
            assertNull(u.prompt.value)
        }
    }

    @Test
    fun laterHidesThisBuildUntilANewerOneOrAManualCheck() = runTest {
        val u = updates(47)
        u.checkSometimes(); testScheduler.advanceUntilIdle()
        assertEquals(48, u.prompt.value?.build)
        u.later()
        testScheduler.advanceTimeBy(31.minutes)
        u.checkSometimes(); testScheduler.advanceUntilIdle()
        assertNull(u.prompt.value)
        assertEquals(UpdateCheck.Newer, u.checkNow())
        assertEquals(48, u.prompt.value?.build)
        u.later()
        answer = latest(49)
        testScheduler.advanceTimeBy(31.minutes)
        u.checkSometimes(); testScheduler.advanceUntilIdle()
        assertEquals(49, u.prompt.value?.build)
    }

    @Test
    fun comingBackSoonDoesNotAskAgainButAFailureDoes() = runTest {
        val u = updates(48)
        repeat(3) { u.checkSometimes(); testScheduler.advanceUntilIdle() }
        assertEquals(1, requests)
        status = HttpStatusCode.NotFound
        testScheduler.advanceTimeBy(31.minutes)
        repeat(2) { u.checkSometimes(); testScheduler.advanceUntilIdle() }
        assertEquals(3, requests)
    }

    @Test
    fun aBadAnswerIsAFailure() = runTest {
        val u = updates(47)
        val bad = listOf("<html>", "{}", latest(48, "https://evil.test/x.ipa"), latest(48, "../x.ipa"), latest(48, "//evil.test/x"), latest(48, ""))
        for (text in bad) {
            answer = text
            assertEquals(UpdateCheck.Failed, u.checkNow(), text)
            assertNull(u.prompt.value)
        }
    }

    @Test
    fun withoutAddressOrBuildNumberItIsOff() = runTest {
        for (u in listOf(updates(0), updates(47, base = ""))) {
            u.checkSometimes(); testScheduler.advanceUntilIdle()
            assertEquals(UpdateCheck.Off, u.checkNow())
        }
        assertEquals(0, requests)
    }
}
