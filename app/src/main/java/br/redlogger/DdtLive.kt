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
    require(faultRead(request.requestHex) == request ||
        (detailPrefix != null && detailPrefix == request.prefix) ||
        request.requestHex.matches(Regex("(21[0-9A-F]{2}|22[0-9A-F]{4})"))) {
        "A requisição não pertence ao conjunto de leituras DDT"
    }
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
        response = link.exchange(request.requestHex)
        if (retryNoData && response.trim().equals("NO DATA", ignoreCase = true)) {
            response = link.exchange(request.requestHex)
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
    if (response.trim().equals("NO DATA", ignoreCase = true)) throw DdtNoResponse()
    val bytes = payload(response, request.prefix) ?: run {
        val negative = payload(response, listOf(0x7F, request.requestHex.take(2).toInt(16)))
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
    return (request.prefix + bytes).joinToString("") { hex(it) }
}

