package br.redlogger

import kotlinx.coroutines.CancellationException
import java.util.Locale

internal data class DdtCanTarget(val tx: String, val rx: String) {
    init {
        require(validId(tx) && validId(rx) && tx.length == rx.length && tx != rx &&
            tx !in setOf("7DF", "18DB33F1")) { "Endereçamento físico CAN inválido" }
    }

    companion object {
        fun from(entry: DdtEntry?): DdtCanTarget? {
            if (entry?.protocol?.equals("CAN", true) != true) return null
            val tx = entry.tx?.trim()?.uppercase(Locale.ROOT) ?: return null
            val rx = entry.rx?.trim()?.uppercase(Locale.ROOT) ?: return null
            return runCatching { DdtCanTarget(tx, rx) }.getOrNull()
        }
    }
}

private fun validId(value: String) = value.matches(Regex("[0-7][0-9A-F]{2}|[01][0-9A-F]{7}"))

internal class DdtTransportFailure(message: String) : IllegalStateException(message)
internal class DdtNoResponse : IllegalStateException("Nenhuma resposta da ECU")
internal class DdtResponseMismatch(message: String, val raw: String = "") : IllegalStateException(message)

internal suspend fun readDdtResponse(link: ElmLink, target: DdtCanTarget, request: DdtRead,
    defaultAddressConfigured: Boolean = false, retryNoData: Boolean = false,
    restore: ElmProtocol = ElmProtocol.CAN_11_500): String {
    val detailPrefix = faultDetailPrefix(request.requestHex)
    val identificationSession = request.requestHex in scanSessionCommands &&
        request.prefix == listOf(0x50, request.requestHex.takeLast(2).toInt(16))
    require(identificationSession || faultRead(request.requestHex) == request ||
        (detailPrefix != null && detailPrefix == request.prefix) ||
        request.requestHex.matches(Regex("(21[0-9A-F]{2}|22[0-9A-F]{4})"))) {
        "A requisição não pertence ao conjunto de leituras DDT"
    }
    val response = exchangeDdtCommand(link, target, request.requestHex, restore, defaultAddressConfigured, retryNoData)
    return validatedDdtReply(response, request.requestHex, request.prefix)
}

internal suspend fun clearDdtFaultResponse(link: ElmLink, target: DdtCanTarget, restore: ElmProtocol): String {
    val command = "14FFFFFF"
    val response = exchangeDdtCommand(link, target, command, restore)
    val reply = validatedDdtReply(response, command, listOf(0x54))
    require(reply == "54") { "Confirmação de limpeza em formato inesperado" }
    return reply
}

internal suspend fun writeDdtConfiguration(link: ElmLink, target: DdtCanTarget, restore: ElmProtocol,
    config: DdtConfiguration, value: String) {
    require(config.read.requestHex.matches(Regex("22[0-9A-F]{4}")) && config.byteCount in 1..5 &&
        value.length == config.byteCount * 2 && value.all { it in "0123456789ABCDEF" })
    val command = "2E${config.did}$value"
    val prefix = listOf(0x6E) + config.read.prefix.drop(1)
    val response = exchangeDdtCommand(link, target, command, restore)
    require(validatedDdtReply(response, command, prefix) == prefix.joinToString("", transform = ::hex)) {
        "Confirmação de gravação em formato inesperado"
    }
}

internal suspend fun exchangeDdtDisplayTest(link: ElmLink, target: DdtCanTarget, restore: ElmProtocol,
    test: DdtDisplayTest, start: Boolean) {
    val command = if (start) test.start else test.stop
    val expected = if (start) test.startReply else test.stopReply
    val prefix = expected.chunked(2).map { it.toInt(16) }
    val response = exchangeDdtCommand(link, target, command, restore)
    require(validatedDdtReply(response, command, prefix) == expected) {
        "Resposta do teste de tela em formato inesperado"
    }
}

internal suspend fun exchangeMaintenance(link: ElmLink, target: DdtCanTarget, protocol: ElmProtocol,
    operation: MaintenanceReset, command: String): String {
    require(command in setOf("1003", "1001", operation.command))
    val prefix = when (command) {
        "1003" -> listOf(0x50, 3)
        "1001" -> listOf(0x50, 1)
        else -> operation.reply.take(8).chunked(2).map { it.toInt(16) }
    }
    return validatedDdtReply(exchangeDdtCommand(link, target, command, protocol), command, prefix)
}

private suspend fun exchangeDdtCommand(link: ElmLink, target: DdtCanTarget, command: String,
    restore: ElmProtocol, defaultAddressConfigured: Boolean = false, retryNoData: Boolean = false): String {
    suspend fun adapter(command: String) {
        if (!link.exchange(command).trim().equals("OK", true)) {
            throw DdtTransportFailure("O adaptador recusou $command")
        }
    }
    var response = ""
    var cancelled = false
    val configure = !defaultAddressConfigured || target != injectionCanTarget
    try {
        if (configure) {
            adapter("ATSH${target.tx}")
            adapter("ATCRA${target.rx}")
        }
        response = link.exchange(command)
        if (retryNoData && response.trim().equals("NO DATA", ignoreCase = true)) {
            response = link.exchange(command)
        }
    } catch (error: CancellationException) {
        // ClassicLink fecha o socket quando uma troca é cancelada.
        cancelled = true
        throw error
    } finally {
        if (!cancelled && configure) {
            restore.addressing.takeLast(2).forEach { adapter(it) }
        }
    }
    return response
}

private fun validatedDdtReply(response: String, command: String, prefix: List<Int>): String {
    if (response.trim().equals("NO DATA", ignoreCase = true)) throw DdtNoResponse()
    val bytes = payload(response, prefix) ?: run {
        val negative = payload(response, listOf(0x7F, command.take(2).toInt(16)))
        val reason = negative?.singleOrNull()?.let { code ->
            when (code) {
                0x21 -> "ECU ocupada"
                0x22 -> "Condições de leitura não atendidas"
                0x31 -> "Identificador indisponível nesta ECU"
                0x33 -> "Leitura protegida pela ECU"
                0x78 -> "ECU ainda processando a solicitação"
                0x7E, 0x7F -> "Leitura indisponível na sessão atual"
                else -> "Resposta negativa da ECU"
            } + " (0x${hex(code)})"
        }
        throw DdtResponseMismatch(reason ?: "Resposta DDT ausente ou incompatível · ${response.trim().take(120)}", response)
    }
    return (prefix + bytes).joinToString("") { hex(it) }
}

