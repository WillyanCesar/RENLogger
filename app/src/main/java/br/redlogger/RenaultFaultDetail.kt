package br.redlogger

import kotlinx.serialization.json.JsonObject
import java.util.Locale

internal data class FaultDetailTemplate(
    val name: String,
    val subFunction: Int,
    val record: Int,
    val fields: JsonObject,
    val minimum: Int
) {
    fun request(code: String): DdtRead {
        require(code.matches(Regex("[0-9A-F]{6}")))
        val command = "19${hex(subFunction)}$code${hex(record)}"
        return DdtRead(name, command, faultDetailPrefix(command)!!, minimum, fields)
    }
}

internal fun faultDetailTemplate(node: JsonObject): FaultDetailTemplate? {
    // The catalog must explicitly declare the three-byte DTC input at byte 3.
    val command = node.identText("sentbytes")?.filterNot(Char::isWhitespace)?.uppercase(Locale.ROOT) ?: return null
    if (!command.matches(Regex("19(04|06)000000[0-9A-F]{2}"))) return null
    val sent = node["sendbyte_dataitems"] as? JsonObject ?: return null
    val dtc = sent["DTCMaskRecord"] as? JsonObject ?: return null
    if (sent.size != 1 || dtc.identText("firstbyte") != "3" ||
        dtc.identText("bitoffset") !in setOf(null, "0")) return null
    val subFunction = command.substring(2, 4).toInt(16)
    val record = command.takeLast(2).toInt(16)
    // An aggregate extended-data reply has no single layout for its fields.
    if (subFunction == 6 && record == 0xFF) return null
    val fields = (node["receivebyte_dataitems"] as? JsonObject).orEmpty()
        .filterValues { (it as? JsonObject)?.identText("firstbyte")?.toIntOrNull()?.let { byte -> byte >= 8 } == true }
    return FaultDetailTemplate(node.identText("name") ?: "Dados da falha", subFunction, record,
        JsonObject(fields), maxOf(if (subFunction == 4) 8 else 7, node.identText("minbytes")?.toIntOrNull() ?: 0))
}

internal fun faultDetailPrefix(command: String): List<Int>? =
    command.takeIf { it.matches(Regex("19(04|06)[0-9A-F]{8}")) }?.let {
        listOf(0x59) + it.substring(2, 10).chunked(2).map { byte -> byte.toInt(16) }
    }

internal fun decodeFaultDetail(reader: DdtReader, request: DdtRead, raw: String): List<String> {
    val data = requireNotNull(payload(raw, request.prefix)) { "Resposta de detalhe incompatível" }
    require(request.prefix.size + data.size >= request.minimum) { "Resposta de detalhe incompleta" }
    val sub = request.prefix[1]
    val record = request.requestHex.takeLast(2).toInt(16)
    require(record == 0xFF || data[1] == record) { "Número de registro diferente do solicitado" }
    val result = mutableListOf("Status do DTC · 0x${hex(data[0])}", "Registro · 0x${hex(data[1])}")
    if (sub == 4) {
        val count = data[2]
        require(count == 0 || data.size >= 5) { "Identificador do quadro congelado incompleto" }
        result += "Identificadores no primeiro registro · $count"
        if (count > 0) result += "Primeiro identificador · ${hex(data[3])}${hex(data[4])}"
        result += "Resposta do quadro congelado · $raw"
    } else {
        result += reader.decode(request, raw).mapNotNull { field ->
            field.value?.let { "${field.name} · $it ${field.unit}".trimEnd() }
        }
        result += "Resposta dos dados estendidos · $raw"
    }
    return result
}
