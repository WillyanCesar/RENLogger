package br.redlogger

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigInteger
import java.util.Locale

internal data class DdtValueOption(val code: BigInteger, val label: String)

internal val quickModeLabels = mapOf(
    "ONE_FLASH_PER_CSW_MODE" to "1 piscada",
    "THREE_FLASH_PER_CSW_MODE" to "3 piscadas",
    "FIVE_FLASH_PER_CSW_MODE" to "5 piscadas",
    "AUTO_FOLDING_ACTIVATION_DISABLE" to "Desativado",
    "AUTO_FOLDING_ACTIVATION_IGN" to "Pela ignição",
    "AUTO_FOLDING_ACTIVATION_UNLOCK" to "Ao destravar"
)

internal fun ddtOptions(definition: JsonObject): List<DdtValueOption> {
    val values = definition["lists"] as? JsonObject ?: return emptyList()
    return values.mapNotNull { (key, value) ->
        val code = key.toBigIntegerOrNull() ?: return@mapNotNull null
        val label = (value as? JsonPrimitive)?.contentOrNull?.trim()
            ?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
        if (label in setOf("MOTORWAY_FLASHER_STATUS_NOT_USED", "AUTO_FOLDING_ACTIVATION_NOT_USE")) return@mapNotNull null
        DdtValueOption(code, quickModeLabels[label] ?: localizedDdtState(label))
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
