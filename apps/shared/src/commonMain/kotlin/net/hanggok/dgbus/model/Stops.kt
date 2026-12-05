package net.hanggok.dgbus.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive

/** `GET /api/stops/search?q=` */
@Serializable
data class StopsSearchResponse(
    val ready: Boolean = false,
    val stops: List<CatalogStop> = emptyList(),
)

@Serializable
data class CatalogStop(
    val bsId: String,
    val bsNm: String = "",
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val wincId: String = "",
    /** Comma-separated route numbers passing the stop. */
    val routes: String = "",
)

/** One row of `GET /api/stops/catalog`, wire form `[bsId, bsNm, lat, lng]`. */
@Serializable(with = CatalogEntrySerializer::class)
data class CatalogEntry(val bsId: String, val bsNm: String, val lat: Double, val lng: Double)

object CatalogEntrySerializer : KSerializer<CatalogEntry> {
    private val delegate = JsonArray.serializer()
    override val descriptor: SerialDescriptor = delegate.descriptor
    override fun deserialize(decoder: Decoder): CatalogEntry {
        val a = delegate.deserialize(decoder)
        if (a.size < 4) throw SerializationException("catalog row needs 4 values, got ${a.size}")
        return CatalogEntry(
            bsId = a[0].jsonPrimitive.content,
            bsNm = a[1].jsonPrimitive.content,
            lat = a[2].jsonPrimitive.double,
            lng = a[3].jsonPrimitive.double,
        )
    }
    override fun serialize(encoder: Encoder, value: CatalogEntry) {
        delegate.serialize(
            encoder,
            JsonArray(
                listOf(
                    JsonPrimitive(value.bsId), JsonPrimitive(value.bsNm),
                    JsonPrimitive(value.lat), JsonPrimitive(value.lng),
                ),
            ),
        )
    }
}

/** Catalog body plus the `ETag` the server sent (quotes and weak prefix stripped). */
data class StopsCatalogResponse(val stops: List<CatalogEntry>, val etag: String?)

@Serializable
data class UsageBrief(
    val date: String = "",
    val total: Int = 0,
    val limit: Int = 0,
    val ratio: Double = 0.0,
    val level: String = "ok",
)

@Serializable
data class StopIndexStatus(
    val ready: Boolean = false,
    val builtAt: Double = 0.0,
    val routes: Int = 0,
    val stops: Int = 0,
    val building: Boolean = false,
    val error: String = "",
)

/** A route passing the stop (`stop_info.routes[]`). */
@Serializable
data class StopRoute(
    val routeId: String,
    @Serializable(with = LooseStringSerializer::class) val routeNo: String? = null,
    @Serializable(with = LooseStringSerializer::class) val routeTCd: String? = null,
    @Serializable(with = LooseStringSerializer::class) val moveDir: String? = null,
    val seq: Int = 0,
    val note: String? = null,
    /** "out" or "back" on round-trip routes. */
    val leg: String? = null,
    val origin: String? = null,
    val dest: String? = null,
    val via: String? = null,
    val label: String? = null,
)

/** An arrival at the stop (`stop_info.arrivals[]`). `src == "yc"` marks Yeongcheon BIS rows. */
@Serializable
data class StopArrival(
    val routeId: String? = null,
    @Serializable(with = LooseStringSerializer::class) val routeNo: String? = null,
    @Serializable(with = LooseStringSerializer::class) val moveDir: String? = null,
    @Serializable(with = LooseStringSerializer::class) val vhcNo2: String? = null,
    val lowFloor: Boolean? = null,
    val model: String? = null,
    val modelYear: Int? = null,
    val arrState: String? = null,
    /** Seconds until arrival, null when unknown. */
    val arrTime: Int? = null,
    /** Stops left, null when unknown. */
    val bsGap: Int? = null,
    val bsNm: String? = null,
    val leg: String? = null,
    val src: String? = null,
    val estimated: Boolean? = null,
    val origin: String? = null,
    val dest: String? = null,
    val via: String? = null,
    val label: String? = null,
)

/** `GET /api/stops/{bsId}` */
@Serializable
data class StopInfoResponse(
    val bsId: String,
    val index: StopIndexStatus? = null,
    val routes: List<StopRoute> = emptyList(),
    val arrivals: List<StopArrival> = emptyList(),
    val arrivalError: String? = null,
    val updatedAt: Double? = null,
    val usage: UsageBrief? = null,
)
