package br.redlogger

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.*

@Composable
internal fun ClipCatalogButton(model: LoggerModel, state: LoggerState) {
    var show by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { show = true }) { Text("Abrir catálogo CLIP") }
    if (show) ClipCatalogDialog(model, state) { show = false }
}

@Composable
private fun ClipCatalogDialog(model: LoggerModel, state: LoggerState, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val archive = remember { File(context.filesDir, "clip-catalog.zip") }
    var index by remember { mutableStateOf<ClipIndex?>(null) }
    var vehicle by remember { mutableStateOf<ClipVehicle?>(null) }
    var module by remember { mutableStateOf<ClipModule?>(null) }
    var parameters by remember { mutableStateOf<List<ClipParameter>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var loadingParameters by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var parameterError by remember { mutableStateOf("") }
    var decode by remember { mutableStateOf<ClipParameter?>(null) }
    var showFaults by remember { mutableStateOf(false) }

    LaunchedEffect(archive) {
        try {
            index = withContext(Dispatchers.IO) { if (archive.isFile) ClipCatalog(archive).index() else null }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Falha ao abrir catálogo CLIP" }
        finally { busy = false }
    }
    LaunchedEffect(module, index) {
        val selected = module
        parameters = emptyList()
        parameterError = ""
        loadingParameters = false
        if (selected == null || selected.model.isBlank()) return@LaunchedEffect
        loadingParameters = true
        try {
            parameters = withContext(Dispatchers.IO) { ClipCatalog(archive).parameters(selected.model) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { parameterError = e.message ?: "Falha ao abrir os códigos da ECU" }
        finally { loadingParameters = false }
    }

    val importArchive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            error = ""
            try {
                val imported = withContext(Dispatchers.IO) {
                    val staging = File.createTempFile("clip-", ".zip", context.filesDir)
                    try {
                        requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                            staging.outputStream().use { output ->
                                var total = 0L
                                val buffer = ByteArray(128 * 1024)
                                while (true) {
                                    ensureActive()
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    total += count
                                    require(total <= 1024L * 1024 * 1024) { "O ZIP CLIP excede 1 GB" }
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                        val parsed = ClipCatalog(staging).index()
                        ensureActive()
                        Files.move(staging.toPath(), archive.toPath(), StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING)
                        parsed
                    } finally {
                        staging.delete()
                    }
                }
                index = imported
                vehicle = null
                module = null
                search = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Falha ao importar catálogo CLIP" }
            finally { busy = false }
        }
    }

    fun back() {
        when {
            module != null -> module = null
            vehicle != null -> vehicle = null
            else -> { close(); return }
        }
        search = ""
    }

    val query = diagnosticText(search.trim())
    Dialog(onDismissRequest = { back() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.fillMaxSize().padding(LoggerSpace.medium), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                Text(module?.name ?: vehicle?.name ?: "Catálogo Renault CLIP", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { back() }) { Text(if (module == null && vehicle == null) "Fechar" else "Voltar") }
                if (vehicle == null) OutlinedButton(enabled = !busy, onClick = {
                    importArchive.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed"))
                }) { Text("Importar ZIP CLIP") }
                if (busy || loadingParameters) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                val current = index
                if (current == null) {
                    if (!busy) Text("Selecione um ZIP que contenha Vehicles/TCOM_*.xml e EcuRenault/Uces.xml.")
                    return@Column
                }
                val currentVehicle = vehicle
                val currentModule = module
                OutlinedTextField(search, { search = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(when {
                        currentModule != null -> "Código ou descrição CLIP"
                        currentVehicle != null -> "Módulo, família ou protocolo"
                        else -> "Veículo, TCOM ou código de tipo"
                    }) })
                LazyColumn(Modifier.weight(1f)) {
                    when {
                        currentModule != null -> {
                            item {
                                val metadata = listOf(
                                    "Referência" to currentModule.reference, "Família" to currentModule.family,
                                    "Rede" to currentModule.bus, "Protocolo" to currentModule.protocol,
                                    "Padrão de falhas" to currentModule.standard, "Endereço" to currentModule.address,
                                    "CAN TX / RX" to listOf(currentModule.tx, currentModule.rx).filter(String::isNotBlank).joinToString(" / "),
                                    "Pinos do conector" to currentModule.pins, "Definição" to currentModule.model,
                                    "Otimizador" to currentModule.optimizer
                                )
                                metadata.filter { it.second.isNotBlank() }.forEach { Text("${it.first} · ${it.second}") }
                                if (clipFaultRequest(currentModule.standard) != null || currentModule.usesFailFlag()) {
                                    OutlinedButton(onClick = { showFaults = true }) { Text("Falhas CLIP") }
                                }
                                if (parameterError.isNotBlank()) Text(parameterError, color = MaterialTheme.colorScheme.error)
                                else if (!loadingParameters && parameters.isEmpty()) Text("Nenhum código disponível para este módulo.")
                            }
                            items(parameters.filter { diagnosticText("${it.code} ${it.name}").contains(query) }) { parameter ->
                                val canDecode = ClipFormulaKind.forCode(parameter.code) != null && parameter.reference.isNotBlank() &&
                                    currentModule.optimizer.isNotBlank()
                                ListItem(headlineContent = { Text("${parameter.code} · ${parameter.name}") },
                                    supportingContent = {
                                        val range = listOf(parameter.minimum, parameter.maximum).filter(String::isNotBlank).joinToString(" a ")
                                        Text(listOf(parameter.unit, range).filter(String::isNotBlank).joinToString(" · "))
                                    },
                                    trailingContent = if (canDecode) {
                                        { TextButton(onClick = { decode = parameter }) { Text("Decodificar") } }
                                    } else null)
                            }
                        }
                        currentVehicle != null -> {
                            item { Text("TCOM ${currentVehicle.tcom} · ${currentVehicle.modules.size} módulos previstos") }
                            items(currentVehicle.modules.filter {
                                diagnosticText("${it.name} ${it.reference} ${it.family} ${it.bus} ${it.protocol}").contains(query)
                            }) { ecu ->
                                ListItem(headlineContent = { Text(ecu.name) },
                                    supportingContent = { Text("${ecu.bus} · ${ecu.reference}") },
                                    modifier = Modifier.clickable { module = ecu; search = "" })
                            }
                        }
                        else -> {
                            item {
                                Text("${current.vehicles.size} veículos · consulta offline")
                                if (current.skippedFiles > 0) Text("${current.skippedFiles} arquivos TCOM ignorados")
                                if (current.missingModules > 0) Text("${current.missingModules} referências sem entrada no Uces.xml")
                            }
                            items(current.vehicles.filter { diagnosticText("${it.name} ${it.type} ${it.tcom}").contains(query) }) { model ->
                                ListItem(headlineContent = { Text(model.name) },
                                    supportingContent = { Text("TCOM ${model.tcom} · ${model.type} · ${model.modules.size} módulos") },
                                    modifier = Modifier.clickable { vehicle = model; search = "" })
                            }
                        }
                    }
                }
            }
        }
    }
    val ecu = module
    val selectedVehicle = vehicle
    val selected = decode
    if (ecu != null && (selected != null || showFaults) && selectedVehicle != null) {
        val liveAvailable = state.renaultCompatible && state.status.startsWith("Monitorando") && !state.recording
        val route = remember(selectedVehicle, ecu, state.protocol) {
            runCatching { clipLiveRoute(selectedVehicle, ecu, state.protocol) }
        }
        val liveStatus = if (liveAvailable) route.exceptionOrNull()?.message
            else "Para consultar o scanner, conecte em CAN e encerre a gravação."
        if (showFaults && ecu.usesFailFlag()) ClipFailFlagDialog(ClipCatalog(archive), selectedVehicle, ecu,
            readLive = if (liveAvailable && route.isSuccess) {
                { rules -> model.readClipModuleFailFlags(selectedVehicle, ecu, rules) }
            } else null,
            liveStatus = liveStatus,
            close = { showFaults = false })
        else if (showFaults) ClipFaultDialog(ClipCatalog(archive), selectedVehicle, ecu,
            readLive = if (liveAvailable && route.isSuccess) {
                { model.readClipModuleFaults(selectedVehicle, ecu) }
            } else null,
            liveStatus = liveStatus,
            close = { showFaults = false })
        else if (selected != null) ClipFormulaDialog(ClipCatalog(archive), ecu, selected,
            readLive = if (liveAvailable && route.isSuccess) {
                { formula -> model.readClip(selectedVehicle, ecu, formula) }
            } else null,
            liveStatus = liveStatus,
            close = { decode = null })
    }
}
