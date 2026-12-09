package br.redlogger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@Composable
internal fun ModuleDiagnostics(entry: CatalogModule, target: DdtCanTarget, archive: EcuArchive,
    model: LoggerModel, state: LoggerState) {
    var show by remember(entry.filename) { mutableStateOf(false) }
    TechnicalText("CAN ${target.tx} → ${target.rx}")
    Button(onClick = { show = true }) { Text("Parâmetros e falhas") }
    if (!show) return
    var module by remember { mutableStateOf<RenaultModule?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var faults by remember { mutableStateOf<List<String>?>(null) }
    var reading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(entry.filename, target) {
        try {
            module = withContext(Dispatchers.IO) {
                val root = Json.parseToJsonElement(archive.entry(entry.filename)).jsonObject
                require(catalogCanTarget(entry, root.getValue("obd").jsonObject) == target) { "Endereço divergente da varredura" }
                RenaultModule(entry, target, root)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Falha ao abrir definição" }
    }
    Dialog(onDismissRequest = { show = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.fillMaxSize().padding(LoggerSpace.medium)) {
                Text(entry.name, style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { show = false }) { Text("Voltar ao módulo") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val ecu = module
                if (ecu == null) {
                    if (error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    return@Column
                }
                val all = remember(ecu) {
                    ecu.reader.reads.flatMap { read -> read.fields.keys.map { Watch(ecu, read, it) } }.distinctBy { it.id }
                }
                val visible = remember(all, query) {
                    all.filter { it.field.contains(query.trim(), true) || it.read.name.contains(query.trim(), true) ||
                        it.read.requestHex.contains(query.trim(), true) }
                }
                val selected = remember(state.watches) { state.watches.map { it.id }.toSet() }
                val listState = rememberLazyListState()
                LaunchedEffect(query, faults) { listState.scrollToItem(0) }
                val request = ecu.faults
                if (request == null) Text("Sem leitura de falhas compatível nesta definição.")
                else OutlinedButton(enabled = !reading && !state.recording, onClick = {
                    reading = true
                    faults = null
                    error = null
                    scope.launch {
                        try {
                            val raw = model.readDdt(target, request)
                            faults = decodeModuleFaults(request, raw, ecu.names).ifEmpty { listOf("Nenhuma falha retornada pelo módulo") }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: "Falha na consulta" }
                        finally { reading = false }
                    }
                }) { Text(if (reading) "Consultando…" else "Ler falhas do módulo") }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Parâmetro, requisição ou código") })
                Text(if (state.recording) "Encerre a gravação para alterar a seleção."
                    else "${visible.size} parâmetros · marque para acompanhar em Diagnóstico e gravar em Logs")
                LazyColumn(Modifier.weight(1f), state = listState) {
                    items(faults.orEmpty()) { Text(it, Modifier.padding(vertical = LoggerSpace.small)) }
                    items(visible, key = { it.id }) { watch ->
                        val value = state.live[watch.id]
                        ListItem(headlineContent = { Text(watch.field) },
                            supportingContent = {
                                Column {
                                    Text("${watch.read.requestHex} · ${watch.read.name}")
                                    if (watch.id in selected) TechnicalText(value?.value?.let { "$it ${value.unit}" }
                                        ?: value?.quality ?: "Aguardando leitura")
                                }
                            },
                            leadingContent = { Checkbox(watch.id in selected, { model.toggleWatch(watch) }, enabled = !state.recording) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
