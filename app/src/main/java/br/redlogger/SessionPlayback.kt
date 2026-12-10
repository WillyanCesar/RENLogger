package br.redlogger

import java.io.BufferedReader
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext

internal const val playbackWindowMs = 10_000L
internal data class PlaybackValue(val label: String, val value: String, val unit: String, val valid: Boolean)
internal data class PlaybackRow(val time: Long, val key: Pair<String, String>, val value: PlaybackValue,
    val phase: String, val event: String)
internal data class PlaybackWindow(val start: Long, val previous: List<PlaybackRow>, val rows: List<PlaybackRow>)

internal suspend fun readPlaybackWindow(reader: BufferedReader, start: Long): PlaybackWindow {
    val header = readCsvRecord(reader)
    require(header == listOf("utc", "elapsed_ms", "source", "pid", "value", "unit", "quality", "phase", "event", "raw")) {
        "Formato CSV desconhecido"
    }
    val context = currentCoroutineContext()
    var origin: Long? = null
    val previous = LinkedHashMap<Pair<String, String>, PlaybackRow>()
    val rows = mutableListOf<PlaybackRow>()
    val names = signals.associate { it.pid to it.name }
    while (true) {
        context.ensureActive()
        val row = readCsvRecord(reader) ?: break
        require(row.size == header.size) { "Registro CSV inválido" }
        val elapsed = row[1].toLong()
        val time = elapsed - (origin ?: elapsed.also { origin = it })
        if (time >= start + playbackWindowMs) break
        val key = row[2] to row[3]
        val label = if (row[2].startsWith("DDT ")) "${row[2]} · ${row[3].substringAfter('|').replace('|', ' ')}"
            else names[row[3].toIntOrNull(16)] ?: row[3]
        val sample = PlaybackRow(time, key, PlaybackValue(label, row[4], row[5], row[6] == "ok"), row[7], row[8])
        if (time < start) previous[key] = sample else rows.add(sample)
    }
    return PlaybackWindow(start, previous.values.toList(), rows)
}
