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
internal fun ClipFaultDialog(catalog: ClipCatalog, vehicle: ClipVehicle, module: ClipModule,
    readLive: (suspend () -> String)?, liveStatus: String?, close: () -> Unit) {
    val request = clipFaultRequest(module.standard) ?: return
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    var labels by remember { mutableStateOf<Map<String, ClipFaultLabel>>(emptyMap()) }
    var labelStatus by remember { mutableStateOf("") }
    var loadingLabels by remember { mutableStateOf(true) }
    var consulting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var raw by remember { mutableStateOf("") }
    var faults by remember { mutableStateOf<List<ClipFault>?>(null) }
    var timestamp by remember { mutableStateOf<Instant?>(null) }
    var source by remember { mutableStateOf("") }
    var exportStatus by remember { mutableStateOf("") }

    LaunchedEffect(module) {
        try { labels = withContext(Dispatchers.IO) { catalog.faultLabels(module) } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { labelStatus = "Descrições DF indisponíveis nesta base. Os DTCs serão exibidos em hexadecimal." }
        finally { loadingLabels = false }
    }
    fun apply(response: String, origin: String) {
        error = ""
        faults = null
        try {
            faults = decodeClipFaults(request, response, labels)
            timestamp = Instant.now()
            source = origin
        } catch (failure: Exception) {
            error = failure.message ?: "Resposta de falhas CLIP inválida"
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val rows = faults
        if (uri != null && rows != null) scope.launch {
            try {
                val report = buildString {
                    appendLine("Falhas Renault CLIP · $timestamp")
                    appendLine("${vehicle.name} · TCOM ${vehicle.tcom} · ${module.name} · ${module.standard}")
                    appendLine("$source · ${request.requestHex}")
                    if (rows.isEmpty()) appendLine("Nenhuma falha retornada")
                    rows.forEach {
                        appendLine(listOfNotNull(it.status, it.description?.let { label -> "${label.code} · ${label.label}" })
                            .joinToString(" · "))
                    }
                    appendLine("Resposta bruta")
                    appendLine(raw)
                }
                withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(report.toByteArray(Charsets.UTF_8)) }
                }
                exportStatus = "Relatório salvo."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "Falha ao salvar relatório" }
        }
    }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.fillMaxSize().padding(LoggerSpace.medium), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                Text("Falhas CLIP · ${module.name}", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = close) { Text("Fechar") }
                if (loadingLabels || consulting) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    item {
                        TechnicalText("${module.standard} · ${request.requestHex}")
                        if (labelStatus.isNotBlank()) Text(labelStatus)
                        if (readLive != null) OutlinedButton(enabled = !loadingLabels && !consulting, onClick = {
                            consulting = true
                            error = ""
                            faults = null
                            scope.launch {
                                try {
                                    val response = readLive()
                                    raw = response
                                    apply(response, "Consulta ao scanner")
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (failure: Exception) { error = failure.message ?: "Falha ao consultar DTCs" }
                                finally { consulting = false }
                            }
                        }) { Text(if (consulting) "Consultando ECU" else "Ler falhas no scanner") }
                        else if (!liveStatus.isNullOrBlank()) Text(liveStatus)
                        OutlinedTextField(raw, { response ->
                            raw = response.take(49_152)
                            faults = null
                            error = ""
                        }, modifier = Modifier.fillMaxWidth(), enabled = !consulting, minLines = 2,
                            label = { Text("Resposta hexadecimal para consulta offline") })
                        Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                            TextButton(enabled = !loadingLabels && !consulting && raw.isNotBlank(),
                                onClick = { apply(raw, "Resposta fornecida manualmente") }) { Text("Interpretar") }
                            TextButton(enabled = faults != null && !consulting, onClick = {
                                save.launch("falhas-renault-clip.txt")
                            }) { Text("Exportar relatório") }
                        }
                        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                        if (exportStatus.isNotBlank()) Text(exportStatus)
                        if (faults?.isEmpty() == true) Text("Nenhuma falha retornada pelo módulo.")
                    }
                    items(faults.orEmpty()) { fault ->
                        ListItem(headlineContent = { Text(fault.description?.let { "${it.code} · ${it.label}" } ?: "DTC ${fault.dtc}") },
                            supportingContent = { TechnicalText(fault.status) })
                    }
                }
            }
        }
    }
}
