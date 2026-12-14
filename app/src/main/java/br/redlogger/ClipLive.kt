package br.redlogger

import java.util.Locale
import kotlinx.serialization.json.JsonObject
import org.w3c.dom.Element

internal data class ClipIdByte(val rank: Int, val mask: Int, val value: Int)
internal data class ClipIdFrame(val command: String, val prefix: List<Int>, val bytes: List<ClipIdByte>) {
    fun matches(reply: String): Boolean {
        val data = payload(reply, prefix) ?: return false
        // PyRen ranks are zero-based after removing the service and any leading DID byte.
        val ranked = listOf(prefix.last()) + data
        return bytes.isNotEmpty() && bytes.all {
            ranked.getOrNull(it.rank)?.and(it.mask) == it.value
        }
    }

    fun read() = DdtRead("Identificação CLIP", command, prefix, prefix.size, JsonObject(emptyMap()))
}

internal fun clipReadPrefix(command: String): List<Int>? {
    if (!command.matches(Regex("21[0-9A-F]{2}|22[0-9A-F]{4}"))) return null
    val service = if (command.startsWith("21")) 0x61 else 0x62
    return listOf(service) + command.drop(2).chunked(2).map { it.toInt(16) }
}

internal fun parseClipIdentification(info: Element): List<ClipIdFrame> {
    val groups = info.elements("Ids")
    if (groups.size !in 1..16) return emptyList()
    val signatures = mutableListOf<ClipIdFrame>()
    for (group in groups) {
        val frame = group.elements("IdFrame").singleOrNull() ?: return emptyList()
        val command = frame.attr("request").filterNot(Char::isWhitespace).uppercase(Locale.ROOT)
        val prefix = clipReadPrefix(command) ?: return emptyList()
        val declared = frame.attr("response").filterNot(Char::isWhitespace).uppercase(Locale.ROOT)
        if (!declared.matches(Regex("[0-9A-F]{2,6}")) || declared.length % 2 != 0 ||
            !prefix.joinToString("", transform = ::hex).startsWith(declared)) return emptyList()
        val records = group.elements("IdByte")
        if (records.size !in 1..128) return emptyList()
        val bytes = mutableListOf<ClipIdByte>()
        for (record in records) {
            val rank = record.attr("rank").toIntOrNull()?.takeIf { it in 0..4095 } ?: return emptyList()
            val mask = record.attr("mask").toIntOrNull(16)?.takeIf { it in 1..255 } ?: return emptyList()
            val value = record.attr("value").toIntOrNull(16)?.takeIf { it in 0..255 && (it and mask) == it } ?: return emptyList()
            bytes += ClipIdByte(rank, mask, value)
        }
        signatures += ClipIdFrame(command, prefix, bytes)
    }
    // Rank zero is a byte echoed from the request and cannot identify the actual ECU.
    return signatures.takeIf { frames -> frames.any { frame -> frame.bytes.any { it.rank > 0 } } }.orEmpty()
}

internal data class ClipLiveRoute(val target: DdtCanTarget, val selected: ClipModule, val candidates: List<ClipModule>)

internal fun clipLiveRoute(vehicle: ClipVehicle, module: ClipModule, protocol: ElmProtocol): ClipLiveRoute {
    require(module in vehicle.modules && module.bus == "CAN" && module.pins == "6/14" &&
        protocol.canIdLength > 0 && protocol.baudRate in module.baudRates) {
        "O módulo CLIP exige CAN nos pinos 6/14 e velocidade compatível com o scanner"
    }
    val target = DdtCanTarget(module.tx, module.rx)
    require(target.tx.length == protocol.canIdLength && target.tx.any { it != '0' } && target.rx.any { it != '0' }) {
        "Endereço CLIP incompatível com o scanner"
    }
    val candidates = vehicle.modules.filter {
        it.bus == "CAN" && it.pins == module.pins && protocol.baudRate in it.baudRates &&
            it.tx == module.tx && (it.rx.isBlank() || it.rx == module.rx)
    }.distinct()
    require(candidates.size in 1..32 && candidates.all { it.rx == module.rx && it.identification.isNotEmpty() }) {
        "O catálogo não contém assinaturas completas para distinguir este módulo"
    }
    return ClipLiveRoute(target, module, candidates)
}

internal suspend fun readClipLive(route: ClipLiveRoute, formula: ClipFormula,
    read: suspend (DdtCanTarget, DdtRead) -> String): Map<String, String> {
    require(formula.commands.size in 1..32) { "Quantidade de leituras CLIP fora dos limites" }
    val replies = confirmClipEcu(route, read).toMutableMap()
    for (command in formula.commands) {
        if (command !in replies) {
            val prefix = requireNotNull(clipReadPrefix(command)) { "Leitura CLIP não suportada" }
            replies[command] = read(route.target, DdtRead("Leitura CLIP", command, prefix,
                prefix.size, JsonObject(emptyMap())))
        }
    }
    return replies.filterKeys { it in formula.commands }
}

internal suspend fun confirmClipEcu(route: ClipLiveRoute,
    read: suspend (DdtCanTarget, DdtRead) -> String): Map<String, String> {
    val checks = route.candidates.flatMap(ClipModule::identification).distinctBy(ClipIdFrame::command)
    require(checks.size in 1..16) { "Quantidade de leituras de identificação CLIP fora dos limites" }
    val replies = linkedMapOf<String, String>()
    for (frame in checks) replies[frame.command] = read(route.target, frame.read())
    val matches = route.candidates.filter { candidate ->
        candidate.identification.all { it.matches(replies.getValue(it.command)) }
    }
    check(matches.singleOrNull() == route.selected) {
        if (matches.size > 1) "Mais de uma definição CLIP corresponde à ECU"
        else "A ECU não corresponde à definição CLIP selecionada"
    }
    return replies
}
