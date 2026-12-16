package br.redlogger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal enum class DdtSection(val label: String, private val terms: Regex) {
    Tests("Testes", Regex("\\b(test\\w*|actuator\\w*|actionneur\\w*|atuador\\w*)\\b", RegexOption.IGNORE_CASE)),
    Resets("Resets", Regex("(?<![\\p{L}\\p{N}])(reset\\p{L}*|reinitial\\p{L}*|réinitial\\p{L}*|reinicial\\p{L}*|adaptation\\p{L}*|adaptação|apprentissage\\p{L}*)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE));

    fun matches(category: String, screen: DdtScreen): Boolean =
        terms.containsMatchIn("$category ${screen.name}") || screen.actions.any {
            terms.containsMatchIn(it.label) || it.requests.any(terms::containsMatchIn)
        }
}

@Composable
internal fun DdtLayoutExplorer(
    key: String,
    definition: DdtEntry?,
    open: suspend (String, String?) -> DdtWorkspace,
    connected: Boolean,
    readLive: suspend (DdtCanTarget, DdtRead) -> String,
    section: DdtSection? = null,
    configure: (@Composable (RenaultModule, List<DdtConfigurationChange>, () -> Unit) -> Unit)? = null
) {
    var show by remember(key) { mutableStateOf(false) }
    if (section == null) {
        Button(onClick = { show = true }, modifier = Modifier.fillMaxWidth()) { Text("Abrir telas DDT") }
    } else {
        LoggerRow(section.label, open = { show = true })
    }
    if (!show) return

    var workspace by remember(key, definition?.storageKey) { mutableStateOf<DdtWorkspace?>(null) }
    var error by remember(key, definition?.storageKey) { mutableStateOf<String?>(null) }
    var selected by remember(key) { mutableStateOf<DdtScreen?>(null) }
    var query by remember(key) { mutableStateOf("") }
    LaunchedEffect(key, definition?.storageKey) {
        try {
            workspace = open(key, definition?.storageKey)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "Falha ao abrir o layout"
        }
    }
    val goBack = { if (selected == null) show = false else selected = null }
    LoggerDialog(selected?.name ?: section?.label ?: "Telas DDT", definition?.ecu
        ?: "Associe uma definição JSON para decodificar os valores.",
        if (selected == null) "Módulo" else "Telas DDT", goBack, if (connected) "Conectado" else "Offline") {
                val loaded = workspace
                val screen = selected
                Box(Modifier.weight(1f)) {
                    if (loaded == null) {
                        Text(error ?: "Carregando layout…", Modifier.padding(vertical = LoggerSpace.medium))
                    } else if (screen == null) {
                        DdtScreenList(loaded, section, query, { query = it }, { selected = it })
                    } else {
                        key(screen.name) { DdtScreenContent(screen, loaded, DdtCanTarget.from(definition), connected, readLive, section, configure) }
                    }
                }
    }
}

@Composable
private fun DdtScreenList(
    workspace: DdtWorkspace,
    section: DdtSection?,
    query: String,
    changeQuery: (String) -> Unit,
    select: (DdtScreen) -> Unit
) {
    val groups = remember(workspace, section, query) {
        val term = query.trim()
        workspace.layout.categories.mapNotNull { category ->
            val screens = category.screens.mapNotNull(workspace.layout.screens::get).filter { screen ->
                (section == null || section.matches(category.name, screen)) &&
                    (screen.name.contains(term, ignoreCase = true) || category.name.contains(term, ignoreCase = true) ||
                        screen.actions.any { it.label.contains(term, ignoreCase = true) } ||
                        (screen.inputs + screen.displays).any { it.name.contains(term, ignoreCase = true) })
            }
            if (screens.isEmpty()) null else category.name to screens
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
        if (section == DdtSection.Resets) {
            Text("Procedimentos da definição DDT • consulta", color = MaterialTheme.colorScheme.primary)
        }
        OutlinedTextField(query, changeQuery, modifier = Modifier.fillMaxWidth(),
            label = { Text(if (section == DdtSection.Resets) "Buscar procedimento ou categoria" else "Buscar tela ou categoria") },
            singleLine = true)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(LoggerSpace.tight)) {
            if (groups.isEmpty()) item { Text("Nenhum resultado para esta seleção.") }
            for ((category, entries) in groups) {
                item {
                    Text(category, Modifier.padding(top = LoggerSpace.small),
                        style = MaterialTheme.typography.titleMedium)
                }
                items(entries, key = { "${category.length}:$category${it.name}" }) { entry ->
                    OutlinedCard(onClick = { select(entry) }, modifier = Modifier.fillMaxWidth()) {
                        ListItem(
                            headlineContent = { Text(entry.name) },
                            supportingContent = if (section == DdtSection.Resets) {
                                { Text(entry.actions.joinToString(" • ") { it.label }.ifBlank { "Detalhes do procedimento" },
                                    maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                            } else null,
                            trailingContent = { Text("›", color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.titleLarge) },
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DdtScreenContent(screen: DdtScreen, workspace: DdtWorkspace,
    target: DdtCanTarget?, connected: Boolean, readLive: suspend (DdtCanTarget, DdtRead) -> String,
    section: DdtSection? = null,
    configure: (@Composable (RenaultModule, List<DdtConfigurationChange>, () -> Unit) -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    var workshopAction by remember { mutableStateOf<DdtAction?>(null) }
    var fetching by remember { mutableStateOf(false) }
    var showCustomization by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<List<DdtConfigurationChange>?>(null) }
    var technical by remember { mutableStateOf(false) }
    val module = workspace.module
    val customization = remember(screen, workspace) {
        (screen.inputs.map { it.request } + screen.actions.flatMap { it.requests }).distinct()
            .mapNotNull { workspace.reader?.customization(it) }
    }
    val editable = remember(module, customization) {
        val requests = customization.associateBy { it.name }
        module?.configurations.orEmpty().filter { config ->
            requests[config.writeRequest]?.fields?.any { it.name == config.field } == true
        }
    }
    val hasSettings = section == null && customization.isNotEmpty()
    val chooseView = hasSettings && screen.displays.isNotEmpty()
    var showSettings by remember(screen, chooseView) { mutableStateOf(editable.isNotEmpty()) }
    var decimalRaw by remember { mutableStateOf(false) }
    val captures = remember { mutableStateMapOf<DdtRead, String>() }
    val liveCaptures = remember(target, connected) { mutableStateMapOf<DdtRead, String>() }
    if (showCustomization && customization.isNotEmpty()) {
        DdtCustomizationDialog(customization, module?.configurations.orEmpty(),
            currentCode = { field ->
                liveCaptures[field.read]?.let { raw ->
                    runCatching { field.rawValue(field.currentPayload(raw)).toString() }.getOrNull()
                }
            }, configure = if (connected && configure != null && module != null) {
                { changes -> draft = changes }
            } else null) {
            draft = null
            showCustomization = false
        }
    }
    val captured = captures.toMap()
    val showRawValues = technical && decimalRaw
    val responses = remember(captured, showRawValues) {
        val reader = workspace.reader
        if (reader == null) emptyMap() else captured.map { (request, raw) ->
            request.name to reader.decode(request, raw, showRawValues).associateBy(DdtReading::name)
        }.toMap()
    }
    var pending by remember { mutableStateOf<List<DdtRead>>(emptyList()) }
    var payload by remember { mutableStateOf("") }
    var decodeError by remember { mutableStateOf<String?>(null) }
    val initialNames = (screen.displays.map { it.request } + screen.startup).filter(String::isNotBlank).distinct()
    val screenReads = initialNames.mapNotNull(workspace::read)
    val visibleReads = (screenReads + editable.map { it.read }).distinct()
    val readActions = remember(screen, workspace) {
        screen.actions.mapNotNull { action ->
            action.steps.singleOrNull()?.takeIf { it.delayMs == 0L }
                ?.let { workspace.read(it.name) }?.let { action to it }
        }
    }
    var dumpStatus by remember { mutableStateOf("") }
    var dumpBusy by remember { mutableStateOf(false) }
    var readingScreen by remember { mutableStateOf(false) }
    var readingStatus by remember(target, connected) { mutableStateOf("") }
    fun refresh(reads: List<DdtRead>) {
        if (!connected || target == null || readingScreen || fetching || dumpBusy) return
        readingScreen = true
        readingStatus = ""
        scope.launch {
            try {
                var received = 0
                for (read in reads) {
                    liveCaptures.remove(read)
                    captures.remove(read)
                }
                for ((_, group) in reads.groupBy { it.requestHex }) {
                    val raw = try {
                        readLive(target, group.maxBy { it.minimum })
                    } catch (_: DdtNoResponse) {
                        continue
                    } catch (_: DdtResponseMismatch) {
                        continue
                    }
                    for (read in group) {
                        liveCaptures[read] = raw
                        captures[read] = raw
                        received++
                    }
                }
                readingStatus = when {
                    received == 0 -> "O módulo não retornou valores."
                    received < reads.size -> "Algumas leituras não responderam."
                    else -> ""
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                readingStatus = error.message ?: "Falha ao ler o módulo"
            } finally {
                readingScreen = false
            }
        }
    }
    val review = draft
    if (review != null && configure != null && module != null) {
        configure(module, review) {
            draft = null
            refresh(review.map { it.field.read }.distinct())
        }
    }
    val resolver = LocalContext.current.contentResolver
    val importDump = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            dumpBusy = true
            try {
                val dump = withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openInputStream(uri)).use { stream ->
                        parseDdtDump(stream.readBackupText())
                    }
                }
                val compatible = screenReads.mapNotNull { read ->
                    dump[read.requestHex]?.takeIf { it.length >= read.minimum * 2 }?.let { read to it }
                }.toMap()
                val changed = compatible.count { (read, raw) -> captures[read]?.let { it != raw } == true }
                captures.putAll(compatible)
                dumpStatus = "${compatible.size} respostas importadas · $changed diferentes das capturas anteriores"
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                dumpStatus = error.message ?: "Falha ao importar dump"
            } finally {
                dumpBusy = false
            }
        }
    }
    val exportDump = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            dumpBusy = true
            try {
                val text = encodeDdtDump(captures.toMap())
                require(text.isNotBlank()) { "Nenhuma resposta compatível para exportar" }
                withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }
                dumpStatus = "Dump exportado."
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                dumpStatus = error.message ?: "Falha ao exportar dump"
            } finally {
                dumpBusy = false
            }
        }
    }
    fun select(names: List<String>) {
        pending = names.mapNotNull(workspace::read)
        payload = ""
        decodeError = null
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = LoggerSpace.medium),
        verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
        if (section == null) item {
            Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                if (chooseView) LoggerTabs(listOf("Leituras", "Configurações"), if (showSettings) 1 else 0) {
                    showSettings = it == 1
                }
                if (visibleReads.isNotEmpty()) {
                    if (connected && target != null) {
                        Button(onClick = { refresh(visibleReads) }, enabled = !readingScreen && !fetching && !dumpBusy,
                            modifier = Modifier.fillMaxWidth()) {
                            Text(if (readingScreen) "Lendo módulo…" else if (liveCaptures.isEmpty()) "Ler valores da tela" else "Atualizar valores")
                        }
                    } else {
                        Text("Abra o módulo pela varredura com o adaptador conectado para ler os valores.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (readingScreen) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (readingStatus.isNotBlank()) Text(readingStatus)
            }
        }
        if (section == DdtSection.Resets) {
            item { Text("Selecione uma ação para simular o procedimento.",
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if ((technical || section != null) && screen.labels.isNotEmpty()) {
            items(screen.labels) { label ->
                Column {
                    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (explainDdtItem(label, DdtItemRole.Action).translation != null) DdtItemHelp(label, DdtItemRole.Action)
                }
            }
        }
        if (screen.displays.isNotEmpty() && (!chooseView || !showSettings)) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Parâmetros", style = MaterialTheme.typography.titleMedium)
                    if (technical) FilterChip(decimalRaw, { decimalRaw = !decimalRaw }, label = { Text("Decimal bruto") })
                }
            }
            items(screen.displays) { field ->
                val reading = responses[field.request]?.get(field.name)
                val translation = explainDdtItem(field.name, DdtItemRole.Parameter).translation
                LoggerCard(Modifier.fillMaxWidth()) {
                ListItem(headlineContent = { Text(if (technical) field.name else translation ?: field.name) },
                    supportingContent = if (technical) {{
                        DdtItemHelp(field.name, DdtItemRole.Parameter, workspace.reader?.fieldComment(field.name))
                    }} else null, trailingContent = {
                    Text(when {
                        reading?.value != null -> formatMeasurement(reading.value, reading.unit,
                            isOxygenVoltageField("${field.name} ${workspace.reader?.fieldComment(field.name).orEmpty()}", reading.unit))
                        workspace.read(field.request) == null -> "Indisponível"
                        responses.containsKey(field.request) -> "Sem valor"
                        else -> "—"
                    })
                }, colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer))
                }
            }
        }
        if (hasSettings && (!chooseView || showSettings)) {
            item { Text("Configurações", style = MaterialTheme.typography.titleMedium) }
            items(editable, key = { "configuration:${it.field}" }) { field ->
                val raw = liveCaptures[field.read]
                val stored = raw?.let { runCatching { field.currentPayload(it) }.getOrNull() }
                val code = stored?.let { field.rawValue(it).toString() }
                val toggle = field.toggle
                val status = when {
                    code == null -> "Valor ainda não lido"
                    code == toggle?.on?.toString() -> "Ligado"
                    code == toggle?.off?.toString() -> "Desligado"
                    else -> field.options.firstOrNull { it.code.toString() == code }?.label
                        ?: responses[field.read.name]?.get(field.field)?.let { "${it.value} ${it.unit}".trim() }
                        ?: "Valor lido"
                }
                val enabled = connected && configure != null && !readingScreen && !fetching && !dumpBusy
                LoggerCard(Modifier.fillMaxWidth()) {
                    ListItem(headlineContent = { Text(field.label) }, supportingContent = { Text(status) },
                        trailingContent = {
                            if (toggle != null && code in setOf(toggle.on.toString(), toggle.off.toString())) {
                                Switch(checked = code == toggle.on.toString(), enabled = enabled,
                                    modifier = Modifier.semantics { contentDescription = field.label },
                                    onCheckedChange = { on ->
                                        draft = listOf(DdtConfigurationChange(field,
                                            (if (on) toggle.on else toggle.off).toString()))
                                    })
                            } else if (toggle != null) {
                                TextButton(enabled = enabled, onClick = { refresh(listOf(field.read)) }) { Text("Ler") }
                            } else {
                                TextButton(enabled = enabled, onClick = {
                                    draft = listOf(DdtConfigurationChange(field, ""))
                                }) { Text("Editar") }
                            }
                        }, colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer))
                }
            }
            if (customization.isNotEmpty()) item {
                Button(enabled = !readingScreen && !fetching && !dumpBusy, onClick = { showCustomization = true },
                    modifier = Modifier.fillMaxWidth()) {
                    Text(if (editable.isEmpty()) "Prévia de configurações" else "Personalizar vários campos")
                }
            }
        }
        if (section == null && connected && target != null && readActions.isNotEmpty()) {
            items(readActions) { (action, read) ->
                val label = explainDdtItem(action.label, DdtItemRole.Action).translation ?: action.label
                OutlinedButton(onClick = { refresh(listOf(read)) }, enabled = !readingScreen && !fetching && !dumpBusy) {
                    Text(label)
                }
            }
        }
        item {
            FilledTonalButton(onClick = { technical = !technical }, modifier = Modifier.fillMaxWidth()) {
                Text(if (technical) "Ocultar ferramentas técnicas" else "Ferramentas técnicas")
            }
        }
        val readable = (screenReads + readActions.map { it.second }).distinct().map { it.name }
        if (technical && readable.isNotEmpty()) {
            item {
                Text("Capturas por requisição", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(enabled = !dumpBusy && !readingScreen, onClick = { importDump.launch(arrayOf("text/*", "application/octet-stream")) }) {
                    Text("Importar dump PyRen")
                }
                OutlinedButton(enabled = !dumpBusy && !readingScreen && captures.isNotEmpty(), onClick = { exportDump.launch("capturas-ddt.txt") }) {
                    Text("Exportar capturas")
                }
                if (connected && target != null && section != null) {
                    OutlinedButton(enabled = !dumpBusy && !fetching && !readingScreen,
                        onClick = { refresh(screenReads) }) { Text("Capturar leituras da tela") }
                    if (readingScreen) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (readingStatus.isNotBlank()) Text(readingStatus)
                }
                if (dumpStatus.isNotBlank()) Text(dumpStatus)
            }
            items(readable) { name ->
                val read = checkNotNull(workspace.read(name))
                OutlinedCard(onClick = { select(listOf(name)) }, modifier = Modifier.fillMaxWidth()) {
                    ListItem(headlineContent = { Text(name) }, supportingContent = {
                        Column {
                            DdtItemHelp(name, DdtItemRole.Capture)
                            TechnicalText(read.requestHex)
                        }
                    }, trailingContent = { Text("›", color = MaterialTheme.colorScheme.primary) })
                }
            }
        }
        if ((technical || section != null) && screen.actions.isNotEmpty()) {
            item { Text(if (section == DdtSection.Resets) "Ações do procedimento" else "Botões da definição", style = MaterialTheme.typography.titleMedium) }
            items(screen.actions) { action ->
                val canReview = workspace.eligible(action)
                val details: @Composable () -> Unit = {
                    Column {
                        DdtItemHelp(action.label, DdtItemRole.Action)
                        if (!canReview && section == null) Text("Execução indisponível nesta tela.")
                        if (canReview && section != null) {
                            TextButton(onClick = { select(action.requests) }) { Text("Abrir leituras") }
                        }
                    }
                }
                if (section != null) {
                    OutlinedCard(onClick = { workshopAction = action }, modifier = Modifier.fillMaxWidth()) {
                        ListItem(headlineContent = { Text(action.label) }, supportingContent = details)
                    }
                } else if (canReview) {
                    OutlinedCard(onClick = { select(action.requests) }, modifier = Modifier.fillMaxWidth()) {
                        ListItem(headlineContent = { Text(action.label) }, supportingContent = details)
                    }
                } else {
                    ListItem(headlineContent = { Text(action.label) }, supportingContent = details)
                }
            }
        }
        if (technical && screen.inputs.isNotEmpty()) {
            item { Text("Campos de configuração da definição", style = MaterialTheme.typography.titleMedium) }
            items(screen.inputs) { input ->
                val field = remember(workspace, input) { workspace.reader?.decimalInput(input) }
                val options = remember(workspace, input) { workspace.reader?.inputOptions(input).orEmpty() }
                Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.tight)) {
                    Text(input.name, style = MaterialTheme.typography.titleSmall)
                    DdtItemHelp(input.name, DdtItemRole.Input, workspace.reader?.fieldComment(input.name))
                    when {
                        options.isNotEmpty() -> ChoicePreview(input.name, options)
                        field != null -> DecimalPreview(input.name, field)
                        else -> Text("Prévia indisponível para este campo.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    workshopAction?.let { action ->
        WorkshopSimulationDialog(action, workspace.reader, { workshopAction = null })
    }
    val request = pending.firstOrNull() ?: return
    fun applyResponse(input: String) {
        runCatching { checkNotNull(workspace.reader).decode(request, input) }
            .onSuccess {
                captures[request] = input
                pending = pending.drop(1)
                payload = ""
                decodeError = null
            }
            .onFailure { decodeError = it.message ?: "Erro ao decodificar" }
    }
    AlertDialog(onDismissRequest = { if (!fetching) pending = emptyList() },
        title = { Text("Resposta capturada") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                Text(request.name)
                TechnicalText(request.requestHex)
                if (connected && target != null) {
                    TechnicalText("CAN ${target.tx} › ${target.rx}")
                    OutlinedButton(enabled = !fetching, onClick = {
                        fetching = true
                        decodeError = null
                        scope.launch {
                            try {
                                applyResponse(readLive(target, request))
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                decodeError = failure.message ?: "Falha na leitura pelo scanner"
                            } finally {
                                fetching = false
                            }
                        }
                    }) { Text(if (fetching) "Consultando…" else "Consultar scanner") }
                }
                OutlinedTextField(payload, { if (it.length <= 12000) payload = it },
                    label = { Text("Resposta hexadecimal") }, enabled = !fetching, minLines = 2, maxLines = 3,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                decodeError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = payload.isNotBlank() && !fetching, onClick = { applyResponse(payload) }) { Text("Aplicar resposta") }
        },
        dismissButton = { TextButton(enabled = !fetching, onClick = { pending = emptyList() }) { Text("Cancelar") } })
}


@Composable
private fun DecimalPreview(name: String, field: DdtDecimalField) {
    var value by androidx.compose.runtime.saveable.rememberSaveable(name) { mutableStateOf("") }
    val result = remember(value, field) {
        value.takeIf { it.isNotBlank() }?.let { runCatching { field.preview(it) } }
    }
    val error = result?.exceptionOrNull()
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= 128) value = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Valor decimal") },
        suffix = field.unit.takeIf(String::isNotBlank)?.let { unit -> { Text(unit) } },
        supportingText = {
            Text(error?.message ?: result?.getOrNull()?.let { "Valor bruto $it" }
                ?: "Prévia offline em decimal")
        },
        isError = error != null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true
    )
}
@Composable
private fun ChoicePreview(name: String, options: List<DdtValueOption>) {
    var expanded by remember { mutableStateOf(false) }
    var selected by remember(name, options) { mutableStateOf<DdtValueOption?>(null) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedCard(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            ListItem(
                headlineContent = { Text("Opção de configuração") },
                supportingContent = { Text(selected?.let { "Prévia: ${it.label} • código ${it.code}" } ?: "Selecionar uma opção para prévia") },
                trailingContent = { Text("▾", color = MaterialTheme.colorScheme.primary) }
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text("${option.label} · ${option.code}") }, onClick = {
                    selected = option
                    expanded = false
                })
            }
        }
    }
}
@Composable
internal fun DdtItemHelp(name: String, role: DdtItemRole, originalComment: String? = null) {
    val help = remember(name, role) { explainDdtItem(name, role) }
    Column {
        help.translation?.let {
            Text(it, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodyMedium)
        }
        Text(help.purpose, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
        if (help.translation == null && originalComment != null) {
            Text("Nota original: $originalComment", color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
