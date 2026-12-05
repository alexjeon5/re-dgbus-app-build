package net.hanggok.dgbus.model

import kotlinx.serialization.json.Json

/** The one `Json` configuration used for every wire payload (REST bodies and v2 messages). */
object DgbusJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        encodeDefaults = false
        isLenient = true
    }
}
