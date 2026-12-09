package br.redlogger

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigInteger
import java.util.Locale

internal data class DdtValueOption(val code: BigInteger, val label: String)

internal fun ddtOptions(definition: JsonObject): List<DdtValueOption> {
    val values = definition["lists"] as? JsonObject ?: return emptyList()
    return values.mapNotNull { (key, value) ->
        val code = key.toBigIntegerOrNull() ?: return@mapNotNull null
        val label = (value as? JsonPrimitive)?.contentOrNull?.trim()
            ?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
        DdtValueOption(code, localizedDdtState(label))
    }.sortedBy { it.code }
}

private fun localizedDdtState(label: String): String = when (label.lowercase(Locale.ROOT)) {
    "on" -> "Ligado"
    "off" -> "Desligado"
    "true", "yes", "oui" -> "Sim"
    "false", "no", "non" -> "Não"
    "enabled", "active", "activé" -> "Ativo"
    "disabled", "inactive", "désactivé" -> "Inativo"
    else -> label
}
