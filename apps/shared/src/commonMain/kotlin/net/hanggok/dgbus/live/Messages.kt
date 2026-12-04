package net.hanggok.dgbus.live

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/*
 * Wire models of protocol v2 (docs/contract/v2/protocol.md).
 *
 * Vehicle payloads (`snap.data`, `delta.add`, `fields`) stay `JsonObject` / `JsonElement`: the reducer is
 * generic over the v1 vehicle items and rebuilds the exact v1 response. Numbers whose text must survive a
 * round trip unchanged (`updatedAt`, `radius`) are kept as `JsonElement`.
 */

// --- targets (`sub.target`, tagged by `kind`) ---------------------------------------------------

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("kind")
sealed interface SubTarget {
    @Serializable
    @SerialName("routes")
    data class Routes(val routes: List<WireRoute>) : SubTarget

    @Serializable
    @SerialName("area")
    data class Area(val lat: Double, val lng: Double, val r: Double) : SubTarget

    @Serializable
    @SerialName("nearby")
    data class Nearby(val lat: Double, val lng: Double, val r: Double) : SubTarget

    @Serializable
    @SerialName("stop")
    data class Stop(val bsId: String) : SubTarget
}

@Serializable
data class WireRoute(val routeId: String, val routeTCd: String? = null)

// --- client -> server --------------------------------------------------------------------------

sealed interface ClientMessage

@Serializable
data class SubMsg(val id: String, val gen: Long, val target: SubTarget) : ClientMessage

@Serializable
data class UnsubMsg(val id: String) : ClientMessage

@Serializable
data class PingMsg(val t: Long? = null) : ClientMessage

// --- server -> client --------------------------------------------------------------------------

sealed interface ServerMessage

@Serializable
data class HelloLimits(
    val maxSubs: Int,
    val maxRoutes: Int,
    val maxMessageBytes: Int,
    val subBurst: Int,
    val subPerSec: Double,
)

@Serializable
data class Hello(
    val protocol: Int,
    val minProtocol: Int,
    val build: String,
    val heartbeat: Int,
    val idleTimeout: Int,
    val limits: HelloLimits,
) : ServerMessage

@Serializable
data class Snap(
    val id: String,
    val gen: Long,
    val seq: Long,
    val reason: String,
    val kind: String,
    val data: JsonObject,
) : ServerMessage

/** `upd` entry of a delta; at least one of chunks, reset, fields, unset is present. */
@Serializable
data class VehicleUpdate(
    val id: String,
    val reset: Boolean? = null,
    val chunks: List<JsonElement>? = null,
    val fields: JsonObject? = null,
    val unset: List<String>? = null,
)

@Serializable
data class Delta(
    val id: String,
    val gen: Long,
    val seq: Long,
    val updatedAt: JsonElement,
    val add: List<JsonObject>? = null,
    val upd: List<VehicleUpdate>? = null,
    val del: List<String>? = null,
) : ServerMessage

/** The complete meta block (not a diff). Absent `branches` / `radius` / `refreshing` mean "delete the key". */
@Serializable
data class Status(
    val id: String,
    val gen: Long,
    val seq: Long,
    val updatedAt: JsonElement,
    val mode: String,
    val message: String,
    val branches: JsonObject? = null,
    val radius: JsonElement? = null,
    val refreshing: Boolean? = null,
) : ServerMessage

@Serializable
data class Pong(val t: Long? = null) : ServerMessage

@Serializable
data class ErrorMsg(
    val code: String,
    val message: String,
    val id: String? = null,
    val gen: Long? = null,
    val fatal: Boolean,
) : ServerMessage

/**
 * Any server frame with an unknown `type` (or one that does not decode): ignored by clients.
 * [malformed] is true when a `snap`, `delta` or `status` of a known shape failed to decode; [id] is then its
 * subscription id (when readable) and the hub treats the frame as a resync trigger.
 */
data class UnknownMessage(val type: String?, val id: String? = null, val malformed: Boolean = false) : ServerMessage

