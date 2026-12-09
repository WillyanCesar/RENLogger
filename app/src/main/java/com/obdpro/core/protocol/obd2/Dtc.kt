package com.obdpro.core.protocol.obd2

enum class DtcKind(val label: String) {
    STORED("Confirmado"),
    PENDING("Pendente"),
    PERMANENT("Permanente"),
    MODULE("M�dulo"),
}

data class Dtc(
    val code: String,
    val kind: DtcKind,
    val ecuId: Int? = null,
    /** Byte de status UDS (0x19) ou KWP, se dispon�vel. */
    val status: Int? = null,
    /** Byte de tipo de falha UDS (3� byte do DTC). */
    val failureType: Int? = null,
    var description: String? = null,
) {
    val fullCode: String get() = failureType?.let { "%s-%02X".format(code, it) } ?: code

    val statusText: String?
        get() = status?.let { s ->
            buildList {
                if (s and 0x01 != 0) add("falha ativa")
                if (s and 0x04 != 0) add("pendente")
                if (s and 0x08 != 0) add("confirmado")
                if (s and 0x80 != 0) add("MIL solicitada")
                if (s and 0x10 != 0 && s and 0x20 == 0) add("teste incompleto desde limpeza")
            }.joinToString(", ").ifEmpty { "inativo/hist�rico" }
        }
}

object DtcDecoder {
    private val LETTERS = charArrayOf('P', 'C', 'B', 'U')

    /** Converte os 2 bytes SAE J2012 em "P0123". */
    fun decode(a: Int, b: Int): String {
        val letter = LETTERS[(a shr 6) and 0x03]
        val d1 = (a shr 4) and 0x03
        val d2 = a and 0x0F
        return "%c%d%X%02X".format(letter, d1, d2, b)
    }

    /** Converte "P0123" de volta para os 2 bytes. */
    fun encode(code: String): Pair<Int, Int> {
        require(code.length == 5) { "DTC inv�lido: $code" }
        val letter = LETTERS.indexOf(code[0].uppercaseChar())
        require(letter >= 0) { "DTC inv�lido: $code" }
        val a = (letter shl 6) or (code[1].digitToInt() shl 4) or code[2].digitToInt(16)
        val b = code.substring(3).toInt(16)
        return a to b
    }

    /**
     * Resposta dos modos 03/07/0A: `[SID+0x40] [qtd (somente CAN)] [A B] [A B] ...`.
     * Em CAN o 2� byte � a contagem; em K-Line n�o h� contagem.
     */
    fun parseObdResponse(data: ByteArray, kind: DtcKind, ecuId: Int?, hasCount: Boolean = true): List<Dtc> {
        if (data.isEmpty()) return emptyList()
        var i = 1
        if (hasCount && data.size % 2 == 0) i = 2
        val out = mutableListOf<Dtc>()
        while (i + 1 < data.size) {
            val a = data[i].toInt() and 0xFF
            val b = data[i + 1].toInt() and 0xFF
            if (a != 0 || b != 0) out += Dtc(decode(a, b), kind, ecuId)
            i += 2
        }
        return out
    }
}

/** Base de descri��es de DTC (carregada de JSON pelo app). */
class DtcDatabase(private val generic: Map<String, String>, private val manufacturer: Map<String, String> = emptyMap()) {
    fun describe(code: String): String? = manufacturer[code] ?: generic[code] ?: fallback(code)

    private fun fallback(code: String): String? {
        if (code.length < 2) return null
        val system = when (code[0]) {
            'P' -> "Trem de for�a"; 'C' -> "Chassi"; 'B' -> "Carroceria"; 'U' -> "Rede/comunica��o"; else -> return null
        }
        val type = if (code[1] == '0' || code[1] == '2') "gen�rico" else "espec�fico do fabricante"
        return "$system - c�digo $type (sem descri��o na base)"
    }

    val size: Int get() = generic.size + manufacturer.size
}
