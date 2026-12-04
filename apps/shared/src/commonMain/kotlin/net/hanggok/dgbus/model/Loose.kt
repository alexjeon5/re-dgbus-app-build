package net.hanggok.dgbus.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/*
 * Several upstream fields are forwarded without coercion and may arrive as a string or a number
 * (v1 README "Raw upstream field types": vhcNo2, moveDir, routeNo, routeTCd, bsId, seq, dstBsSeq,
 * speed). These serializers accept either form and never fail on a value of the wrong type
 * (it becomes null). They are decode-oriented: models are read-only views of server payloads.
 */

private fun JsonDecoder.primitiveOrNull(): JsonPrimitive? =
    (decodeJsonElement() as? JsonPrimitive)?.takeIf { it !is JsonNull }

/** String or number -> String (numbers keep their JSON text, e.g. `1234` -> "1234"). */
object LooseStringSerializer : KSerializer<String?> {
    override val descriptor: SerialDescriptor = String.serializer().nullable.descriptor
    override fun deserialize(decoder: Decoder): String? {
        val d = decoder as? JsonDecoder ?: return decoder.decodeString()
        return d.primitiveOrNull()?.content
    }
    override fun serialize(encoder: Encoder, value: String?) {
        if (value == null) encoder.encodeNull() else encoder.encodeString(value)
    }
}

/** Number or numeric string -> Double. */
object LooseDoubleSerializer : KSerializer<Double?> {
    override val descriptor: SerialDescriptor = Double.serializer().nullable.descriptor
    override fun deserialize(decoder: Decoder): Double? {
        val d = decoder as? JsonDecoder ?: return decoder.decodeDouble()
        val p = d.primitiveOrNull() ?: return null
        return p.doubleOrNull ?: p.content.trim().toDoubleOrNull()
    }
    override fun serialize(encoder: Encoder, value: Double?) {
        if (value == null) encoder.encodeNull() else encoder.encodeDouble(value)
    }
}

/** Integer or numeric string -> Int. */
object LooseIntSerializer : KSerializer<Int?> {
    override val descriptor: SerialDescriptor = Int.serializer().nullable.descriptor
    override fun deserialize(decoder: Decoder): Int? {
        val d = decoder as? JsonDecoder ?: return decoder.decodeInt()
        val p = d.primitiveOrNull() ?: return null
        return p.intOrNull ?: p.content.trim().toIntOrNull() ?: p.doubleOrNull?.toInt()
    }
    override fun serialize(encoder: Encoder, value: Int?) {
        if (value == null) encoder.encodeNull() else encoder.encodeInt(value)
    }
}

/** WGS84 point, wire form `[lat, lng]`. */
@Serializable(with = LatLngSerializer::class)
data class LatLng(val lat: Double, val lng: Double)

object LatLngSerializer : KSerializer<LatLng> {
    private val delegate = ListSerializer(Double.serializer())
    override val descriptor: SerialDescriptor = delegate.descriptor
    override fun deserialize(decoder: Decoder): LatLng {
        val list = delegate.deserialize(decoder)
        if (list.size < 2) throw SerializationException("LatLng needs [lat, lng], got ${list.size} values")
        return LatLng(list[0], list[1])
    }
    override fun serialize(encoder: Encoder, value: LatLng) =
        delegate.serialize(encoder, listOf(value.lat, value.lng))
}
