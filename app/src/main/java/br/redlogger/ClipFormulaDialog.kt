package br.redlogger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*

@Composable
internal fun ClipFormulaDialog(catalog: ClipCatalog, module: ClipModule, parameter: ClipParameter,
    readLive: (suspend (ClipFormula) -> Map<String, String>)?, liveStatus: String?, close: () -> Unit) {
    var formula by remember { mutableStateOf<ClipFormula?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var reading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val replies = remember { mutableStateMapOf<String, String>() }
    LaunchedEffect(module, parameter) {
        try {
            formula = withContext(Dispatchers.IO) { catalog.formula(module, parameter) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Fórmula CLIP indisponível" }
        finally { loading = false }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.fillMaxSize().padding(LoggerSpace.medium), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                Text("${parameter.code} · ${parameter.name}", style = MaterialTheme.typography.titleLarge)
                Text("Decodificação CLIP")
                TextButton(onClick = close) { Text("Fechar") }
                if (loading || reading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                val selected = formula ?: return@Column
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    item {
                        TechnicalText(selected.equation)
                        if (selected.commands.isNotEmpty()) {
                            if (readLive != null) {
                                OutlinedButton(enabled = !reading, onClick = {
                                    reading = true
                                    result = ""
                                    error = ""
                                    scope.launch {
                                        try {
                                            val frames = readLive(selected)
                                            replies.clear()
                                            replies.putAll(frames)
                                            result = "${selected.evaluate(frames)} ${parameter.unit}".trimEnd()
                                        } catch (e: CancellationException) { throw e }
                                        catch (e: Exception) { error = e.message ?: "Falha ao ler parâmetro CLIP" }
                                        finally { reading = false }
                                    }
                                }) { Text(if (reading) "Consultando ECU" else "Ler no scanner") }
                            } else if (!liveStatus.isNullOrBlank()) Text(liveStatus)
                            Text("Para calcular offline, cole cada resposta hexadecimal, com o serviço e o identificador, sem cabeçalho CAN.")
                        }
                    }
                    items(selected.commands, key = { it }) { command ->
                        OutlinedTextField(replies[command].orEmpty(), { value ->
                            replies[command] = value.take(16_384)
                            result = ""
                            error = ""
                        }, modifier = Modifier.fillMaxWidth(), enabled = !reading, label = { Text("Resposta de $command") }, minLines = 2)
                    }
                    item {
                        Button(enabled = !reading && selected.commands.all { !replies[it].isNullOrBlank() }, onClick = {
                            error = ""
                            result = ""
                            try {
                                result = "${selected.evaluate(replies)} ${parameter.unit}".trimEnd()
                            } catch (e: Exception) { error = e.message ?: "Falha ao calcular parâmetro" }
                        }) { Text("Calcular valor") }
                        if (result.isNotBlank()) TechnicalText(result)
                    }
                }
            }
        }
    }
}
