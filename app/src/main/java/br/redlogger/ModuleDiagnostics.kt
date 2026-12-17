package br.redlogger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.time.Instant

@Composable
internal fun ModuleDiagnostics(entry: CatalogModule, target: DdtCanTarget, archive: EcuArchive,
    model: LoggerModel, state: LoggerState) {
    var show by remember(entry.filename) { mutableStateOf(false) }
    LoggerRow("Parâmetros e falhas", "Selecionar sinais ou consultar DTCs", open = { show = true })
    if (!show) return
    var module by remember { mutableStateOf<RenaultModule?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var family by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var faults by remember { mutableStateOf<List<ModuleFaultRecord>?>(null) }
    var detail by remember { mutableStateOf<List<String>>(emptyList()) }
    var reading by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var showConfiguration by remember { mutableStateOf(false) }
    var showRestore by remember { mutableStateOf(false) }
    var showActuatorTest by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var clearStatus by remember { mutableStateOf("") }
    var torqueExport by remember { mutableStateOf<String?>(null) }
    var torqueStatus by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val profiles = remember(context) { VehicleProfiles(context.getSharedPreferences("ren-vehicle-profiles", 0)) }
    val vehicle = remember(profiles) { profiles.selected(profiles.load()) }
    val store = remember(context) { context.getSharedPreferences("ren-module-fault-history", 0) }
    val historyKey = moduleHistoryKey(vehicle.id, entry.filename, target)
    var history by remember(historyKey) { mutableStateOf(readModuleHistory(store, historyKey)) }
    var showHistory by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    fun saveHistory(text: String) {
        history = appendModuleHistory(store, historyKey, text)
    }
    var group by remember(entry.filename) { mutableStateOf<RenaultParameterGroup?>(null) }
    val profilesStore = remember(context) { context.getSharedPreferences("ren-acquisition-profiles", 0) }
    var savedFields by remember(historyKey) {
        mutableStateOf(profilesStore.getStringSet(historyKey, emptySet()).orEmpty().toSet())
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            try {
                val report = listOf(vehicle.name, entry.name, "CAN ${target.tx}/${target.rx}") + history
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                        it.write(report.joinToString("\n\n").toByteArray(Charsets.UTF_8))
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Falha ao salvar relatório" }
        }
    }
    val exportTorque = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val csv = torqueExport
        torqueExport = null
        if (uri != null && csv != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                        it.write(csv.toByteArray(Charsets.UTF_8))
                    }
                }
                torqueStatus = "CSV para Torque salvo."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Falha ao salvar CSV para Torque" }
        }
    }
    LaunchedEffect(entry.filename, target) {
        try {
            module = withContext(Dispatchers.IO) {
                val rawDefinition = archive.entry(entry.filename)
                val root = Json.parseToJsonElement(rawDefinition).jsonObject
                require(catalogCanTarget(entry, root.getValue("obd").jsonObject, state.protocol) == target) {
                    "Endereço divergente da varredura"
                }
                RenaultModule(entry, target, root, definitionDigest(rawDefinition))
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Falha ao abrir definição" }
    }
    LoggerDialog(if (page == 0) "Parâmetros do módulo" else "Falhas do módulo",
        "${entry.name} · CAN ${target.tx} → ${target.rx}", "Módulo", { if (!clearing) show = false }) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(LoggerSpace.tight)) {
                LoggerTabs(listOf("Sinais DDT", "DF · Falhas"), page) { if (!clearing) page = it }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val ecu = module
                if (ecu == null) {
                    if (error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    return@Column
                }
                val all = remember(ecu) {
                    ecu.reader.reads.flatMap { read -> read.fields.keys.map { Watch(ecu, read, it) } }.distinctBy { it.id }
                }
                val groups = remember(all) { all.associate { it.id to it.parameterGroup() } }
                val families = remember(all) { all.associate { it.id to ecu.reader.family(it.read, it.field) } }
                val visible = remember(all, groups, group, query, family) {
                    val term = diagnosticText(query.trim())
                    all.filter { watch ->
                        (family.isEmpty() || families.getValue(watch.id).startsWith(family)) &&
                        (group == null || groups[watch.id] == group) &&
                            diagnosticText("${families[watch.id]} ${watch.field} ${watch.read.name} ${watch.read.requestHex} " +
                                ecu.reader.fieldComment(watch.field).orEmpty()).contains(term)
                    }
                }
                val selected = remember(state.watches) { state.watches.map { it.id }.toSet() }
                val localWatches = remember(all, selected) { all.filter { it.id in selected } }
                val torquePids = remember(localWatches, target) {
                    if (target.tx.length != 3) emptyList()
                    else localWatches.mapNotNull { ecu.reader.torquePid(it.read, it.field) }.distinct()
                }
                val listState = rememberLazyListState()
                LaunchedEffect(query, group, faults, detail, family) { listState.scrollToItem(0) }
                val request = ecu.faults
                if (page == 1 && request == null) Text("Sem leitura de falhas compatível nesta definição.")
                if (page == 1 && request != null) Button(modifier = Modifier.fillMaxWidth(),
                    enabled = !reading && !clearing && !state.recording && state.status.startsWith("Monitorando"), onClick = {
                    reading = true
                    faults = null
                    detail = emptyList()
                    error = null
                    scope.launch {
                        try {
                            val raw = model.readDdt(target, request)
                            faults = moduleFaultRecords(request, raw, ecu.names)
                            val labels = faults.orEmpty().map(ModuleFaultRecord::label).ifEmpty { listOf("Nenhuma falha retornada pelo módulo") }
                            val snapshot = (listOf(Instant.now().toString(), request.requestHex) + labels + raw)
                                .joinToString("\n")
                            history = (listOf(snapshot) + history).take(12)
                            store.edit().putString(historyKey, JsonArray(history.map { JsonPrimitive(it) }).toString()).apply()
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: "Falha na consulta" }
                        finally { reading = false }
                    }
                }) { Text(if (reading) "Consultando…" else "Ler falhas do módulo") }
                val uniqueMatch = state.scans.any {
                    it.target.target == target && it.identity != null && it.matches.singleOrNull() == entry
                }
                val canClear = ecu.canClearFaults && uniqueMatch && state.renaultCompatible &&
                    state.status.startsWith("Monitorando") && !state.recording && !reading && !clearing
                val canConfigure = uniqueMatch && state.renaultCompatible &&
                    state.status.startsWith("Monitorando") && !state.recording && !reading && !clearing
                if (page == 0) {
                    LoggerTabs(listOf("Todos", "PR", "ET", "ID"), listOf("", "PR", "ET", "ID").indexOf(family)) {
                        family = listOf("", "PR", "ET", "ID")[it]
                        group = null
                    }
                    Text(when (family) {
                        "PR" -> "Parâmetros medidos · DDT"
                        "ET" -> "Estados e valores enumerados · DDT"
                        "ID" -> "Identificação · DDT"
                        else -> "PR · Parâmetros   ET · Estados   ID · Identificação"
                    }, style = MaterialTheme.typography.bodySmall)
                }
                if (ecu.configurations.isNotEmpty()) {
                    OutlinedButton(enabled = canConfigure, onClick = { showConfiguration = true }) { Text("CF / VP · Personalizar parâmetros") }
                    TextButton(enabled = canConfigure, onClick = { showRestore = true }) { Text("Restaurar backup DDT") }
                }
                if (ecu.displayTests.isNotEmpty()) {
                    OutlinedButton(enabled = canConfigure, onClick = { showActuatorTest = true }) { Text("AC · Testar tela multimídia") }
                }
                if (showActuatorTest && ecu.displayTests.isNotEmpty()) {
                    DdtDisplayTestDialog(ecu, canConfigure, model, ::saveHistory) { showActuatorTest = false }
                }
                if (showConfiguration && ecu.configurations.isNotEmpty()) {
                    val requests = remember(ecu) {
                        ecu.configurations.mapNotNull(DdtConfiguration::writeRequest).distinct()
                            .mapNotNull(ecu.reader::customization)
                    }
                    DdtCustomizationDialog(requests, ecu.configurations, ecu.module.name, reader = ecu.reader,
                        readLive = if (canConfigure) { request -> model.readDdt(ecu.target, request) } else null,
                        review = { changes, done ->
                            DdtConfigurationBatchDialog(ecu, changes, canConfigure, model, ::saveHistory, done)
                        }) { showConfiguration = false }
                }
                if (showRestore && ecu.configurations.isNotEmpty()) {
                    val backupIdentity = state.scans.singleOrNull {
                        it.target.target == target && it.matches.singleOrNull() == entry
                    }?.identity?.let {
                        ModuleBackupIdentity(vehicle.id, entry.filename, checkNotNull(ecu.definitionSha256), target, it)
                    }
                    DdtConfigurationDialog(ecu, canConfigure, model, backupIdentity, ::saveHistory) { showRestore = false }
                }
                if (page == 1 && ecu.canClearFaults) {
                    OutlinedButton(enabled = canClear, onClick = { confirmClear = true }) { Text("Limpar DTCs do módulo") }
                    if (clearing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (clearStatus.isNotBlank()) Text(clearStatus)
                }
                if (confirmClear) AlertDialog(
                    onDismissRequest = { confirmClear = false },
                    title = { Text("Limpar DTCs de ${entry.name}?") },
                    text = {
                        Text("A limpeza pode apagar registros e quadros congelados deste módulo. " +
                            "O app registra as falhas antes do comando e consulta o módulo novamente depois.")
                    },
                    dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancelar") } },
                    confirmButton = {
                        TextButton(enabled = canClear, onClick = {
                            confirmClear = false
                            clearing = true
                            error = null
                            faults = null
                            detail = emptyList()
                            clearStatus = "Identificando a ECU e lendo os DTCs"
                            scope.launch {
                                try {
                                    val result = model.clearDdtFaults(ecu, ::saveHistory)
                                    faults = result.remaining
                                    clearStatus = when {
                                        !result.executed -> "A consulta inicial não retornou DTCs. Nenhuma limpeza foi enviada."
                                        result.remaining.isEmpty() -> "Limpeza confirmada. A nova leitura não retornou DTCs."
                                        else -> "Limpeza confirmada. A nova leitura retornou ${result.remaining.size} DTCs."
                                    }
                                    saveHistory((listOf(clearStatus) + result.remaining.map(ModuleFaultRecord::label) + result.raw)
                                        .joinToString("\n"))
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (failure: Exception) {
                                    clearStatus = "Não foi possível concluir a verificação da limpeza."
                                    error = failure.message ?: "Falha na operação"
                                    saveHistory("$clearStatus\n$error")
                                } finally { clearing = false }
                            }
                        }) { Text("Confirmar limpeza") }
                    })
                if (page == 1 && history.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    TextButton(onClick = { showHistory = !showHistory }) {
                        Text(if (showHistory) "Fechar histórico" else "Histórico do veículo")
                    }
                    TextButton(onClick = { export.launch("falhas-renault.txt") }) { Text("Exportar relatório") }
                }
                if (page == 0) {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Buscar parâmetro ou requisição") })
                    Text(if (state.recording) "Encerre a gravação para alterar a seleção."
                        else "${visible.size} parâmetros · selecione os sinais para acompanhar",
                        style = MaterialTheme.typography.bodySmall)
                }
                LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(LoggerSpace.tight)) {
                    if (page == 0) item {
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { menu = true }) { Text(group?.label ?: "Todos os grupos") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Todos os grupos") }, onClick = { group = null; menu = false })
                                groups.values.toSet().sortedBy { it.ordinal }.forEach { candidate ->
                                    DropdownMenuItem(text = { Text(candidate.label) }, onClick = { group = candidate; menu = false })
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                            val localSelection = localWatches.map { it.id }.toSet()
                            TextButton(enabled = !state.recording && localSelection != savedFields, onClick = {
                                savedFields = localSelection
                                profilesStore.edit().putStringSet(historyKey, localSelection).apply()
                            }) { Text("Salvar seleção") }
                            TextButton(enabled = !state.recording && savedFields.isNotEmpty() && savedFields != localSelection,
                                onClick = { model.replaceModuleWatches(ecu, all.filter { it.id in savedFields }) }) {
                                Text("Carregar seleção")
                            }
                        }
                        if (localWatches.isNotEmpty()) {
                            TextButton(enabled = torquePids.isNotEmpty() && torqueExport == null, onClick = {
                                torqueExport = torqueCsv(torquePids, target)
                                exportTorque.launch("pids-renault-torque.csv")
                            }) { Text("Exportar para Torque") }
                            Text("${torquePids.size} de ${localWatches.size} parâmetros selecionados compatíveis",
                                style = MaterialTheme.typography.labelMedium)
                            if (torqueStatus.isNotBlank()) Text(torqueStatus)
                        }
                    }
                    if (page == 1) items(detail) { LoggerRow(it) }
                    if (page == 1 && faults?.isEmpty() == true) item { Text("Nenhuma falha retornada pelo módulo.") }
                    if (page == 1) items(faults.orEmpty()) { fault ->
                        var showDetails by remember(fault.code) { mutableStateOf(false) }
                        LoggerCard(Modifier.fillMaxWidth()) {
                          Column(Modifier.padding(LoggerSpace.medium)) {
                            Text(fault.label)
                            if (fault.code.length == 6 && ecu.faultDetails.isNotEmpty()) Box {
                                OutlinedButton(enabled = !reading && !clearing && !state.recording,
                                    onClick = { showDetails = true }) { Text("Consultar dados da falha") }
                                DropdownMenu(expanded = showDetails, onDismissRequest = { showDetails = false }) {
                                    ecu.faultDetails.forEach { template ->
                                        DropdownMenuItem(text = {
                                            Text(if (template.subFunction == 4) "Quadro congelado · ${template.name}" else template.name)
                                        }, onClick = {
                                            showDetails = false
                                            reading = true
                                            error = null
                                            detail = emptyList()
                                            scope.launch {
                                                try {
                                                    val query = template.request(fault.code)
                                                    val raw = model.readDdt(target, query)
                                                    detail = listOf("DTC ${fault.code} · ${query.requestHex}") +
                                                        decodeFaultDetail(ecu.reader, query, raw)
                                                    history = (listOf((listOf(Instant.now().toString()) + detail)
                                                        .joinToString("\n")) + history).take(12)
                                                    store.edit().putString(historyKey,
                                                        JsonArray(history.map { JsonPrimitive(it) }).toString()).apply()
                                                } catch (e: CancellationException) { throw e }
                                                catch (e: Exception) { error = e.message ?: "Falha ao consultar detalhe" }
                                                finally { reading = false }
                                            }
                                        })
                                    }
                                }
                            }
                          }
                        }
                    }
                    if (page == 1 && showHistory) items(history) { LoggerRow(it) }
                    if (page == 0) items(visible, key = { it.id }) { watch ->
                        val value = state.live[watch.id]
                        LoggerCard(Modifier.fillMaxWidth()) {
                        ListItem(headlineContent = { Text("${families[watch.id]} · " + (explainDdtItem(watch.field, DdtItemRole.Parameter).translation ?: watch.field)) },
                            supportingContent = {
                                Column {
                                    val measurement = watch.oxygenMeasurement()
                                    Text(measurement ?: watch.parameterGroup().label, style = MaterialTheme.typography.labelMedium)
                                    if (watch.id in selected) Text(value?.value?.let { formatMeasurement(it, value.unit,
                                        measurement == "Tensão da sonda") }
                                        ?: value?.quality ?: "Aguardando leitura")
                                }
                            },
                            trailingContent = { Switch(watch.id in selected, { model.toggleWatch(watch) }, enabled = !state.recording) },
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer))
                        }
                    }
                }
            }
    }
}
