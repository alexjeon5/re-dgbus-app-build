package net.hanggok.dgbus.live

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

internal object ContractFiles {
    val v2: File = File(System.getProperty("contract.dir") ?: error("contract.dir is not set"), "v2")

    fun jsonFiles(sub: String): List<File> =
        File(v2, sub).listFiles { f -> f.extension == "json" }!!.sortedBy { it.name }

    fun parse(file: File): JsonElement = Json.parseToJsonElement(file.readText())

    fun parseObject(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
}

/**
 * JSON equality that ignores number formatting (`800` == `800.0`) and object key order.
 * Strings stay strings.
 */
internal fun JsonElement.sameAs(other: JsonElement): Boolean = when {
    this is JsonObject && other is JsonObject ->
        keys == other.keys && keys.all { this[it]!!.sameAs(other[it]!!) }
    this is JsonArray && other is JsonArray ->
        size == other.size && indices.all { this[it].sameAs(other[it]) }
    this is JsonNull && other is JsonNull -> true
    this is JsonPrimitive && other is JsonPrimitive ->
        if (!isString && !other.isString && doubleOrNull != null && other.doubleOrNull != null) {
            doubleOrNull == other.doubleOrNull
        } else {
            isString == other.isString && content == other.content
        }
    else -> false
}
