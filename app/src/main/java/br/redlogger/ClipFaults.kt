package br.redlogger

import java.util.Locale

internal fun clipFaultRequest(standard: String): DdtRead? = when (standard.uppercase(Locale.ROOT)) {
    "STD_A" -> faultRead("17FF00")
    "STD_B", "UDS" -> faultRead("1902AF")
    else -> null
}

internal data class ClipFaultLabel(val code: String, val label: String)

internal fun clipFaultLabels(parameters: List<ClipParameter>, entries: Map<String, String>): Map<String, ClipFaultLabel> =
    parameters.asSequence().filter { it.code.startsWith("DF") && it.reference.isNotBlank() }
        .mapNotNull { parameter ->
            val xml = entries[parameter.reference] ?: return@mapNotNull null
            val document = runCatching { xml.byteInputStream().use { parseClipXml(it, 512 * 1024) } }.getOrNull()
                ?: return@mapNotNull null
            val number = document.attr("codeDTC").toIntOrNull()?.takeIf { it in 0..0xFFFFFF } ?: return@mapNotNull null
            val code = number.toString(16).uppercase(Locale.ROOT).padStart(if (number > 0xFFFF) 6 else 4, '0')
            code to ClipFaultLabel(parameter.code, parameter.name)
        }.groupBy({ it.first }, { it.second })
        .mapNotNull { (code, labels) -> labels.distinct().singleOrNull()?.let { code to it } }.toMap()

internal data class ClipFault(val dtc: String, val description: ClipFaultLabel?, val status: String)

internal fun decodeClipFaults(request: DdtRead, response: String,
    labels: Map<String, ClipFaultLabel>): List<ClipFault> =
    moduleFaultRecords(request, response, emptyMap()).map { record ->
        val label = labels[record.code] ?: if (record.code.length == 6) labels[record.code.take(4)] else null
        ClipFault(record.code, label, record.label)
    }

internal suspend fun readClipFaults(route: ClipLiveRoute, read: suspend (DdtCanTarget, DdtRead) -> String): String {
    val request = requireNotNull(clipFaultRequest(route.selected.standard)) { "Padrão de falhas CLIP não suportado" }
    confirmClipEcu(route, read)
    return read(route.target, request)
}
