package net.hanggok.dgbus.live

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class WsConnectorTest {
    @Test
    fun upgradeStatusReadsKtorsHandshakeMessage() {
        assertEquals(401, upgradeStatus(IllegalStateException("Handshake exception, expected status code 101 but was: 401")))
        assertEquals(302, upgradeStatus(IllegalStateException("expected status code 101 but was 302")))
        assertEquals(403, upgradeStatus(WsUpgradeRejectedException(403)))
        assertNull(upgradeStatus(java.io.IOException("connection reset")))
        assertNull(upgradeStatus(IllegalStateException(null as String?)))
    }

    @Test
    fun aRejectedUpgradeBecomesWsUpgradeRejectedException() = runTest {
        for (status in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden, HttpStatusCode.Found)) {
            val client = HttpClient(MockEngine { respond("", status) }) {
                install(WebSockets)
                followRedirects = false
            }
            val e = assertFailsWith<WsUpgradeRejectedException>("status ${status.value}") {
                KtorWsConnector(client).connect("wss://test.hanggok.net/ws?v=2")
            }
            assertEquals(status.value, e.status)
        }
    }
}
