package br.redlogger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.launch
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal enum class DdtSection(val label: String, private val terms: Regex) {
    Tests("Testes", Regex("\\b(test\\w*|actuator\\w*|actionneur\\w*|atuador\\w*)\\b", RegexOption.IGNORE_CASE)),
    Resets("Resets", Regex("\\b(reset\\w*|reinitial\\w*|réinitial\\w*|adaptation\\w*|apprentissage\\w*)\\b", RegexOption.IGNORE_CASE));

    fun matches(category: String, name: String): Boolean = terms.containsMatchIn("$category $name")
}

@Composable
internal fun DdtLayoutExplorer(
    key: String,
    definition: DdtEntry?,
    open: suspend (String, String?) -> DdtWorkspace,
    connected: Boolean,
    readLive: suspend (DdtCanTarget, DdtRead) -> String,
    section: DdtSection? = null
) {
    var show by remember(key) { mutableStateOf(false) }
    TextButton(onClick = { show = true }) { Text(section?.label ?: "Abrir telas DDT") }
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
    Dialog(onDismissRequest = goBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize().safeDrawingPadding(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(LoggerSpace.medium)) {
                Text(selected?.name ?: section?.label ?: "Telas DDT", style = MaterialTheme.typography.headlineSmall)
                Text(definition?.ecu ?: "Importe a definição JSON com o mesmo nome do layout para decodificar valores.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                val loaded = workspace
                val screen = selected
                Box(Modifier.weight(1f)) {
                    if (loaded == null) {
                        Text(error ?: "Carregando layout…", Modifier.padding(vertical = LoggerSpace.medium))
                    } else if (screen == null) {
                        Column {
                            OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(),
                                label = { Text("Buscar tela ou categoria") }, singleLine = true)
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(LoggerSpace.tight)) {
                                if (section != null && loaded.layout.categories.none { category ->
                                        category.screens.any { section.matches(category.name, it) }
                                    }) {
                                    item { Text("Nenhuma tela correspondente encontrada pelos nomes do layout.") }
                                }
                                for (category in loaded.layout.categories) {
                                    val entries = category.screens.filter {
                                        (section == null || section.matches(category.name, it)) &&
                                            (it.contains(query.trim(), true) || category.name.contains(query.trim(), true))
                                    }
                                    if (entries.isEmpty()) continue
                                    item { Text(category.name, Modifier.padding(top = LoggerSpace.medium),
                                        style = MaterialTheme.typography.titleMedium) }
                                    items(entries) { name ->
                                        TextButton(onClick = { selected = loaded.layout.screens[name] }) { Text(name) }
                                    }
                                }
                            }
                        }
                    } else {
                        key(screen.name) { DdtScreenContent(screen, loaded, DdtCanTarget.from(definition), connected, readLive) }
                    }
                }
                HorizontalDivider()
                TextButton(onClick = goBack) { Text(if (screen == null) "Fechar" else "Voltar às telas") }
            }
        }
    }
}

@Composable
private fun DdtScreenContent(screen: DdtScreen, workspace: DdtWorkspace,
    target: DdtCanTarget?, connected: Boolean, readLive: suspend (DdtCanTarget, DdtRead) -> String,
    section: DdtSection? = null
) {
    val scope = rememberCoroutineScope()
    var fetching by remember { mutableStateOf(false) }
    val responses = remember { mutableStateMapOf<String, Map<String, DdtReading>>() }
    var pending by remember { mutableStateOf<List<DdtRead>>(emptyList()) }
    var payload by remember { mutableStateOf("") }
    var decodeError by remember { mutableStateOf<String?>(null) }
    val initialNames = (screen.displays.map { it.request } + screen.startup).filter(String::isNotBlank).distinct()
    fun select(names: List<String>) {
        pending = names.mapNotNull(workspace::read)
        payload = ""
        decodeError = null
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = LoggerSpace.medium),
        verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
        item { Text("Leitura de parâmetros DDT", style = MaterialTheme.typography.titleMedium) }
        if (screen.labels.isNotEmpty()) {
            item { Text(screen.labels.joinToString("\n"), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (screen.displays.isNotEmpty()) {
            item { Text("Parâmetros", style = MaterialTheme.typography.titleMedium) }
            items(screen.displays) { field ->
                val reading = responses[field.request]?.get(field.name)
                ListItem(headlineContent = { Text(field.name) }, supportingContent = {
                    Text(field.request.ifBlank { "Requisição ausente no layout" })
                }, trailingContent = {
                    Text(when {
                        reading?.value != null -> "${reading.value} ${reading.unit}".trimEnd()
                        workspace.read(field.request) == null -> "Indisponível"
                        responses.containsKey(field.request) -> "Sem valor"
                        else -> "Sem captura"
                    })
                })
            }
        }
        val readable = initialNames.filter { workspace.read(it) != null }
        if (readable.isNotEmpty()) {
            item { Text("Capturas por requisição", style = MaterialTheme.typography.titleMedium) }
            items(readable) { name ->
                val read = checkNotNull(workspace.read(name))
                OutlinedButton(onClick = { select(listOf(name)) }) { Text("${read.requestHex} · $name") }
            }
        }
        if (screen.actions.isNotEmpty()) {
            item { Text("Botões da definição", style = MaterialTheme.typography.titleMedium) }
            items(screen.actions) { action ->
                val canReview = workspace.eligible(action)
                if (canReview) {
                    OutlinedButton(onClick = { select(action.requests) }) { Text(action.label) }
                } else {
                    ListItem(headlineContent = { Text(action.label) },
                        supportingContent = { Text("Ação indisponível no modo offline") })
                }
            }
        }
        if (screen.inputs.isNotEmpty()) {
            item { Text("Campos de configuração da definição", style = MaterialTheme.typography.titleMedium) }
            items(screen.inputs) { input ->
                val field = remember(workspace, input) { workspace.reader?.decimalInput(input) }
                if (field != null) {
                    DecimalPreview(input.name, field)
                } else {
                    ListItem(headlineContent = { Text(input.name) },
                        supportingContent = { Text("Edição indisponível no modo offline") })
                }
            }
        }
    }
    val request = pending.firstOrNull() ?: return
    fun applyResponse(input: String) {
        runCatching { checkNotNull(workspace.reader).decode(request, input) }
            .onSuccess {
                responses[request.name] = it.associateBy(DdtReading::name)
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
        label = { Text(name) },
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