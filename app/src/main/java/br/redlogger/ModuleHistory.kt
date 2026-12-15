package br.redlogger

import android.content.SharedPreferences
import java.time.Instant
import kotlinx.serialization.json.*

internal fun moduleHistoryKey(vehicle: String, module: String, target: DdtCanTarget): String =
    JsonArray(listOf(vehicle, module, target.tx, target.rx).map { JsonPrimitive(it) }).toString()

internal fun readModuleHistory(store: SharedPreferences, key: String): List<String> = runCatching {
    Json.parseToJsonElement(store.getString(key, "[]") ?: "[]").jsonArray.map { it.jsonPrimitive.content }
}.getOrDefault(emptyList())

internal fun appendModuleHistory(store: SharedPreferences, key: String, text: String): List<String> {
    val updated = (listOf("${Instant.now()}\n$text") + readModuleHistory(store, key)).take(12)
    store.edit().putString(key, JsonArray(updated.map { JsonPrimitive(it) }).toString()).apply()
    return updated
}
