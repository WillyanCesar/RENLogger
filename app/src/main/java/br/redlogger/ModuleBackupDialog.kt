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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

private data class BackupDefinition(val reader: DdtReader, val digest: String, val configurationReads: List<DdtRead>)

@Composable
internal fun ModuleBackupDialog(entry: CatalogModule, archive: EcuArchive, model: LoggerModel,
    state: LoggerState, canCapture: Boolean) {
    var open by remember(entry.filename) { mutableStateOf(false) }
    LoggerRow("Backup e histórico", "Capturas e operações do módulo", open = { open = true })
    if (!open) return
    ModuleBackupContent(entry, archive, model, state, canCapture) { open = false }
}

@Composable
private fun ModuleBackupContent(entry: CatalogModule, archive: EcuArchive, model: LoggerModel,
    state: LoggerState, canCapture: Boolean, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resolver = context.contentResolver
    val vehicle = remember {
        val profiles = VehicleProfiles(context.getSharedPreferences("ren-vehicle-profiles", 0))
        profiles.selected(profiles.load())
    }
    var definition by remember { mutableStateOf<BackupDefinition?>(null) }
    var base by remember { mutableStateOf<ModuleBackup?>(null) }
    var next by remember { mutableStateOf<ModuleBackup?>(null) }
    var importBase by remember { mutableStateOf(true) }
    var exporting by remember { mutableStateOf<ModuleBackup?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var review by remember { mutableStateOf<List<BackupReadingChange>>(emptyList()) }
    var reviewError by remember { mutableStateOf("") }

    LaunchedEffect(entry.filename, archive) {
        try {
            definition = withContext(Dispatchers.IO) {
                val text = archive.entry(entry.filename)
                val reader = DdtReader(Json.parseToJsonElement(text).jsonObject)
                val reads = (reader.displayConfigurations() + reader.displayConfigurations(body = true))
                    .map(DdtConfiguration::read).distinctBy(DdtRead::requestHex)
                BackupDefinition(reader, definitionDigest(text), reads)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { status = e.message ?: "Falha ao abrir definição" }
    }
    LaunchedEffect(definition, base, next) {
        val reader = definition?.reader ?: return@LaunchedEffect
        val first = base ?: next ?: return@LaunchedEffect
        review = emptyList()
        reviewError = ""
        try {
            review = withContext(Dispatchers.Default) { reviewBackups(reader, first, if (base != null) next else null) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { reviewError = e.message ?: "Não foi possível comparar os backups" }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val expected = definition?.digest
        if (uri != null && expected != null) scope.launch {
            busy = true
            try {
                val backup = withContext(Dispatchers.IO) {
                    val text = requireNotNull(resolver.openInputStream(uri)).use { it.readBackupText() }
                    parseModuleBackup(text)
                }
                require(backup.identity.definition == entry.filename && backup.identity.sha256 == expected) {
                    "O backup foi criado com outra definição DDT"
                }
                if (importBase) base = backup else next = backup
                status = "Backup carregado."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = e.message ?: "Falha ao carregar backup" }
            finally { busy = false }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val backup = exporting
        exporting = null
        if (uri != null && backup != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    val encoded = backup.encode().toByteArray(Charsets.UTF_8)
                    require(encoded.size <= 2 * 1024 * 1024) { "Backup acima do limite de 2 MB" }
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(encoded) }
                }
                status = "Backup salvo."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = e.message ?: "Falha ao salvar backup" }
            finally { busy = false }
        }
    }
    val scanned = state.scans.singleOrNull { entry in it.matches }
    val target = scanned?.target?.target
    val identity = scanned?.identity
    val selected = state.watches.asSequence().filter { it.ecu.module == entry && it.ecu.target == target }
        .map { it.read }.distinctBy { it.requestHex }.take(101).toList()

    fun capture(asBase: Boolean, requests: List<DdtRead> = selected) {
        val destination = target ?: return
        val ecu = identity ?: return
        val digest = definition?.digest ?: return
        if (!canCapture || requests.size !in 1..100 || busy) return
        busy = true
        val responses = linkedMapOf<String, String>()
        val created = Instant.now()
        scope.launch {
            var captureError: String? = null
            try {
                requests.forEachIndexed { index, request ->
                    status = "Lendo ${index + 1} de ${requests.size}"
                    val response = try { model.readDdt(destination, request) }
                    catch (_: DdtNoResponse) { return@forEachIndexed }
                    catch (_: DdtResponseMismatch) { return@forEachIndexed }
                    if (response.length >= request.minimum * 2) responses[request.requestHex] = response
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { captureError = e.message ?: "Captura interrompida" }
            finally { busy = false }
            if (responses.isNotEmpty()) {
                val backup = ModuleBackup(ModuleBackupIdentity(vehicle.id, entry.filename, digest, destination, ecu),
                    created, requests.size, responses.toMap(), state.vin.takeIf(::validBackupVin))
                if (asBase) base = backup else next = backup
            }
            status = listOfNotNull("${responses.size} de ${requests.size} respostas capturadas", captureError)
                .joinToString(" · ")
        }
    }

    val history = target?.let { address ->
        remember(vehicle.id, entry.filename, address) {
            readModuleHistory(context.getSharedPreferences("ren-module-fault-history", 0),
                moduleHistoryKey(vehicle.id, entry.filename, address))
        }
    }.orEmpty()
    LoggerDialog("Backup e histórico", entry.name, "Módulo", { if (!busy) close() }) {
            Column(Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                val ready = definition != null && !busy
                val live = ready && canCapture && target != null && identity != null && selected.size in 1..100
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    item { Text("Backup do módulo", style = MaterialTheme.typography.titleMedium) }
                    item {
                        val registers = definition?.configurationReads.orEmpty()
                        TextButton(enabled = ready && canCapture && scanned?.matches?.size == 1 &&
                            identity != null && registers.size in 1..100,
                            onClick = { capture(true, registers) }) { Text("Capturar registros de configuração") }
                        TextButton(enabled = ready, onClick = {
                            val digest = definition?.digest ?: return@TextButton
                            scope.launch {
                                busy = true
                                try {
                                    val saved = model.lastAutomaticBackup(vehicle.id, entry.filename, digest)
                                    if (saved != null) base = saved
                                    status = if (saved == null) "Nenhum backup automático neste módulo."
                                        else "Backup automático aberto no espaço A."
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    status = failure.message ?: "Falha ao abrir backup automático"
                                } finally {
                                    busy = false
                                }
                            }
                        }) { Text("Abrir último backup automático") }
                    }
                    listOf("A" to base, "B" to next).forEach { (slot, backup) ->
                        item(key = slot) {
                            val first = slot == "A"
                            HorizontalDivider()
                            Text("Backup $slot", style = MaterialTheme.typography.titleMedium)
                            if (backup != null) {
                                backup.vin?.let { Text("VIN $it") }
                                Text("${backup.created} · ${backup.responses.size}/${backup.requested} respostas")
                                Text("${backup.identity.vehicleId} · ${backup.identity.ecu.software} · CAN " +
                                    "${backup.identity.target.tx}/${backup.identity.target.rx}")
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                                TextButton(enabled = ready, onClick = {
                                    importBase = first
                                    openBackup.launch(arrayOf("application/json", "application/octet-stream", "text/*"))
                                }) { Text("Abrir") }
                                TextButton(enabled = live, onClick = { capture(first) }) { Text("Capturar") }
                                TextButton(enabled = ready && backup != null, onClick = {
                                    exporting = backup
                                    export.launch("backup-ddt-${slot.lowercase()}.json")
                                }) { Text("Salvar") }
                            }
                        }
                    }
                    item {
                        if (status.isNotBlank()) Text(status)
                        if (canCapture && selected.isEmpty()) Text("Selecione parâmetros em Parâmetros e falhas para capturar.")
                        if (selected.size > 100) Text("Selecione até 100 requisições para cada captura.")
                        if (reviewError.isNotBlank()) Text(reviewError, color = MaterialTheme.colorScheme.error)
                        else if (base != null || next != null) Text(
                            if (base != null && next != null) "Diferenças nas respostas capturadas" else "Valores capturados",
                            style = MaterialTheme.typography.titleMedium)
                    }
                    items(review) { change ->
                        ListItem(headlineContent = { Text(change.label) }, supportingContent = {
                            val first = change.before ?: "Sem leitura"
                            if (base != null && next != null) Text("A $first · B ${change.after ?: "Sem leitura"}")
                            else Text(first)
                        })
                    }
                    if (base != null && next != null && review.isEmpty() && reviewError.isBlank()) {
                        item { Text("Nenhuma diferença encontrada.") }
                    }
                    if (history.isNotEmpty()) item { Text("Histórico de operações", style = MaterialTheme.typography.titleMedium) }
                    items(history) { event -> LoggerRow(event.substringBefore('\n'), event.substringAfter('\n', "")) }
                }
            }
    }
}
