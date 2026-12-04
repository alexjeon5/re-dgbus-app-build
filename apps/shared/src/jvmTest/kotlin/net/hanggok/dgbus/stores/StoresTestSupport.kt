package net.hanggok.dgbus.stores

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.hanggok.dgbus.ConnectionState
import net.hanggok.dgbus.DgbusConfig
import net.hanggok.dgbus.LiveFeed
import net.hanggok.dgbus.LiveSubscription
import net.hanggok.dgbus.LiveTarget
import net.hanggok.dgbus.api.DgbusApi
import net.hanggok.dgbus.api.createHttpClient
import net.hanggok.dgbus.live.ContractFiles

internal class FakeSub(var target: LiveTarget) : LiveSubscription {
    private val flow = MutableSharedFlow<JsonObject>(replay = 1)
    val replaced = mutableListOf<LiveTarget>()
    var closed = false

    override val updates: Flow<JsonObject> get() = flow
    override fun replace(target: LiveTarget) {
        this.target = target
        replaced += target
    }
    override fun close() {
        closed = true
    }
    fun push(obj: JsonObject) {
        flow.tryEmit(obj)
    }
}

internal class FakeLiveFeed : LiveFeed {
    override val connection: StateFlow<ConnectionState> = MutableStateFlow(ConnectionState.Live)
    val opened = mutableListOf<FakeSub>()
    override fun open(target: LiveTarget): LiveSubscription = FakeSub(target).also { opened += it }
}

internal class Api(val api: DgbusApi, val requests: MutableList<HttpRequestData>)

internal fun mockApi(handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): Api {
    val config = DgbusConfig(baseUrl = "https://example.test")
    val seen = mutableListOf<HttpRequestData>()
    val engine = MockEngine { request ->
        seen += request
        handler(request)
    }
    return Api(DgbusApi(createHttpClient(config, engine = engine), config), seen)
}

internal fun MockRequestHandleScope.json(body: String): HttpResponseData =
    respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))

/** The `data` object of a v2 example message, e.g. `snap_nearby`. */
internal fun exampleData(name: String): JsonObject =
    ContractFiles.parse(ContractFiles.v2.resolve("examples/$name.json")).jsonObject.getValue("data").jsonObject

/** Copy of [data] where every vehicle item gets [change] applied to its fields. */
internal fun withVehicles(data: JsonObject, change: (Map<String, JsonElement>) -> Map<String, JsonElement>): JsonObject {
    val items = data.getValue("vehicles").jsonArray.map { JsonObject(change(it.jsonObject)) }
    return JsonObject(data + ("vehicles" to JsonArray(items)))
}

internal fun Map<String, JsonElement>.with(key: String, value: String) = this + (key to JsonPrimitive(value))

/**
 * The mock engine answers on a real thread, outside the virtual clock: run pending virtual work
 * and give real time to the engine until [done] holds.
 */
internal suspend fun TestScope.awaitEngine(done: () -> Boolean) {
    repeat(1000) {
        advanceUntilIdle()
        if (done()) return
        withContext(Dispatchers.Default) { delay(10) }
    }
}
