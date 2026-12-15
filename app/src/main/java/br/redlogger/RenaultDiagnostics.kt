package br.redlogger

import kotlinx.serialization.json.*
import java.time.Instant

internal class RenaultModule(val module: CatalogModule, val target: DdtCanTarget, root: JsonObject,
    val definitionSha256: String? = null) {
    val reader = DdtReader(root)
    val configurations by lazy {
        when {
            module.category == "10_Painel_HUD_e_Comandos_Volante" -> reader.displayConfigurations()
            module.group in setOf("BCM", "UCH", "UCH2") -> reader.displayConfigurations(body = true)
            else -> emptyList()
        }
    }
    private val requests = when (val requests = root["requests"]) {
        is JsonArray -> requests.toList()
        is JsonObject -> requests.values.toList()
        else -> emptyList()
    }.mapNotNull { it as? JsonObject }
    val displayTests by lazy { ddtDisplayTests(module, requests) }
    val faults = requests.firstNotNullOfOrNull { faultRead(it.identText("sentbytes").orEmpty().uppercase().replace(" ", "")) }
    val canClearFaults = faults?.requestHex?.startsWith("1902") == true && requests.any(::declaresDdtFaultClear)
    val faultDetails = requests.mapNotNull(::faultDetailTemplate).distinctBy { it.subFunction to it.record }
    val names = (root["devices"] as? JsonArray).orEmpty().mapNotNull {
        val device = it as? JsonObject ?: return@mapNotNull null
        val code = device.identText("dtc")?.toIntOrNull() ?: return@mapNotNull null
        code to (device.identText("name") ?: return@mapNotNull null)
    }.toMap()
}

internal fun faultRead(command: String): DdtRead? {
    val prefix = when {
        command.matches(Regex("1902[0-9A-F]{2}")) && !command.endsWith("00") -> listOf(0x59, 2)
        command == "17FF00" -> listOf(0x57)
        else -> return null
    }
    return DdtRead("Falhas", command, prefix, prefix.size + 1, JsonObject(emptyMap()))
}

internal fun decodeModuleFaults(request: DdtRead, raw: String, names: Map<Int, String>): List<String> {
    return moduleFaultRecords(request, raw, names).map { it.label }
}

internal data class ModuleFaultRecord(val code: String, val label: String)

internal fun moduleFaultRecords(request: DdtRead, raw: String, names: Map<Int, String>): List<ModuleFaultRecord> {
    require(faultRead(request.requestHex) == request)
    val data = payload(raw, request.prefix) ?: error("Resposta de falhas incompatível")
    val uds = request.requestHex.startsWith("19")
    val width = if (uds) 4 else 3
    require(data.isNotEmpty() && (data.size - 1) % width == 0 &&
        (uds || data[0] == (data.size - 1) / width)) { "Lista de falhas incompleta" }
    val flags = listOf("presente", "falhou neste ciclo", "pendente", "confirmada",
        "teste incompleto desde a limpeza", "falhou desde a limpeza", "teste incompleto neste ciclo", "indicador solicitado")
    return data.drop(1).chunked(width).map { record ->
        val name = names[record[0] * 256 + record[1]]
        val code = record.dropLast(1).joinToString("") { hex(it) }
        val status = record.last()
        val labels = if (uds) flags.filterIndexed { i, _ -> status and data[0] and (1 shl i) != 0 } else emptyList()
        ModuleFaultRecord(code, (listOfNotNull("DTC $code", name, "status 0x${hex(status)}") + labels).joinToString(" · "))
    }
}

internal data class Watch(val ecu: RenaultModule, val read: DdtRead, val field: String) {
    val id = "${ecu.module.filename}|${read.requestHex}|${read.name}|$field"
    val source = "DDT ${ecu.target.tx}/${ecu.target.rx} ${ecu.module.name}"
}

internal data class LiveValue(val value: String?, val unit: String, val quality: String,
    val raw: String, val utc: Instant = Instant.now()) {
    fun csv(watch: Watch, elapsed: Long, phase: String) = listOf(utc.toString(), elapsed.toString(),
        watch.source, watch.id, value.orEmpty(), unit, quality, phase, "", raw).joinToString(",") { csvField(it) }
}

internal fun watchGroups(watches: List<Watch>) = watches.groupBy {
    it.ecu.target to it.read.requestHex
}.values.toList()

internal suspend fun pollGroup(group: List<Watch>, exchange: suspend (DdtCanTarget, DdtRead) -> String): Map<String, LiveValue> {
    val first = group.first()
    val raw = try {
        exchange(first.ecu.target, first.read)
    } catch (failure: IllegalStateException) {
        if (failure !is DdtNoResponse && failure !is DdtResponseMismatch) throw failure
        val raw = (failure as? DdtResponseMismatch)?.raw.orEmpty()
        return group.associate { it.id to LiveValue(null, "", failure.message.orEmpty(), raw) }
    }
    val now = Instant.now()
    return group.groupBy { it.ecu to it.read }.flatMap { (pair, watches) ->
        val decoded = try {
            pair.first.reader.decode(pair.second, raw).associateBy { it.name }
        } catch (_: IllegalArgumentException) { emptyMap() }
        watches.map { watch ->
            val reading = decoded[watch.field]
            watch.id to LiveValue(reading?.value, reading?.unit.orEmpty(),
                if (reading?.value == null) "indisponível" else "ok", raw, now)
        }
    }.toMap()
}
