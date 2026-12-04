package net.hanggok.dgbus.model

import kotlinx.serialization.Serializable
import net.hanggok.dgbus.Region

/** Region from the server's `co` code (dg/gs/yc). Never inferred from a route number. */
fun regionOf(co: String?): Region = when (co) {
    "dg" -> Region.Daegu
    "gs" -> Region.Gyeongsan
    "yc" -> Region.Yeongcheon
    else -> Region.Unknown
}

/** Incremental precise-location chunk (`common.schema.json#/$defs/chunk`). */
@Serializable
data class Chunk(
    val posNo: Int = 0,
    val gpsTm: String? = null,
    @Serializable(with = LooseDoubleSerializer::class) val speed: Double? = null,
    val dstBsNm: String? = null,
    @Serializable(with = LooseIntSerializer::class) val dstBsSeq: Int? = null,
    val v: List<LatLng> = emptyList(),
)

/**
 * One vehicle item. Covers the precise, fallback, area and nearby variants of
 * `common.schema.json` (preciseVehicle, fallbackVehicle, areaVehicle, nearbyVehicle): fields a
 * variant does not carry stay null/empty.
 */
@Serializable
data class Vehicle(
    val id: String,
    val vhcNo: String? = null,
    @Serializable(with = LooseStringSerializer::class) val vhcNo2: String? = null,
    /** Operator code: dg, gs, yc or empty. */
    val co: String = "",
    val routeId: String? = null,
    @Serializable(with = LooseStringSerializer::class) val routeNo: String? = null,
    @Serializable(with = LooseStringSerializer::class) val routeTCd: String? = null,
    @Serializable(with = LooseStringSerializer::class) val moveDir: String? = null,
    val vhcTCd: String? = null,
    val dirLabel: String? = null,
    val lowFloor: Boolean? = null,
    val model: String? = null,
    val modelYear: Int? = null,
    val gpsTm: String? = null,
    @Serializable(with = LooseDoubleSerializer::class) val speed: Double? = null,
    val heading: Double? = null,
    val chunks: List<Chunk> = emptyList(),
    /** Stop-level fallback position, used while `chunks` is empty. */
    val stopPos: LatLng? = null,
    @Serializable(with = LooseIntSerializer::class) val seq: Int? = null,
    @Serializable(with = LooseStringSerializer::class) val bsId: String? = null,
    /** Meters from the requested center (area / nearby only). */
    val distM: Int? = null,
    /** Nearby only: distance to the user is shrinking (true), growing (false) or unknown (null). */
    val approaching: Boolean? = null,
    /** Nearby only: inside the requested radius (false = listed as an approaching bus). */
    val inRadius: Boolean? = null,
) {
    val region: Region get() = regionOf(co)
}

/** Per-branch tracker status in grouped live responses. */
@Serializable
data class BranchStatus(
    val mode: String = "",
    val message: String = "",
)
