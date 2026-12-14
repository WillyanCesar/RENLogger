package br.redlogger

import kotlinx.serialization.json.JsonObject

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
    "GATEWAY" to "Gateway CAN",
    "ADAS" to "Assistência à condução",
    "LBC (HEV)" to "Gerenciamento de bateria"
)

internal fun includeUnavailableModules(modules: List<CatalogModule>): List<CatalogModule> {
    val categories = modules.map(CatalogModule::category).toSet()
    return modules + referenceGroups.mapNotNull { (group, title) ->
        if (ecuCategory(group) in categories) null
        else CatalogModule("missing:$group", title, group, "", "", false, false)
    }
}

internal fun catalogCanTarget(module: CatalogModule, metadata: JsonObject,
    protocol: ElmProtocol = ElmProtocol.CAN_11_500): DdtCanTarget? {
    if (!metadata.identText("protocol").equals("CAN", true) ||
        !metadata.identText("funcaddr").equals(module.address, true)) return null
    // Some CAN definitions in the archive retain the legacy 10400 default.
    val rate = metadata.identText("baudrate")
    if (rate != protocol.baudRate &&
        !(protocol.baudRate == "500000" && rate in setOf(null, "10400"))) return null
    return DdtCanTarget.from(DdtEntry(module.filename, "", protocol = "CAN",
        tx = metadata.identText("send_id"), rx = metadata.identText("recv_id")))
        ?.takeIf { it.tx.length == protocol.canIdLength && it.tx.any { ch -> ch != '0' } &&
            it.rx.any { ch -> ch != '0' } }
}
