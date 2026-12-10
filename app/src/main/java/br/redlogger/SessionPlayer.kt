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
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(LoggerSpace.medium)) {
                Text("Reproduzir sessão", style = MaterialTheme.typography.titleLarge)
                val displayed = preview?.let { (it * duration.toDouble()).toLong() } ?: position
                Text("${displayed / 1000}s / ${duration / 1000}s")
                Slider(value = preview ?: if (duration > 0) (position.toDouble() / duration).toFloat() else 0f,
                    enabled = duration > 0,
                    onValueChange = { preview = it; playing = false },
                    onValueChangeFinished = {
                        preview?.let { position = (it * duration.toDouble()).toLong().coerceIn(0, duration) }
                        preview = null
                    })
                Row {
                    TextButton(onClick = { position = 0; playing = false }) { Text("Início") }
                    TextButton(enabled = duration > 0 && error == null, onClick = {
                        if (position == duration) position = 0
                        playing = !playing
                    }) { Text(if (playing) "Pausar" else "Reproduzir") }
                    TextButton(onClick = { speed = when (speed) { 1 -> 2; 2 -> 5; else -> 1 } }) { Text("${speed}x") }
                    TextButton(onClick = close) { Text("Fechar") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (error != null) TextButton(onClick = { retry++ }) { Text("Tentar novamente") }
                if (current == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                val frame = samples.maxByOrNull { it.time }
                frame?.phase?.takeIf(String::isNotBlank)?.let { Text(it) }
                val markers = current?.rows.orEmpty().filter { it.time <= position && it.event.isNotBlank() }
                markers.lastOrNull()?.event?.let { Text(it) }
                LazyColumn(Modifier.weight(1f)) {
                    item {
                        SessionPlaybackChart(current, position, duration) { target ->
                            playing = false
                            position = target
                        }
                    }
                    items(samples, key = { "${it.key.first.length}:${it.key.first}${it.key.second}" }) { row ->
                        ListItem(headlineContent = { Text(row.value.label) }, supportingContent = { Text(row.key.first) },
                            trailingContent = { Text(if (row.value.valid && row.value.value.isNotBlank())
                                "${row.value.value} ${row.value.unit}".trimEnd() else "Sem leitura válida") })
                    }
                }
            }
        }
    }
}
