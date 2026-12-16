package br.redlogger

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*

@Composable
internal fun CanCaptureDialog(live: CanCapture?, sessionActive: Boolean, stop: () -> Unit, close: () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var imported by remember { mutableStateOf<CanCapture?>(null) }
    var exporting by remember { mutableStateOf<CanCapture?>(null) }
    var filter by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val capture = imported ?: live
    val watching = sessionActive && imported == null
    val end = capture?.frames?.lastOrNull()?.elapsedMs ?: 0
    var play by remember(capture?.started) { mutableStateOf(false) }
    var position by remember(capture?.started, watching) { mutableLongStateOf(end) }
    LaunchedEffect(play, end) {
        while (play && position < end) {
            delay(100)
            position = (position + 100).coerceAtMost(end)
        }
        play = false
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                imported = withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openInputStream(uri)).use { parseCanCapture(it.readBackupText()) }
                }
                message = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "Falha ao abrir captura" }
            finally { busy = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val selected = exporting
        exporting = null
        if (uri != null && selected != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use {
                        it.write(selected.toCsv().toByteArray(Charsets.UTF_8))
                    }
                }
                message = "Captura exportada."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "Falha ao exportar captura" }
            finally { busy = false }
        }
    }
    val visible = remember(capture?.frames, filter, position, watching) {
        val until = if (watching) Long.MAX_VALUE else position
        capture?.frames.orEmpty().asReversed().asSequence()
            .filter { it.elapsedMs <= until && (filter.isBlank() || it.id.equals(filter.trim(), true)) }
            .take(100).toList()
    }
    LoggerDialog("Captura CAN", capture?.protocol?.label ?: "Monitor passivo", "Scanner", close) {
            Column(Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                if (capture != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    DashboardMetric("Quadros", capture.frames.size.toDouble(), "", Modifier.weight(1f))
                    DashboardMetric("Duração", end / 1000.0, "s", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    if (sessionActive) TextButton(onClick = stop) { Text("Parar captura") }
                    TextButton(enabled = !busy, onClick = { open.launch(arrayOf("text/*", "application/octet-stream")) }) {
                        Text("Abrir CSV")
                    }
                    TextButton(enabled = !busy && !watching && capture?.frames?.isNotEmpty() == true, onClick = {
                        exporting = capture
                        save.launch("captura-can.csv")
                    }) { Text("Exportar") }
                }
                if (imported != null && live != null) TextButton(onClick = { imported = null }) { Text("Ver última captura") }
                if (message.isNotBlank()) Text(message)
                if (capture != null) {
                    Text(capture.status)
                    if (capture.droppedLines > 0) Text("${capture.droppedLines} linhas não interpretadas")
                    OutlinedTextField(filter, { filter = it.take(8) }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Filtrar por ID CAN") })
                    if (!watching && end > 0) {
                        Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                            TextButton(onClick = {
                                if (!play && position == end) position = 0
                                play = !play
                            }) { Text(if (play) "Pausar" else "Reproduzir offline") }
                            Text("$position / $end ms", Modifier.padding(vertical = LoggerSpace.small))
                        }
                        Slider(value = position.toFloat().coerceIn(0f, end.toFloat()), onValueChange = {
                            play = false
                            position = it.toLong()
                        }, valueRange = 0f..end.toFloat())
                    }
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LoggerSpace.tight)) {
                        items(visible) { frame -> LoggerRow("ID ${frame.id}",
                            "${frame.elapsedMs} ms · ${frame.data.chunked(2).joinToString(" ")}") }
                    }
                } else Text("Inicie uma captura no scanner ou abra um CSV salvo.")
            }
    }
}
