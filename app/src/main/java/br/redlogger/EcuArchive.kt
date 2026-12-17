package br.redlogger

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile

internal class EcuArchive(private val file: File) {
    private fun ZipFile.organizedEntries() = entries().asSequence()
        .filter { it.name.matches(Regex("[0-9]{2}_[^/]+/[^/]+/[^/]+\\.json(?:\\.layout)?")) }
        .groupBy { it.name.substringAfterLast('/') }

    private fun ZipFile.locate(name: String, organized: Map<String, List<java.util.zip.ZipEntry>>) =
        getEntry(name) ?: organized[name]?.singleOrNull()

    fun modules(): List<CatalogModule> = ZipFile(file).use { zip ->
        val index = Json.parseToJsonElement(zip.readEntry("db.json")).jsonObject
        val organized = zip.organizedEntries()
        index.mapNotNull { (name, value) ->
            if (!name.endsWith(".json", ignoreCase = true)) return@mapNotNull null
            val row = value as? JsonObject ?: return@mapNotNull null
            fun field(key: String) = (row[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
            CatalogModule(name, field("ecuname").ifBlank { name.removeSuffix(".json") },
                field("group").ifBlank { "Outros" }, field("protocol"), field("address"),
                zip.locate(name, organized) != null, zip.locate("$name.layout", organized) != null, row.ecuIdentities())
        }.sortedBy { it.name.lowercase() }.also { require(it.isNotEmpty()) { "Catálogo vazio" } }
    }

    fun injectionMatches(identity: RenaultIdentity): List<String> = ZipFile(file).use { zip ->
        val index = Json.parseToJsonElement(zip.readEntry("db.json")).jsonObject
        val organized = zip.organizedEntries()
        matchInjectionDefinitions(index, identity).filter { zip.locate(it, organized) != null }
    }

    suspend fun scanTargets(modules: List<CatalogModule>,
        protocol: ElmProtocol = ElmProtocol.CAN_11_500): List<EcuScanTarget> {
        val scanContext = currentCoroutineContext()
        return ZipFile(file).use { zip ->
            val organized = zip.organizedEntries()
            modules.asSequence()
                .filter { it.hasDefinition && it.protocol.equals("CAN", ignoreCase = true) }
                .mapNotNull { module ->
                    scanContext.ensureActive()
                    val entry = zip.locate(module.filename, organized) ?: return@mapNotNull null
                    val header = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { reader ->
                        val prefix = StringBuilder()
                        val buffer = CharArray(8192)
                        var result: JsonObject? = null
                        while (prefix.length < 131072) {
                            val count = reader.read(buffer)
                            if (count < 0) break
                            prefix.append(buffer, 0, count)
                            val metadata = obdHeader.find(prefix)?.groupValues?.get(1) ?: continue
                            result = runCatching { Json.parseToJsonElement(metadata).jsonObject }.getOrNull()
                            break
                        }
                        result
                    } ?: return@mapNotNull null
                    val target = catalogCanTarget(module, header, protocol) ?: return@mapNotNull null
                    target to module
                }
                .groupBy({ it.first }, { it.second })
                .map { (target, definitions) -> EcuScanTarget(target, definitions) }
                .sortedWith(compareBy<EcuScanTarget> { it.target != injectionCanTarget }.thenBy { it.target.tx }.thenBy { it.target.rx })
        }
    }

    private companion object {
        val obdHeader = Regex("""(?m)(?:^|[,{])\s*"obd"\s*:\s*(\{[^{}]{0,2048}\})""")
    }

    fun entry(name: String): String = ZipFile(file).use { it.readEntry(name) }

    private fun ZipFile.readEntry(name: String): String {
        val entry = getEntry(name) ?: locate(name, organizedEntries()) ?: error("Arquivo ausente no pacote: $name")
        val limit = 32 * 1024 * 1024
        require(entry.size in 0..limit.toLong()) { "Arquivo DDT acima do limite de tamanho" }
        return getInputStream(entry).use {
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val size = it.read(buffer)
                if (size < 0) break
                require(output.size() + size <= limit) { "Arquivo DDT acima do limite de tamanho" }
                output.write(buffer, 0, size)
            }
            output.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF")
        }
    }
}

private suspend fun installEcuArchive(context: Context, destination: File,
    write: suspend (java.io.OutputStream) -> Unit): List<CatalogModule> {
    val staging = File.createTempFile("ecu-", ".zip", context.filesDir)
    try {
        staging.outputStream().use { write(it) }
        val validated = EcuArchive(staging).modules()
        Files.move(staging.toPath(), destination.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        return validated
    } finally {
        staging.delete()
    }
}

@Composable
internal fun EcuCatalogScreen(model: LoggerModel, state: LoggerState, canScan: Boolean, readIdentity: suspend (DdtCanTarget, DdtRead) -> String) {
    val context = LocalContext.current
    val archiveFile = remember(context) { File(context.filesDir, "ecu-catalog.zip") }
    val archive = remember(archiveFile) { EcuArchive(archiveFile) }
    val scope = rememberCoroutineScope()
    val preferences = remember(context) { context.getSharedPreferences("ecu-catalog", Context.MODE_PRIVATE) }
    var favorites by remember(preferences) {
        mutableStateOf(preferences.getStringSet("favorite-module-files", emptySet()).orEmpty().toSet())
    }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    fun toggleFavorite(filename: String) {
        val updated = if (filename in favorites) favorites - filename else favorites + filename
        preferences.edit().putStringSet("favorite-module-files", updated).apply()
        favorites = updated
    }
    var modules by remember { mutableStateOf(emptyList<CatalogModule>()) }
    var selected by remember { mutableStateOf<CatalogModule?>(null) }
    var busy by remember { mutableStateOf(archiveFile.isFile) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var group by remember { mutableStateOf<String?>(null) }
    var groupMenu by remember { mutableStateOf(false) }
    var scanTask by remember { mutableStateOf<Job?>(null) }
    val scanning = scanTask != null
    var scanLabel by remember { mutableStateOf<String?>(null) }
    var scanStatus by remember { mutableStateOf<String?>(null) }
    var scanProgress by remember { mutableIntStateOf(0) }
    var scanCount by remember { mutableIntStateOf(0) }
    var skippedDefinitions by remember { mutableIntStateOf(0) }
    val scanResults = state.scans
    var showResults by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var candidates by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(canScan) {
        if (!canScan && scanTask != null) {
            scanTask?.cancel()
            scanStatus = "Varredura interrompida. Verifique a conexão Bluetooth."
        }
    }
    var expandedGroups by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val catalog = remember(modules) { includeUnavailableModules(modules) }
    val groups = remember(catalog) { catalog.map { it.category }.distinct().sorted() }
    val visible = remember(catalog, query, group, favoritesOnly, favorites, candidates) {
        catalog.filter { entry ->
            (candidates?.contains(entry.filename) != false) &&
                (!favoritesOnly || entry.filename in favorites) &&
                (group == null || entry.category == group) &&
                listOf(entry.name, entry.filename, entry.category, entry.group, entry.address, entry.protocol)
                    .any { it.contains(query.trim(), ignoreCase = true) }
        }
    }
    LaunchedEffect(archiveFile) {
        if (!archiveFile.isFile) return@LaunchedEffect
        try {
            modules = withContext(Dispatchers.IO) { archive.modules() }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            error = failure.message
        } finally {
            busy = false
        }
    }
    var showPrivate by remember { mutableStateOf(false) }
    fun replaceCatalog(write: suspend (java.io.OutputStream) -> Unit) {
        if (!busy && !scanning && !state.recording) {
            busy = true
            error = null
            scope.launch {
                try {
                    modules = withContext(Dispatchers.IO) { installEcuArchive(context, archiveFile, write) }
                    selected = null
                    group = null
                    model.clearRenault()
                    scanLabel = null
                    scanStatus = null
                    scanCount = 0
                    skippedDefinitions = 0
                    candidates = null
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    error = failure.message ?: "Falha ao importar o catálogo"
                } finally {
                    busy = false
                }
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) replaceCatalog { output ->
            val input = context.contentResolver.openInputStream(uri) ?: error("ZIP indisponível")
            input.use { it.copyTo(output) }
        }
    }
    if (showPrivate) PrivateEcuDialog(onClose = { showPrivate = false }) { password ->
        showPrivate = false
        replaceCatalog { output -> downloadEcuCatalog(password, output) }
    }
    val sections = remember(visible) { visible.groupBy(CatalogModule::category).toSortedMap().mapValues { (_, rows) ->
        rows.groupBy(CatalogModule::group).toSortedMap()
    } }
    val matchedFiles = remember(scanResults) {
        scanResults.flatMap(EcuScanResult::matches).map(CatalogModule::filename).toSet()
    }

    fun scan(category: String?) {
        if (scanning || busy || !canScan || modules.isEmpty()) return
        val scopeModules = catalog.filter { category == null || it.category == category }
        scanLabel = category?.let(::ecuCategoryLabel) ?: "Todos os módulos"
        scanProgress = 0
        scanStatus = "Preparando endereços do catálogo…"
        scanCount = 0
        skippedDefinitions = 0
        if (category == null) model.clearRenault()
        candidates = null
        scanTask = scope.launch {
            try {
                val targets = withContext(Dispatchers.IO) { archive.scanTargets(catalog, state.protocol)
                    .filter { target -> target.modules.any { it in scopeModules } } }
                scanCount = targets.size
                val scannedFiles = targets.flatMap(EcuScanTarget::modules).map(CatalogModule::filename).toSet()
                skippedDefinitions = scopeModules.count { it.filename !in scannedFiles }
                if (targets.isEmpty()) {
                    scanStatus = "Nenhum endereço CAN compatível nesta seleção."
                    return@launch
                }
                var completed = 0
                for (target in targets) {
                    scanStatus = "Consultando CAN ${target.target.tx} → ${target.target.rx}"
                    model.identifyModule(target)
                    completed++
                    scanProgress = completed
                }
                scanStatus = "Varredura concluída"
            } catch (cancelled: CancellationException) {
                if (scanStatus?.startsWith("Varredura interrompida") != true) scanStatus = "Varredura cancelada"
                throw cancelled
            } catch (failure: Exception) {
                scanStatus = "Varredura interrompida: ${failure.message ?: "falha na consulta"}"
            } finally {
                scanTask = null
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(LoggerSpace.medium),
        verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)
    ) {
        item {
            ScreenHeading("Módulos eletrônicos", "Base Renault DDT · ${catalog.size} entradas")
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                label = { Text("Buscar módulo, sigla ou protocolo") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }, singleLine = true)
            LoggerTabs(listOf("Categorias", "Favoritos"), if (favoritesOnly) 1 else 0) { favoritesOnly = it == 1 }
            Box {
                TextButton(onClick = { groupMenu = true }) { Text(group?.let(::ecuCategoryLabel) ?: "Todas as categorias") }
                DropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                    (listOf(null) + groups).forEach { category ->
                        DropdownMenuItem(text = { Text(category?.let(::ecuCategoryLabel) ?: "Todas as categorias") },
                            onClick = { group = category; groupMenu = false })
                    }
                }
            }
            if (candidates != null) TextButton(onClick = { candidates = null }) { Text("Limpar candidatos da varredura") }
            if (visible.isEmpty()) Text(if (favoritesOnly && favorites.isEmpty())
                "Marque um módulo com a estrela para encontrá-lo aqui."
            else "Nenhum módulo corresponde aos filtros.")
        }
        item {
            OutlinedCard(modifier = Modifier.fillMaxWidth(), colors = dashboardCardColors()) {
                Column(Modifier.padding(LoggerSpace.medium), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    Text("Varredura de ECUs", style = MaterialTheme.typography.titleMedium)
                    Text("Somente leitura • CAN de 11 bits", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (scanning) {
                        if (scanCount == 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { scanProgress.toFloat() / scanCount }, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { scanTask?.cancel() }) { Text("Cancelar varredura") }
                    } else {
                        Button(enabled = canScan && !busy && modules.isNotEmpty(), onClick = { scan(null) },
                            modifier = Modifier.fillMaxWidth()) {
                            Text("Varrer módulos")
                        }
                        OutlinedButton(enabled = canScan && !busy && modules.isNotEmpty() && group != null,
                            onClick = { group?.let(::scan) }) { Text("Varrer categoria selecionada") }
                    }
                    if (modules.isEmpty()) Text("Importe o ECU.zip para obter os endereços CAN.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else if (!canScan && !scanning) Text("Conecte o scanner Bluetooth e encerre a gravação para varrer.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else if (group == null && !scanning) Text("Escolha uma categoria para varrer apenas aquele grupo.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    scanLabel?.let { Text(it, style = MaterialTheme.typography.labelLarge) }
                    scanStatus?.let { Text(it) }
                    if (scanCount > 0) Text("$scanProgress de $scanCount endereços consultados")
                    if (skippedDefinitions > 0) Text("$skippedDefinitions definições sem endereço compatível ou sem arquivo.")
                    if (scanResults.isNotEmpty() && !scanning) TextButton(onClick = { showResults = true }) { Text("Ver resultados") }
                }
            }
        }
            sections.forEach { (category, subcategories) ->
                val entries = subcategories.values.flatten()
                val open = category in expanded || group == category || query.isNotBlank() || favoritesOnly || candidates != null
                item(key = "category:$category") {
                    OutlinedCard(onClick = {
                        expanded = if (category in expanded) expanded - category else expanded + category
                    }, modifier = Modifier.fillMaxWidth(), colors = dashboardCardColors()) {
                        ListItem(
                            headlineContent = { Text(ecuCategoryLabel(category), style = MaterialTheme.typography.titleMedium) },
                            supportingContent = { Text("${entries.count { it.available }} disponíveis de ${entries.size}") },
                            trailingContent = { Text(if (open) "▾" else "›", color = MaterialTheme.colorScheme.primary) },
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                        )
                    }
                }
                if (open) subcategories.forEach { (subcategory, modulesInGroup) ->
                    val groupKey = "subcategory:$category:$subcategory"
                    val subgroupOpen = groupKey in expandedGroups || query.isNotBlank() || favoritesOnly || candidates != null
                    item(key = groupKey) {
                        TextButton(onClick = {
                            expandedGroups = if (groupKey in expandedGroups) expandedGroups - groupKey else expandedGroups + groupKey
                        }, modifier = Modifier.padding(start = LoggerSpace.medium)) {
                            Text("${if (subgroupOpen) "▾" else "▸"} $subcategory · ${modulesInGroup.size}")
                        }
                    }
                    if (subgroupOpen) items(modulesInGroup, key = { it.filename }) { entry ->
                OutlinedCard(onClick = { selected = entry }, enabled = !busy && !scanning && (entry.available || entry.filename in matchedFiles),
                    modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        leadingContent = {
                            Surface(shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.primaryContainer) {
                                Icon(Icons.Default.Info, contentDescription = null,
                                    modifier = Modifier.padding(LoggerSpace.small),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        },
                        headlineContent = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            Column {
                                Text(entry.group, color = MaterialTheme.colorScheme.secondary)
                                val addressing = listOf(entry.protocol, entry.address).filter(String::isNotBlank).joinToString(" • ")
                                if (addressing.isNotBlank()) TechnicalText(addressing)
                                if (!entry.available && entry.filename !in matchedFiles) {
                                    val reason = if (!entry.hasDefinition) "Sem arquivo de definição" else "Sem arquivo de layout"
                                    Text("Indisponível · $reason", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } else if (entry.filename in matchedFiles) {
                                    Text("Encontrado na varredura", color = MaterialTheme.colorScheme.tertiary)
                                }
                            }
                        },
                        trailingContent = {
                            val favorite = entry.filename in favorites
                            val label = if (favorite) "Remover ${entry.name} dos favoritos" else "Favoritar ${entry.name}"
                            IconToggleButton(checked = favorite, enabled = !busy && entry.available,
                                onCheckedChange = { toggleFavorite(entry.filename) },
                                modifier = Modifier.semantics { contentDescription = label }) {
                                Text(if (favorite) "★" else "☆",
                                    color = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.titleLarge)
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                    )
                }
            }
        }
            }
        item {
            Text("Base de dados ECU", style = MaterialTheme.typography.titleMedium)
            Button(onClick = { showPrivate = true }, enabled = !busy && !scanning && !state.recording,
                modifier = Modifier.fillMaxWidth()) { Text("Baixar base ECU") }
            OutlinedButton(onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream")) },
                enabled = !busy && !scanning && !state.recording, modifier = Modifier.fillMaxWidth()) {
                Text(if (archiveFile.isFile) "Substituir arquivo ZIP" else "Importar arquivo ZIP")
            }
        }
    }

    if (showResults) {
        LoggerDialog("Resultados da varredura", state.protocol.label, "ECUs", { showResults = false },
            if (canScan) "Conectado" else "Offline") {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                            DashboardMetric("Identificados", scanResults.count { it.matches.isNotEmpty() }.toDouble(),
                                "ECUs", Modifier.weight(1f))
                            DashboardMetric("Sem identificação", scanResults.count { it.identity == null }.toDouble(),
                                "endereços", Modifier.weight(1f))
                        }
                    }
                    items(scanResults, key = { "${it.target.target.tx}/${it.target.target.rx}" }) { result ->
                        val address = result.target.target
                        val open: (() -> Unit)? = if (result.matches.isEmpty()) null else {
                                    {
                                        if (result.matches.size == 1) selected = result.matches.single()
                                        group = null
                                        favoritesOnly = false
                                        query = ""
                                        candidates = result.matches.map { it.filename }.toSet()
                                        showResults = false
                                    }
                        }
                        val title = result.matches.singleOrNull()?.name
                            ?: result.target.modules.map { it.group }.distinct().joinToString(" · ")
                        val info = result.identity?.let { "Diag ${it.diagnosticVersion} · ${it.supplier} · SW ${it.software} · ${it.version}" }
                        LoggerRow(title, listOfNotNull("CAN ${address.tx} → ${address.rx}", result.message, info)
                            .joinToString(" · "), open = open)
                    }
                }
        }
    }

    selected?.let { entry ->
        val target = scanResults.singleOrNull { result -> result.matches.any { it.filename == entry.filename } }?.target?.target
        LoggerDialog(entry.name, target?.let { "${entry.group} · CAN ${it.tx} → ${it.rx}" } ?: entry.group,
            "ECUs", { selected = null }, if (target != null && canScan) "Conectado" else "Offline") {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    val matched = entry.filename in matchedFiles
                    LoggerNotice(if (matched) "ECU confirmada" else "Consulta do catálogo",
                        if (matched) "Identificação correspondente à varredura."
                        else "Abra o resultado da varredura para consultar o módulo no veículo.")
                    Text("Diagnóstico do módulo", style = MaterialTheme.typography.titleMedium)
                    if (entry.hasLayout) for (section in listOf(null) + DdtSection.entries) {
                        key(section) {
                            DdtLayoutExplorer(
                                key = entry.filename + ".layout",
                                definition = DdtEntry(entry.filename, entry.group, ecu = entry.name, protocol = entry.protocol, tx = target?.tx, rx = target?.rx),
                                open = { layout, _ ->
                                    withContext(Dispatchers.IO) {
                                        val rawDefinition = archive.entry(entry.filename)
                                        val definition = Json.parseToJsonElement(rawDefinition).jsonObject
                                        val screens = Json.parseToJsonElement(archive.entry(layout)).jsonObject
                                        val module = target?.takeIf { address ->
                                            val obd = definition["obd"] as? JsonObject
                                            obd != null && catalogCanTarget(entry, obd, state.protocol) == address &&
                                                scanResults.any { result -> result.target.target == address &&
                                                    result.identity != null && result.matches.singleOrNull() == entry }
                                        }?.let { RenaultModule(entry, it, definition, definitionDigest(rawDefinition)) }
                                        DdtWorkspace(parseDdtLayout(screens), module?.reader ?: DdtReader(definition), module)
                                    }
                                },
                                connected = canScan && target != null,
                                readLive = readIdentity,
                                section = section,
                                maintenance = { ecu, layout ->
                                    val profiles = remember(context) {
                                        VehicleProfiles(context.getSharedPreferences("ren-vehicle-profiles", 0))
                                    }
                                    val vehicle = remember(ecu) { profiles.selected(profiles.load()) }
                                    val store = remember(context) { context.getSharedPreferences("ren-module-fault-history", 0) }
                                    val historyKey = moduleHistoryKey(vehicle.id, entry.filename, ecu.target)
                                    val ready = canScan && state.protocol == ElmProtocol.CAN_11_500 &&
                                        state.scans.any { it.target.target == ecu.target && it.matches.singleOrNull() == entry }
                                    MaintenanceMenu(ecu, layout, model, ready) { appendModuleHistory(store, historyKey, it) }
                                },
                                configure = { ecu, changes, close ->
                                    val scan = state.scans.singleOrNull {
                                        it.target.target == ecu.target && it.matches.singleOrNull() == entry
                                    }
                                    val profiles = remember(context) {
                                        VehicleProfiles(context.getSharedPreferences("ren-vehicle-profiles", 0))
                                    }
                                    val vehicle = profiles.selected(profiles.load())
                                    val history = remember(context) {
                                        context.getSharedPreferences("ren-module-fault-history", 0)
                                    }
                                    val historyKey = moduleHistoryKey(vehicle.id, entry.filename, ecu.target)
                                    val audit: (String) -> Unit = { appendModuleHistory(history, historyKey, it) }
                                    DdtConfigurationBatchDialog(ecu, changes, canScan && scan?.identity != null, model, audit, close)
                                }
                            )
                        }
                    }
                    if (target != null) {
                        ModuleDiagnostics(entry, target, archive, model, state)
                    }
                    if (entry.hasDefinition) ModuleBackupDialog(entry, archive, model, state, canScan)
                }
        }
    }
}
