package br.redlogger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import java.util.Locale

@Composable
internal fun SessionPlayer(duration: Long, load: (Flow<Long>) -> Flow<PlaybackWindow>, close: () -> Unit) {
    var position by remember { mutableLongStateOf(0L) }
    var preview by remember { mutableStateOf<Float?>(null) }
    var speed by remember { mutableIntStateOf(1) }
    var playing by remember { mutableStateOf(false) }
    var window by remember { mutableStateOf<PlaybackWindow?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    val start = position / playbackWindowMs * playbackWindowMs
    LaunchedEffect(retry) {
        error = null
        try { load(snapshotFlow { position / playbackWindowMs * playbackWindowMs }.conflate()).collect { window = it } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "Erro ao abrir a gravação"; playing = false }
    }
    val current = window?.takeIf { it.start == start }
    LaunchedEffect(playing, current, speed) {
        if (playing && current != null) while (position < duration && position / playbackWindowMs * playbackWindowMs == start) {
            delay(200)
            position = (position + 200L * speed).coerceAtMost(duration)
        }
        if (position >= duration) playing = false
    }
    val samples = remember(current, position) {
        val latest = current?.previous.orEmpty().associateBy { it.key }.toMutableMap()
        current?.rows?.takeWhile { it.time <= position }?.forEach { latest[it.key] = it }
        latest.values.sortedWith(compareBy({ it.value.label }, { it.key.second }))
    }
    LoggerDialog("Reproduzir sessão", "Gravação salva", "Detalhe da sessão", close) {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
              item {
                SessionPlaybackChart(current, position, duration) { target ->
                    playing = false
                    position = target
                }
              }
              item {
                val displayed = preview?.let { (it * duration.toDouble()).toLong() } ?: position
                Text("${playbackTime(displayed)} / ${playbackTime(duration)}")
                Slider(value = preview ?: if (duration > 0) (position.toDouble() / duration).toFloat() else 0f,
                    enabled = duration > 0,
                    onValueChange = { preview = it; playing = false },
                    onValueChangeFinished = {
                        preview?.let { position = (it * duration.toDouble()).toLong().coerceIn(0, duration) }
                        preview = null
                    })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { position = (position - 10_000).coerceAtLeast(0); playing = false },
                        enabled = duration > 0) { Text("−10 s") }
                    FilledTonalButton(enabled = duration > 0 && error == null, onClick = {
                        if (position == duration) position = 0
                        playing = !playing
                    }) { Text(if (playing) "Pausar" else "Reproduzir") }
                    TextButton(onClick = { position = (position + 10_000).coerceAtMost(duration); playing = false },
                        enabled = duration > 0) { Text("+10 s") }
                }
                val speeds = listOf(1, 2, 4)
                LoggerTabs(speeds.map { "${it}×" }, speeds.indexOf(speed)) { speed = speeds[it] }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (error != null) TextButton(onClick = { retry++ }) { Text("Tentar novamente") }
                if (current == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                val frame = samples.maxByOrNull { it.time }
                frame?.phase?.takeIf(String::isNotBlank)?.let { Text(it) }
                val markers = current?.rows.orEmpty().filter { it.time <= position && it.event.isNotBlank() }
                markers.lastOrNull()?.event?.let { Text(it) }
              }
                    items(samples, key = { "${it.key.first.length}:${it.key.first}${it.key.second}" }) { row ->
                        LoggerRow(row.value.label, row.key.first,
                            if (row.value.valid && row.value.value.isNotBlank())
                                formatMeasurement(row.value.value, row.value.unit, row.oxygenVoltage()) else "Indisponível")
                    }
            }
    }
}

internal fun playbackTime(ms: Long): String {
    val seconds = ms / 1000
    return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
}
