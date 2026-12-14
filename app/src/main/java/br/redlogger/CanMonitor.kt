package br.redlogger

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.Locale

internal data class CanFrame(val elapsedMs: Long, val id: String, val data: String)

internal data class CanCapture(
    val started: Instant,
    val protocol: ElmProtocol,
    val frames: List<CanFrame> = emptyList(),
    val droppedLines: Int = 0,
    val status: String = "Preparando captura"
)

internal fun validCanMonitorId(id: String, idLength: Int): Boolean {
    if (id.length != idLength || !id.matches(Regex("[0-9A-F]+"))) return false
    return when (idLength) {
        3 -> id.toInt(16) <= 0x7FF
        8 -> id.toLong(16) <= 0x1FFFFFFF
        else -> false
    }
}

internal fun parseCanMonitorFrame(line: String, idLength: Int, elapsedMs: Long): CanFrame? {
    val compact = line.filterNot(Char::isWhitespace).uppercase(Locale.ROOT)
    if (idLength !in listOf(3, 8) || compact.length <= idLength || elapsedMs < 0) return null
    val id = compact.take(idLength)
    if (!validCanMonitorId(id, idLength)) return null
    val length = compact[idLength].digitToIntOrNull(16)?.takeIf { it <= 8 } ?: return null
    val data = compact.drop(idLength + 1)
    if (data.length != length * 2 || data.any { it !in "0123456789ABCDEF" }) return null
    return CanFrame(elapsedMs, id, data)
}

internal fun streamElmMonitor(input: InputStream, output: OutputStream, consume: (String) -> Boolean) {
    output.write("ATMA\r".toByteArray(Charsets.US_ASCII))
    output.flush()
    val buffer = java.io.BufferedInputStream(input)
    val line = StringBuilder()
    var tooLong = false
    while (true) {
        val byte = buffer.read()
        if (byte < 0) throw EOFException("O adaptador desconectou durante a captura")
        if (byte == '>'.code || byte == '\r'.code || byte == '\n'.code) {
            val keepGoing = if (!tooLong && line.isNotBlank()) consume(line.toString())
                else if (tooLong) consume("LINHA INVÁLIDA") else true
            if (byte == '>'.code || !keepGoing) break
            line.clear()
            tooLong = false
        } else if (line.length < 128) line.append(byte.toChar())
        else tooLong = true
    }
    // A tecla de parada é consumida pelo ELM quando o monitor ainda está ativo.
    output.write('\r'.code)
    output.flush()
}

internal interface ElmMonitorLink : ElmLink {
    suspend fun connect()
    suspend fun monitor(consume: (String) -> Boolean)
}

internal fun CanCapture.toCsv(): String = buildString {
    append("utc_inicio,protocolo,tempo_ms,id,dados\n")
    frames.forEach { frame ->
        append("$started,${protocol.name},${frame.elapsedMs},${frame.id},${frame.data}\n")
    }
}

internal fun parseCanCapture(text: String): CanCapture {
    val lines = text.lineSequence().iterator()
    require(lines.hasNext() && lines.next().trimStart('\uFEFF') == "utc_inicio,protocolo,tempo_ms,id,dados") {
        "Arquivo de captura CAN inválido"
    }
    var started: Instant? = null
    var protocol: ElmProtocol? = null
    val frames = mutableListOf<CanFrame>()
    for (line in lines) {
        if (line.isBlank()) continue
        val fields = line.split(',')
        require(fields.size == 5 && frames.size < 20_000) { "Linha inválida ou limite de captura excedido" }
        val (utc, mode, elapsed, id, bytes) = fields
        val timestamp = Instant.parse(utc)
        val bus = ElmProtocol.valueOf(mode)
        val time = elapsed.toLong()
        require((started == null || started == timestamp) && (protocol == null || protocol == bus) &&
            time >= (frames.lastOrNull()?.elapsedMs ?: 0)) { "Assinatura ou tempo da captura divergente" }
        val frame = parseCanMonitorFrame(id + (bytes.length / 2).toString(16) + bytes, bus.canIdLength, time)
        require(frame != null && frame.id == id && frame.data == bytes) { "Quadro CAN inválido" }
        started = timestamp
        protocol = bus
        frames += frame
    }
    return CanCapture(requireNotNull(started) { "Captura sem quadros" }, requireNotNull(protocol), frames,
        status = "Captura importada")
}
