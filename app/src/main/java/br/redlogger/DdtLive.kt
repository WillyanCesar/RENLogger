package br.redlogger

import kotlinx.coroutines.CancellationException
import java.util.Locale

internal data class DdtCanTarget(val tx: String, val rx: String) {
    init {
        require(validId(tx) && validId(rx) && tx != rx && tx != "7DF") { "Endereçamento físico CAN inválido" }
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

private fun validId(value: String) = value.matches(Regex("[0-7][0-9A-F]{2}"))

internal class DdtTransportFailure(message: String) : IllegalStateException(message)
internal class DdtNoResponse : IllegalStateException("Nenhuma resposta da ECU")
internal class DdtResponseMismatch(message: String) : IllegalStateException(message)

internal suspend fun readDdtResponse(link: ElmLink, target: DdtCanTarget, request: DdtRead): String {
    require(faultRead(request.requestHex) == request || request.requestHex.matches(Regex("(21[0-9A-F]{2}|22[0-9A-F]{4})"))) {
        "A requisição não pertence ao conjunto de leituras DDT"
    }
    suspend fun adapter(command: String) {
        if (!link.exchange(command).trim().equals("OK", true)) {
            throw DdtTransportFailure("O adaptador recusou $command")
        }
    }
    var response = ""
    var cancelled = false
    try {
        adapter("ATSH${target.tx}")
        adapter("ATCRA${target.rx}")
        response = link.exchange(request.requestHex)
    } catch (error: CancellationException) {
        // ClassicLink fecha o socket quando uma troca é cancelada.
        cancelled = true
        throw error
    } finally {
        if (!cancelled) {
            adapter("ATSH7E0")
            adapter("ATCRA7E8")
        }
    }
    if (response.trim().equals("NO DATA", ignoreCase = true)) throw DdtNoResponse()
    val bytes = payload(response, request.prefix)
        ?: throw DdtResponseMismatch("Resposta DDT ausente ou incompatível · ${response.trim().take(120)}")
    return (request.prefix + bytes).joinToString("") { hex(it) }
}

