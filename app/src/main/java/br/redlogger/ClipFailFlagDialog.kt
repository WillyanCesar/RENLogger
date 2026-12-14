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
import java.time.Instant
import kotlinx.coroutines.*

@Composable
internal fun ClipFailFlagDialog(catalog: ClipCatalog, vehicle: ClipVehicle, module: ClipModule,
    readLive: (suspend (List<ClipFailRule>) -> Map<String, String>)?, liveStatus: String?, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    var rules by remember { mutableStateOf<List<ClipFailRule>>(emptyList()) }
    var busy by remember { mutableStateOf(true) }
    var raw by remember { mutableStateOf("") }
    var evaluated by remember { mutableStateOf<List<ClipFailResult>?>(null) }
    var error by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("") }
    var evaluatedAt by remember { mutableStateOf<Instant?>(null) }
    var evaluatedFrames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(module) {
        try { rules = withContext(Dispatchers.IO) { catalog.failFlagRules(module) } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "Falha ao abrir regras FailFlag" }
        finally { busy = false }
    }
    val commands = remember(rules) { clipFailCommands(rules) }

    fun evaluate(online: Boolean) {
        if (busy || rules.isEmpty()) return
        val input = raw
        busy = true
        evaluated = null
        error = ""
        status = ""
        scope.launch {
            try {
                val frames = if (online) requireNotNull(readLive)(rules)
                    else withContext(Dispatchers.Default) { parseDdtDump(input).filterKeys { it in commands } }
                evaluated = withContext(Dispatchers.Default) { evaluateClipFailFlags(rules, frames) }
                evaluatedAt = Instant.now()
                evaluatedFrames = frames.toMap()
                source = if (online) "Consulta ao scanner" else "Respostas fornecidas manualmente"
                status = "${frames.size} de ${commands.size} respostas disponíveis"
                if (online) raw = frames.entries.joinToString("\n") { (command, reply) -> "$command:$reply" }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "Falha ao avaliar indicadores" }
            finally { busy = false }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val entries = evaluated
        val frames = evaluatedFrames
        if (uri != null && entries != null) scope.launch {
            try {
                val report = buildString {
                    appendLine("Falhas CLIP FailFlag · $evaluatedAt")
                    appendLine("${vehicle.name} · TCOM ${vehicle.tcom} · ${module.name}")
                    appendLine("$source · ${frames.size}/${commands.size} respostas")
                    entries.forEach {
                        appendLine(listOf(it.label.code, it.label.label, it.status.label, it.detail)
                            .filter(String::isNotBlank).joinToString(" · "))
                    }
                    appendLine("Respostas utilizadas")
                    frames.forEach { (command, reply) -> appendLine("$command:$reply") }
                }
                withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(report.toByteArray(Charsets.UTF_8)) }
                }
                status = "Relatório salvo."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "Falha ao salvar relatório" }
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.fillMaxSize().padding(LoggerSpace.medium), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                Text("Falhas CLIP · ${module.name}", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = close) { Text("Fechar") }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    item {
                        Text("FailFlag · ${rules.size} indicadores definidos")
                        if (commands.isNotEmpty()) TechnicalText(commands.joinToString(" · "))
                        if (readLive != null && commands.size in 1..64) {
                            OutlinedButton(enabled = !busy, onClick = { evaluate(true) }) { Text("Ler falhas no scanner") }
                        } else if (commands.size > 64) Text("A consulta ao vivo está limitada a 64 requisições.")
                        else if (!liveStatus.isNullOrBlank()) Text(liveStatus)
                        if (rules.isNotEmpty()) {
                            OutlinedTextField(raw, { value ->
                                raw = value.take(512 * 1024)
                                evaluated = null
                                error = ""
                                status = ""
                            }, modifier = Modifier.fillMaxWidth(), enabled = !busy, minLines = 2, maxLines = 5,
                                label = { Text("Respostas offline (comando:resposta, uma por linha)") })
                            Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                                TextButton(enabled = !busy, onClick = { evaluate(false) }) { Text("Interpretar offline") }
                                TextButton(enabled = evaluated != null && !busy, onClick = {
                                    export.launch("falhas-renault-failflag.txt")
                                }) { Text("Exportar relatório") }
                            }
                        }
                        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                        if (status.isNotBlank()) Text(status)
                        evaluated?.let { results ->
                            val counts = results.groupingBy(ClipFailResult::status).eachCount()
                            Text(ClipFailStatus.entries.joinToString(" · ") { "${it.label}: ${counts[it] ?: 0}" })
                        }
                    }
                    items(evaluated.orEmpty().sortedBy {
                        when (it.status) {
                            ClipFailStatus.Present -> 0
                            ClipFailStatus.Stored -> 1
                            ClipFailStatus.Unknown -> 2
                            ClipFailStatus.Absent -> 3
                        }
                    }) { result ->
                        ListItem(headlineContent = { Text("${result.label.code} · ${result.label.label}") },
                            supportingContent = { Text(listOf(result.status.label, result.detail)
                                .filter(String::isNotBlank).joinToString(" · ")) })
                    }
                }
            }
        }
    }
}
