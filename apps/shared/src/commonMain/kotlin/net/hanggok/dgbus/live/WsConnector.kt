package net.hanggok.dgbus.live

import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** One open WebSocket, reduced to what the hub needs: text frames in, text frames out. */
interface WsSession {
    /** The next text frame; null once the socket is closed. Throws when the transport fails. */
    suspend fun receive(): String?

    suspend fun send(text: String)

    /** The close code of the peer or the transport once [receive] returned null; null when unknown. */
    suspend fun closeCode(): Int?

    suspend fun close()
}

/** Opens the socket. The hub passes the full `ws(s)://.../ws?v=N` URL. Throws when the upgrade fails. */
fun interface WsConnector {
    suspend fun connect(url: String): WsSession
}

/**
 * The upgrade request was answered with an HTTP status instead of `101` (401/403 from the access gateway,
 * a 3xx to a login page, ...). Connectors throw this so the hub can tell an auth rejection from a plain failure.
 */
class WsUpgradeRejectedException(val status: Int, message: String? = null) : Exception(message)

/** Default connector: the shared ktor client (its WebSockets plugin must be installed). */
class KtorWsConnector(
    private val client: HttpClient,
    private val extraHeaders: () -> Map<String, String> = { emptyMap() },
) : WsConnector {
    override suspend fun connect(url: String): WsSession {
        val headers = extraHeaders()
        val session = try {
            client.webSocketSession(urlString = url) {
                for ((k, v) in headers) this.headers.append(k, v)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val status = upgradeStatus(e) ?: throw e
            throw WsUpgradeRejectedException(status, e.message)
        }
        return KtorWsSession(session)
    }
}

private val UPGRADE_STATUS = Regex("""expected status code 101 but was:?\s*(\d{3})""")

/** The HTTP status a failed WebSocket handshake was answered with, or null when [e] is some other failure. */
internal fun upgradeStatus(e: Throwable): Int? {
    if (e is WsUpgradeRejectedException) return e.status
    if (e is ResponseException) return e.response.status.value
    // ktor's WebSockets plugin: "Handshake exception, expected status code 101 but was: 401"
    return UPGRADE_STATUS.find(e.message ?: "")?.groupValues?.get(1)?.toIntOrNull()
}

internal class KtorWsSession(private val session: DefaultClientWebSocketSession) : WsSession {
    override suspend fun receive(): String? {
        while (true) {
            val frame = session.incoming.receiveCatching().getOrNull() ?: return null
            if (frame is Frame.Text) return frame.readText()
            // binary frames are not part of the protocol; control frames are handled by ktor
        }
    }

    override suspend fun send(text: String) {
        session.send(Frame.Text(text))
    }

    override suspend fun closeCode(): Int? =
        withTimeoutOrNull(1_000) { session.closeReason.await()?.code?.toInt() }

    override suspend fun close() {
        session.close(CloseReason(CloseReason.Codes.NORMAL, ""))
    }
}