/** Error codes of `error.code`. Clients branch on the code only. */
object ErrorCodes {
    const val BAD_MESSAGE = "bad_message"
    const val MESSAGE_TOO_LARGE = "message_too_large"
    const val UNSUPPORTED_VERSION = "unsupported_version"
    const val BAD_TARGET = "bad_target"
    const val TOO_MANY_SUBS = "too_many_subs"
    const val TOO_MANY_ROUTES = "too_many_routes"
    const val CAPACITY = "capacity"
    const val RATE_LIMITED = "rate_limited"
    const val INTERNAL = "internal"
}

/** Close code the server uses for `unsupported_version`. */
const val CLOSE_UNSUPPORTED_VERSION = 4426

object LiveCodec {
    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
        coerceInputValues = false
    }

    // --- decode ---

    /** Never throws: anything that is not a known, well-formed server message becomes [UnknownMessage]. */
    fun decodeServer(text: String): ServerMessage {
        val obj = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return UnknownMessage(null)
        return decodeServer(obj)
    }

    fun decodeServer(obj: JsonObject): ServerMessage {
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
        return try {
            when (type) {
                "hello" -> json.decodeFromJsonElement(Hello.serializer(), obj)
                "snap" -> json.decodeFromJsonElement(Snap.serializer(), obj)
                "delta" -> json.decodeFromJsonElement(Delta.serializer(), obj)
                "status" -> json.decodeFromJsonElement(Status.serializer(), obj)
                "pong" -> json.decodeFromJsonElement(Pong.serializer(), obj)
                "error" -> json.decodeFromJsonElement(ErrorMsg.serializer(), obj)
                else -> UnknownMessage(type)
            }
        } catch (e: Exception) {
            if (type == "snap" || type == "delta" || type == "status") {
                UnknownMessage(type, (obj["id"] as? JsonPrimitive)?.contentOrNull, malformed = true)
            } else {
                UnknownMessage(type)
            }
        }
    }

    /** Decodes a client message (used by tests and fakes); null when it is not one. */
    fun decodeClient(obj: JsonObject): ClientMessage? {
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
        return try {
            when (type) {
                "sub" -> json.decodeFromJsonElement(SubMsg.serializer(), obj)
                "unsub" -> json.decodeFromJsonElement(UnsubMsg.serializer(), obj)
                "ping" -> json.decodeFromJsonElement(PingMsg.serializer(), obj)
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    // --- encode ---

    fun encodeClient(msg: ClientMessage): String = json.encodeToString(JsonObject.serializer(), clientToJson(msg))

    fun clientToJson(msg: ClientMessage): JsonObject = when (msg) {
        is SubMsg -> tagged("sub", json.encodeToJsonElement(SubMsg.serializer(), msg))
        is UnsubMsg -> tagged("unsub", json.encodeToJsonElement(UnsubMsg.serializer(), msg))
        is PingMsg -> tagged("ping", json.encodeToJsonElement(PingMsg.serializer(), msg))
    }

    /** Server messages are only encoded by tests and fakes. */
    fun serverToJson(msg: ServerMessage): JsonObject = when (msg) {
        is Hello -> tagged("hello", json.encodeToJsonElement(Hello.serializer(), msg))
        is Snap -> tagged("snap", json.encodeToJsonElement(Snap.serializer(), msg))
        is Delta -> tagged("delta", json.encodeToJsonElement(Delta.serializer(), msg))
        is Status -> tagged("status", json.encodeToJsonElement(Status.serializer(), msg))
        is Pong -> tagged("pong", json.encodeToJsonElement(Pong.serializer(), msg))
        is ErrorMsg -> tagged("error", json.encodeToJsonElement(ErrorMsg.serializer(), msg))
        is UnknownMessage -> buildJsonObject { msg.type?.let { put("type", JsonPrimitive(it)) } }
    }

    private fun tagged(type: String, body: JsonElement): JsonObject = buildJsonObject {
        put("type", JsonPrimitive(type))
        for ((k, v) in body.jsonObject) put(k, v)
    }
}
