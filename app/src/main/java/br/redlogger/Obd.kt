package br.redlogger

import com.obdpro.core.protocol.obd2.DtcDecoder
import com.obdpro.core.protocol.obd2.PidRegistry
import java.time.Instant
import java.util.Locale

internal fun hex(value: Int) = "%02X".format(Locale.ROOT, value)

internal data class Signal(val pid: Int, val name: String) {
    val definition get() = checkNotNull(PidRegistry[pid])
}

internal val signals = listOf(
    Signal(0x0C, "Rotação"), Signal(0x14, "Sonda pré"), Signal(0x15, "Sonda pós"),
    Signal(0x06, "STFT B1"), Signal(0x07, "LTFT B1"), Signal(0x05, "Arrefecimento"),
    Signal(0x0B, "MAP"), Signal(0x0D, "Velocidade"), Signal(0x52, "Etanol")
)

internal data class Sample(
    val signal: Signal, val utc: Instant, val elapsedMs: Long,
    val value: Double?, val quality: String, val raw: String
)

internal interface ElmLink : AutoCloseable {
    suspend fun exchange(command: String): String
}

internal fun elmReply(command: String, raw: String): String {
    val lines = raw.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    return lines.dropWhile { it.filterNot(Char::isWhitespace).equals(command, ignoreCase = true) }
        .joinToString("\n")
}

internal class Obd(private val link: ElmLink) {
    suspend fun setup(): String {
        val reset = elmReply("ATZ", link.exchange("ATZ"))
        check(reset.isNotBlank()) { "Adaptador sem identificação" }
        for (command in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP6", "ATCAF1", "ATSH7E0", "ATCRA7E8")) {
            val response = elmReply(command, link.exchange(command))
            check(response.equals("OK", ignoreCase = true)) {
                val details = response.replace("\n", " / ").take(120).ifEmpty { "resposta vazia" }
                "Adaptador recusou $command ($details)"
            }
        }
        return elmReply("ATI", link.exchange("ATI")).ifBlank { reset }
    }

    suspend fun discover(): Set<Int> {
        val supported = mutableSetOf<Int>()
        for (base in listOf(0, 32, 64)) {
            val mask = payload(link.exchange("01" + hex(base)), listOf(0x41, base))
            check(mask?.size == 4) { "Máscara OBD2 indisponível para PID ${hex(base)}" }
            for (offset in 0..31) {
                if (mask[offset / 8] and (0x80 shr (offset % 8)) != 0) supported.add(base + offset + 1)
            }
            if (base + 32 !in supported) break
        }
        return supported
    }

    suspend fun sample(signal: Signal, elapsed: () -> Long): Sample {
        val raw = link.exchange("01" + hex(signal.pid))
        val utc = Instant.now()
        val elapsedMs = elapsed()
        val data = payload(raw, listOf(0x41, signal.pid))
        val value = if (data?.size == signal.definition.bytes) {
            signal.definition.decode(data.map(Int::toByte).toByteArray())
        } else null
        return Sample(signal, utc, elapsedMs, value, if (value == null) "sem_resposta_valida" else "ok", raw)
    }

    suspend fun faults(): Pair<List<String>, String> {
        val raw = link.exchange("03")
        return decodeFaults(raw) to raw
    }
}

internal fun decodeFaults(raw: String): List<String> {
    val data = payload(raw, listOf(0x43)) ?: error("Resposta inválida ao modo 03")
    check(data.isNotEmpty() && data.size == 1 + 2 * data[0]) { "Lista de DTCs incompleta" }
    return data.drop(1).chunked(2).map { DtcDecoder.decode(it[0], it[1]) }
}

internal fun payload(raw: String, prefix: List<Int>): List<Int>? {
    val lines = raw.lineSequence().map { it.filterNot(Char::isWhitespace) }
        .filter { it.isNotEmpty() && !it.startsWith("SEARCHING", ignoreCase = true) }.toList()
    if (lines.isEmpty()) return null
    val hexText = if (lines.size == 1) {
        lines.single()
    } else {
        val length = lines.first().takeIf { it.length == 3 }?.toIntOrNull(16) ?: return null
        val chunks = lines.drop(1).mapIndexed { i, line ->
            val tag = (i % 16).toString(16) + ":"
            if (!line.startsWith(tag, ignoreCase = true)) return null
            line.substringAfter(':')
        }
        chunks.joinToString("").takeIf { it.length == length * 2 } ?: return null
    }
    if (hexText.length % 2 != 0 || !hexText.matches(Regex("[0-9A-Fa-f]+"))) return null
    val bytes = hexText.chunked(2).map { it.toInt(16) }
    return if (bytes.take(prefix.size) == prefix) bytes.drop(prefix.size) else null
}

internal class Simulator : ElmLink {
    private var tick = 0
    override suspend fun exchange(command: String): String {
        kotlinx.coroutines.delay(40)
        return when (command) {
            "ATZ", "ATI" -> "ELM virtual"
            "0100" -> "41000E381801"
            "0120" -> "412000000001"
            "0140" -> "414000004000"
            "0105" -> "410580"
            "0106" -> "4106${hex(128 + tick % 12)}"
            "0107" -> "410780"
            "010B" -> "410B27"
            "010C" -> "410C${"%04X".format(Locale.ROOT, 3400 + (tick++ % 24) * 80)}"
            "010D" -> "410D00"
            "0114" -> "4114${hex(20 + tick * 71 % 141)}FF"
            "0115" -> "4115${hex(78 + tick * 7 % 25)}FF"
            "0152" -> "415280"
            "03" -> "43010420"
            "020200" -> "4202000420"
            "020000" -> "42000008000000"
            "020500" -> "42050078"
            else -> if (command.startsWith("AT")) "OK" else "NO DATA"
        }
    }
    override fun close() = Unit
}

internal fun csvField(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
