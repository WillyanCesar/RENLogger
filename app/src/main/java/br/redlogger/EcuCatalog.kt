package br.redlogger

import kotlinx.serialization.json.JsonObject
import java.text.Normalizer
import java.util.Locale

internal data class CatalogModule(
    val filename: String,
    val name: String,
    val group: String,
    val protocol: String,
    val address: String,
    val hasDefinition: Boolean = true,
    val hasLayout: Boolean = true,
    val identities: Set<RenaultIdentity> = emptySet()
) {
    val category = ecuCategory(group)
    val available get() = hasDefinition && hasLayout
}

private fun ecuCategory(group: String): String {
    val key = Normalizer.normalize(group.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
    return when {
        key == "can" || key.startsWith("gateway") -> "Rede CAN e gateways"
        key.contains("inject") || key.startsWith("ecm") || key.contains("injection") -> "Motor e injeção"
        key.startsWith("abs") || key.contains("frein") || key.startsWith("esp") -> "Freios e estabilidade"
        key.contains("airbag") || key == "srs" || key == "securite" -> "Segurança"
        key.contains("direction") || key.startsWith("eps") || key.startsWith("gep") -> "Direção e chassi"
        key.startsWith("bva") || key.startsWith("tcm") || key.contains("transmission") -> "Transmissão"
        key.contains("tableau") || key == "tdb" || key.contains("instrument") -> "Painel e instrumentos"
        key.startsWith("bcm") || key.startsWith("uch") || key.startsWith("usm") || key.contains("carrosserie") -> "Carroceria e conforto"
        key.contains("parking") || key == "avm" || key.contains("stationnement") -> "Estacionamento"
        key.contains("audio") || key.contains("navigation") || key.contains("multimedia") -> "Multimídia"
        key.contains("hvac") || key.contains("climat") -> "Climatização"
        key.startsWith("adas") || key == "acc" || key == "fcam" -> "Assistência à condução"
        key.contains("hev") || key.contains("batterie") || key.contains("evc") -> "Energia e híbridos"
        else -> group
    }
}

private val referenceGroups = listOf(
    "Injection" to "Injeção eletrônica",
    "BCM" to "Central de carroceria (BCM/UCH)",
    "ABS" to "ABS/ESP",
    "Airbag" to "Airbag (SRS)",
    "Direction assistée" to "Direção assistida",
    "BVA" to "Controle da transmissão",
    "Tableau de bord" to "Painel de instrumentos",
    "HVAC" to "Controle da climatização",
    "Audio" to "Multimídia",
    "Aide au parking" to "Assistência de estacionamento",
    "Gateway" to "Gateway CAN",
    "ADAS" to "Assistência à condução",
    "(HEV)" to "Gerenciamento de bateria"
)

internal fun includeUnavailableModules(modules: List<CatalogModule>): List<CatalogModule> {
    val categories = modules.map(CatalogModule::category).toSet()
    return modules + referenceGroups.mapNotNull { (group, title) ->
        if (ecuCategory(group) in categories) null
        else CatalogModule("missing:$group", title, group, "", "", false, false)
    }
}

internal fun catalogCanTarget(module: CatalogModule, metadata: JsonObject): DdtCanTarget? {
    if (!metadata.identText("protocol").equals("CAN", true) ||
        !metadata.identText("funcaddr").equals(module.address, true)) return null
    // Some CAN definitions in the archive retain the legacy 10400 default.
    val rate = metadata.identText("baudrate")
    if (rate != null && rate !in setOf("500000", "10400")) return null
    return DdtCanTarget.from(DdtEntry(module.filename, "", protocol = "CAN",
        tx = metadata.identText("send_id"), rx = metadata.identText("recv_id")))
        ?.takeUnless { it.tx == "000" || it.rx == "000" }
}