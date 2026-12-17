package br.redlogger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun QuickFunctionsList(workspace: DdtWorkspace, key: String, connected: Boolean,
    readLive: suspend (DdtCanTarget, DdtRead) -> String,
    configure: (@Composable (RenaultModule, List<DdtConfigurationChange>, (Boolean) -> Unit) -> Unit)?) {
    val reader = workspace.reader
    if (reader == null) {
        Text("Associe a definição JSON deste módulo para localizar as funções.")
        return
    }
    val module = workspace.module
    val active = connected && module != null
    val prefs = LocalContext.current.getSharedPreferences("ren-quick-functions", 0)
    var favorites by remember(key) { mutableStateOf(prefs.getStringSet(key, emptySet()).orEmpty().toSet()) }
    var favoritesOnly by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf<String?>(null) }
    var functions by remember(workspace) { mutableStateOf<List<QuickFunction>?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var original by remember { mutableStateOf<DdtScreen?>(null) }
    var review by remember { mutableStateOf<List<DdtConfigurationChange>?>(null) }
    val values = remember(workspace, active) { mutableStateMapOf<String, String>() }
    val changes = remember(workspace, active) { mutableStateMapOf<String, String>() }
    LaunchedEffect(workspace) {
        functions = withContext(Dispatchers.Default) {
            quickFunctions(reader, module?.configurations.orEmpty(), workspace.layout.screens.values)
        }
    }
    val all = functions
    if (all == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    if (all.isEmpty()) {
        LoggerNotice("Nenhum atalho mapeado", "Consulte as telas DDT desta definição.")
        return
    }
    LaunchedEffect(all, active, refresh) {
        if (!active || module == null) return@LaunchedEffect
        refreshing = true
        error = null
        values.clear()
        try {
            for (request in all.mapNotNull { it.read }.distinctBy { it.requestHex }) {
                try {
                    values[request.requestHex] = readLive(module.target, request)
                } catch (_: DdtNoResponse) {
                    continue
                } catch (_: DdtResponseMismatch) {
                    continue
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "Falha na leitura"
        } finally {
            refreshing = false
        }
    }
    val term = diagnosticText(query)
    val filtered = all.filter {
        (!favoritesOnly || it.name in favorites) &&
            listOf(it.name, it.label.group, it.label.title).any { text -> diagnosticText(text).contains(term) }
    }
    val batches = all.mapNotNull { item ->
        val field = item.config ?: return@mapNotNull null
        val input = changes[item.name] ?: return@mapNotNull null
        DdtConfigurationChange(field, input)
    }.groupBy { it.field.read.requestHex }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(LoggerSpace.tight)) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Buscar função") })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
            FilterChip(favoritesOnly, { favoritesOnly = !favoritesOnly }, label = { Text("★ Favoritos") })
            if (active) TextButton(enabled = !refreshing, onClick = { refresh++ }) { Text("Atualizar") }
        }
        if (!active) Text("Abra pela varredura para consultar a ECU identificada.", style = MaterialTheme.typography.bodySmall)
        if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
            if (filtered.isEmpty()) item { Text("Nenhuma função encontrada.") }
            filtered.groupBy { it.label.group }.forEach { (group, rows) ->
                item { Text(group, style = MaterialTheme.typography.titleMedium) }
                items(rows, key = { it.name }) { item ->
                    val read = item.read
                    val raw = read?.let { values[it.requestHex] }
                    val config = item.config
                    val code = if (config != null && raw != null) runCatching {
                        config.rawValue(config.currentPayload(raw)).toString()
                    }.getOrNull() else null
                    val live = if (raw != null && read != null) runCatching {
                        val value = reader.decode(read, raw, decimalRaw = true).first { it.name == item.name }
                        value.value?.let { "$it ${value.unit}".trimEnd() }
                    }.getOrNull() else null
                    val field = if (code != null && active && configure != null) config?.writeRequest?.let {
                        reader.customization(it)?.fields?.singleOrNull { it.name == item.name }?.copy(options = config.options)
                    } else null
                    val opened = expanded == item.name
                    val favorite = item.name in favorites
                    val title = if (rows.count { it.label.title == item.label.title } > 1)
                        "${item.label.title} · ${item.name}" else item.label.title
                    val status = live ?: when {
                        item.ambiguous -> "Várias leituras possíveis"
                        read == null -> "Sem leitura vinculada"
                        !active -> "Consulta offline"
                        refreshing -> "Lendo…"
                        else -> "Sem resposta"
                    }
                    Column {
                        ParameterCard(ParameterRow(item.name, title, field = field, configuration = config, read = read),
                            opened, status, code, changes[item.name], field != null,
                            onExpand = { expanded = if (opened) null else item.name },
                            change = { input ->
                                if (input == null || (config?.options?.isNotEmpty() == true && input == code))
                                    changes.remove(item.name) else changes[item.name] = input
                            })
                        if (opened) {
                            TechnicalText(item.name)
                            TextButton(onClick = {
                                favorites = if (favorite) favorites - item.name else favorites + item.name
                                prefs.edit().putStringSet(key, favorites).apply()
                            }) { Text(if (favorite) "★ Remover dos favoritos" else "☆ Adicionar aos favoritos") }
                            for (screen in item.screens) {
                                TextButton(onClick = { original = screen }) { Text("Abrir tela DDT · ${screen.name}") }
                            }
                        }
                    }
                }
            }
        }
        if (changes.isNotEmpty()) {
            Text("Alterações pendentes · ${changes.size}")
            Column(Modifier.heightIn(max = 132.dp).verticalScroll(rememberScrollState())) {
                for ((did, batch) in batches) {
                    val valid = runCatching { validateDdtChanges(batch) }.isSuccess &&
                        batch.all { change -> values[did]?.let { runCatching { change.field.currentPayload(it) }.isSuccess } == true }
                    Button(enabled = active && valid && !refreshing && configure != null, onClick = { review = batch },
                        modifier = Modifier.fillMaxWidth()) {
                        Text(if (batches.size == 1) "Revisar gravação" else "Revisar · ${batch.first().field.label}")
                    }
                }
            }
        }
    }
    original?.let { screen ->
        LoggerDialog(screen.name, "Tela DDT", "Funções rápidas", { original = null }) {
            DdtScreenContent(screen, workspace, module?.target, active, readLive, configure = configure)
        }
    }
    review?.let { batch ->
        if (module != null && configure != null) configure(module, batch) { applied ->
            if (applied) {
                batch.forEach { changes.remove(it.field.field) }
                refresh++
            }
            review = null
        }
    }
}
