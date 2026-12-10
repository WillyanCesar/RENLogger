package br.redlogger

import java.io.BufferedReader
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext

internal const val playbackWindowMs = 10_000L
internal data class PlaybackValue(val label: String, val value: String, val unit: String, val valid: Boolean)
internal data class PlaybackRow(val time: Long, val key: Pair<String, String>, val value: PlaybackValue,
    val phase: String, val event: String)
internal data class PlaybackWindow(val start: Long, val previous: List<PlaybackRow>, val rows: List<PlaybackRow>)

internal class PlaybackCursor(private val reader: BufferedReader) {
    private val header = requireNotNull(readCsvRecord(reader)) { "CSV sem cabeçalho" }
    private var origin: Long? = null
    private val previous = LinkedHashMap<Pair<String, String>, PlaybackRow>()
    private val names = signals.associate { it.pid to it.name }
    private var pending: PlaybackRow? = null
    private var exhausted = false
    var nextStart = 0L
        private set

    init {
        require(header == listOf("utc", "elapsed_ms", "source", "pid", "value", "unit", "quality", "phase", "event", "raw")) {
            "Formato CSV desconhecido"
        }
    }

    private fun readRow(): PlaybackRow? {
        val row = readCsvRecord(reader) ?: return null
        require(row.size == header.size) { "Registro CSV inválido" }
        val elapsed = row[1].toLong()
        val time = elapsed - (origin ?: elapsed.also { origin = it })
        val key = row[2] to row[3]
        val label = if (row[2].startsWith("DDT ")) "${row[2]} · ${row[3].substringAfter('|').replace('|', ' ')}"
            else names[row[3].toIntOrNull(16)] ?: row[3]
        return PlaybackRow(time, key, PlaybackValue(label, row[4], row[5], row[6] == "ok"), row[7], row[8])
    }

    suspend fun window(start: Long): PlaybackWindow {
        require(start >= nextStart)
        val context = currentCoroutineContext()
        val rows = mutableListOf<PlaybackRow>()
        while (!exhausted) {
            context.ensureActive()
            val sample = pending ?: readRow()
            if (sample == null) {
                exhausted = true
                break
            }
            if (sample.time >= start + playbackWindowMs) {
                pending = sample
                break
            }
            pending = null
            if (sample.time < start) previous[sample.key] = sample else rows.add(sample)
        }
        val result = PlaybackWindow(start, previous.values.toList(), rows)
        rows.forEach { previous[it.key] = it }
        nextStart = start + playbackWindowMs
        return result
    }
}

internal suspend fun readPlaybackWindow(reader: BufferedReader, start: Long): PlaybackWindow =
    PlaybackCursor(reader).window(start)
