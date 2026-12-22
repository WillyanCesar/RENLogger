package br.redlogger

import java.io.BufferedReader
import java.time.Instant

internal data class SessionReview(
    val count: Long, val source: String, val markers: List<String>, val tail: List<Sample>,
    val durationMs: Long, val statistics: Map<Int, SignalStatistics>,
    val ddtCounts: Map<String, Long> = emptyMap(),
    val engineCounters:Map<String,CounterTrack> = emptyMap()
)

internal data class SignalStatistics(val valid: Long, val invalid: Long, val minimum: Double?,
    val maximum: Double?, val average: Double?)

private class SignalAccumulator {
    private var valid = 0L
    private var invalid = 0L
    private var min = Double.POSITIVE_INFINITY
    private var max = Double.NEGATIVE_INFINITY
    private var mean = 0.0

    fun add(value: Double?) {
        if (value == null) {
            invalid++
            return
        }
        valid++
        min = minOf(min, value)
        max = maxOf(max, value)
        mean += (value - mean) / valid
    }

    fun result() = if (valid == 0L) SignalStatistics(0, invalid, null, null, null)
        else SignalStatistics(valid, invalid, min, max, mean)
}

internal fun readSessionReview(reader: BufferedReader): SessionReview {
    val header = readCsvRecord(reader)
    require(header!=null && validEngineHeader(header)) { "Formato CSV desconhecido" }
    var count = 0L
    var source = ""
    var start: Long? = null
    var end = 0L
    val statistics = mutableMapOf<Int, SignalAccumulator>()
    val markers = ArrayDeque<String>()
    val tail = ArrayDeque<Sample>()
    val ddtCounts = mutableMapOf<String, Long>()
    val counters=linkedMapOf<String,CounterTrack>()
    val byPid = signals.associateBy { it.pid }
    while (true) {
        val row = readCsvRecord(reader) ?: break
        require(row.size == header.size) { "Registro CSV inválido" }
        if (row[2].startsWith("DDT ")) {
            val engineId=row[3].substringAfter('|').substringBefore('|')
            if(row[3].startsWith("EMS312X|") && engineByKey[engineId]?.counter==true && row[6]=="ok") {
                row[4].toDoubleOrNull()?.takeIf { it in 0.0..65535.0 }?.toInt()?.let { n ->
                    counters[engineId]=counters[engineId]?.update(n) ?: CounterTrack(n,n)
                }
            }
            if(row[8].isNotBlank()) {
                if(markers.size==100) markers.removeFirst()
                markers.addLast("${row[1].toLong()/1000}s · ${row[8]}")
            }
            val elapsed = row[1].toLong()
            if (start == null) start = elapsed
            end = elapsed
            val key = row[2] + " · " + row[3].substringAfter('|').replace("|", " · ")
            ddtCounts[key] = (ddtCounts[key] ?: 0L) + 1
            count++
            continue
        }
        val signal = byPid[row[3].toIntOrNull(16)] ?: continue
        val utc = Instant.parse(row[0])
        val elapsed = row[1].toLong()
        source = row[2]
        if (start == null) start = elapsed
        end = elapsed
        val value = row[4].toDoubleOrNull()?.takeIf { it.isFinite() && row[6] == "ok" }
        statistics.getOrPut(signal.pid, ::SignalAccumulator).add(value)
        val reading = Sample(signal, utc, elapsed, value, row[6], row[9])
        if (tail.size == 540) tail.removeFirst()
        tail.addLast(reading)
        if (row[8].isNotBlank()) {
            if (markers.size == 100) markers.removeFirst()
            markers.addLast("${elapsed / 1000}s · ${row[8]}")
        }
        count++
    }
    return SessionReview(count, source, markers.toList(), tail.toList(),
        (end - (start ?: end)).coerceAtLeast(0), statistics.mapValues { it.value.result() }, ddtCounts,counters)
}

internal fun readCsvRecord(reader: BufferedReader): List<String>? {
    val fields = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    while (true) {
        when (val char = reader.read()) {
            -1 -> {
                require(!quoted) { "Campo CSV incompleto" }
                return if (fields.isEmpty() && field.isEmpty()) null else fields + field.toString()
            }
            '"'.code -> {
                if (!quoted) {
                    require(field.isEmpty()) { "Aspas em posição inválida" }
                    quoted = true
                } else {
                    reader.mark(1)
                    if (reader.read() == '"'.code) field.append('"') else {
                        reader.reset()
                        quoted = false
                    }
                }
            }
            ','.code -> if (quoted) field.append(',') else {
                fields.add(field.toString())
                field.clear()
            }
            '\r'.code -> if (quoted) field.append('\r')
            '\n'.code -> if (quoted) field.append('\n') else return fields + field.toString()
            else -> field.append(char.toChar())
        }
        require(field.length < 16384) { "Campo CSV acima do limite" }
    }
}
