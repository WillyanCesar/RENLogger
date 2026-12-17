package br.redlogger

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException

internal data class ParameterRow(val name: String, val label: String,
    val request: DdtCustomization? = null, val field: DdtCustomizationField? = null,
    val configuration: DdtConfiguration? = null, val read: DdtRead? = configuration?.read) {
    val key = listOf(request?.name ?: read?.name.orEmpty(), name, (field != null).toString())
}

internal data class ReadOnlyParameter(val field: String, val label: String, val read: DdtRead?)

@Composable
internal fun DdtCustomizationDialog(requests: List<DdtCustomization>,
    configurations: List<DdtConfiguration>, subtitle: String, category: String = "Configurações",
    reader: DdtReader?, readOnly: List<ReadOnlyParameter> = emptyList(),
    readLive: (suspend (DdtRead) -> String)? = null,
    review: (@Composable (List<DdtConfigurationChange>, (Boolean) -> Unit) -> Unit)? = null,
    close: () -> Unit) {
    val editable = remember(requests, configurations) {
        requests.flatMap { request -> request.fields.map { field ->
            val config = configurations.singleOrNull { it.field == field.name && it.writeRequest == request.name }
            ParameterRow(field.name, config?.label ?: explainDdtItem(field.name, DdtItemRole.Input).translation
                ?: field.name, request, field, config)
        } }.distinctBy(ParameterRow::key)
    }
    val readonly = remember(readOnly, editable) {
        readOnly.filter { value -> editable.none { it.name == value.field && it.read?.requestHex == value.read?.requestHex } }
            .map { ParameterRow(it.field, it.label, read = it.read) }.distinctBy(ParameterRow::key)
    }
    var query by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf<ParameterRow?>(null) }
    val pending = remember { mutableStateMapOf<ParameterRow, String>() }
    val responses = remember { mutableStateMapOf<String, String>() }
    var reading by remember { mutableStateOf(false) }
    var readError by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var reviewGroup by remember { mutableStateOf<List<DdtConfigurationChange>?>(null) }
    var chooseGroup by remember { mutableStateOf(false) }
    var confirmClose by remember { mutableStateOf(false) }

    LaunchedEffect(editable, readonly, readLive != null, refresh) {
        responses.clear()
        readError = null
        val read = readLive ?: return@LaunchedEffect
        reading = true
        try {
            for (request in (editable + readonly).mapNotNull(ParameterRow::read).distinctBy(DdtRead::requestHex)) {
                try {
                    responses[request.requestHex] = read(request)
                } catch (_: DdtNoResponse) {
                    continue
                } catch (_: DdtResponseMismatch) {
                    continue
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    readError = failure.message ?: "Falha ao ler os parâmetros"
                    break
                }
            }
        } finally {
            reading = false
        }
    }

    val batches = pending.entries.filter { it.key.configuration != null }
        .groupBy { it.key.request }
        .mapNotNull { (request, entries) ->
            request ?: return@mapNotNull null
            approvedDdtDraft(configurations, request, entries.associate { checkNotNull(it.key.field) to it.value })
        }
    val sendable = batches.sumOf { it.size }
    val canReview = review != null && !reading &&
        sendable > 0 && sendable == pending.keys.count { it.configuration != null }
    val requestClose = { if (pending.isEmpty()) close() else confirmClose = true }

    Dialog(onDismissRequest = requestClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
                    Column(Modifier.padding(horizontal = LoggerSpace.medium)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = requestClose) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar")
                            }
                            Image(painterResource(R.drawable.red_logger_mark), null, Modifier.size(35.dp))
                            Spacer(Modifier.width(LoggerSpace.tight))
                            Text("RENLogger", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        }
                        Text("Personalizar parâmetros", style = MaterialTheme.typography.headlineSmall)
                        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(LoggerSpace.medium))
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                            leadingIcon = { Icon(Icons.Filled.Search, null) },
                            placeholder = { Text("Buscar parâmetro") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer))
                    }
                    if (reading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                    if (readError != null) Row(Modifier.padding(horizontal = LoggerSpace.medium),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(readError.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { refresh++ }) { Text("Tentar novamente") }
                    }
                    val term = query.trim()
                    val groups = listOf(category to editable, "Somente leitura" to readonly)
                        .map { (label, rows) -> label to rows.filter {
                            it.label.contains(term, true) || it.name.contains(term, true)
                        } }.filter { it.second.isNotEmpty() }
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(LoggerSpace.medium),
                        verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                        if (groups.isEmpty()) item { Text("Nenhum parâmetro encontrado") }
                        groups.forEach { (label, rows) ->
                            item(key = "group:$label") {
                                Text(label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            }
                            items(rows, key = { "parameter:" + it.key.joinToString("|") }) { row ->
                                val raw = row.read?.let { responses[it.requestHex] }
                                val code = row.configuration?.let { config ->
                                    raw?.let { runCatching { config.rawValue(config.currentPayload(it)).toString() }.getOrNull() }
                                }
                                val decoded = if (raw != null) {
                                    runCatching { reader?.decode(row.read, raw)?.firstOrNull { it.name == row.name } }.getOrNull()
                                } else null
                                val live = if (code != null && row.configuration?.options?.isNotEmpty() == true) {
                                    parameterValue(row, code)
                                } else decoded?.value?.let { listOf(it, decoded.unit).filter(String::isNotBlank).joinToString(" ") }
                                ParameterCard(row, expanded == row, live, code, pending[row],
                                    writable = row.configuration != null && review != null,
                                    onExpand = { expanded = if (expanded == row) null else row },
                                    change = { value ->
                                        if (value == null || (row.field?.options?.isNotEmpty() == true && value == code)) pending.remove(row)
                                        else pending[row] = value
                                    })
                            }
                        }
                    }
                    Surface(color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.fillMaxWidth()) {
                            HorizontalDivider()
                            Column(Modifier.padding(LoggerSpace.medium),
                                verticalArrangement = Arrangement.spacedBy(LoggerSpace.tight)) {
                                val count = pending.size
                                Text(when (count) {
                                    0 -> "Nenhuma alteração pendente"
                                    1 -> "1 alteração pendente"
                                    else -> "$count alterações pendentes"
                                }, style = MaterialTheme.typography.titleMedium)
                                if (review == null) Text("Prévia offline", style = MaterialTheme.typography.bodySmall)
                                else if (count > sendable) Text("Confira os campos em prévia ou com valores inválidos.",
                                    style = MaterialTheme.typography.bodySmall)
                                Button(enabled = canReview, onClick = {
                                    if (batches.size == 1) reviewGroup = batches.single() else chooseGroup = true
                                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Revisar gravação") }
                            }
                        }
                    }
                }
            }
        }
    }
    if (chooseGroup) AlertDialog(onDismissRequest = { chooseGroup = false },
        title = { Text("Escolher registro para revisar") },
        text = {
            LazyColumn(Modifier.heightIn(max = 340.dp)) {
                items(batches) { batch ->
                    TextButton(onClick = { chooseGroup = false; reviewGroup = batch }) {
                        Text(batch.joinToString { it.field.label })
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { chooseGroup = false }) { Text("Voltar") } })
    reviewGroup?.let { batch ->
        review?.invoke(batch) { applied ->
            if (applied) {
                val fields = batch.map(DdtConfigurationChange::field).toSet()
                pending.keys.filter { it.configuration in fields }.forEach { pending.remove(it) }
                refresh++
            }
            reviewGroup = null
        }
    }
    if (confirmClose) AlertDialog(onDismissRequest = { confirmClose = false },
        title = { Text("Descartar alterações pendentes?") },
        confirmButton = { TextButton(onClick = close) { Text("Descartar") } },
        dismissButton = { TextButton(onClick = { confirmClose = false }) { Text("Continuar editando") } })
}

private fun parameterValue(row: ParameterRow, value: String): String {
    val field = row.field ?: return value
    val toggle = ddtToggle(field.options)
    return when (value) {
        toggle?.on?.toString() -> "Ligado"
        toggle?.off?.toString() -> "Desligado"
        else -> field.options.firstOrNull { it.code.toString() == value }?.label
            ?: listOf(value, field.decimal?.unit.orEmpty()).filter(String::isNotBlank).joinToString(" ")
    }
}

@Composable
internal fun ParameterCard(row: ParameterRow, expanded: Boolean, live: String?, code: String?,
    desired: String?, writable: Boolean, onExpand: () -> Unit, change: (String?) -> Unit) {
    val field = row.field
    val status = live ?: if (field == null) "Somente leitura" else if (row.configuration == null) "Prévia offline" else "Valor ainda não lido"
    LoggerCard(Modifier.fillMaxWidth()) {
        ListItem(modifier = Modifier.clickable(onClick = onExpand),
            headlineContent = { Text(row.label, fontWeight = FontWeight.Bold) },
            supportingContent = if (!expanded || field == null) { {
                Text(if (desired == null) status else "$status → ${parameterValue(row, desired)}")
            } } else null,
            trailingContent = { Icon(if (expanded) Icons.Filled.KeyboardArrowUp
                else Icons.AutoMirrored.Filled.KeyboardArrowRight, if (expanded) "Recolher" else "Expandir") },
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer))
        if (!expanded) return@LoggerCard
        Column(Modifier.padding(start = LoggerSpace.medium, end = LoggerSpace.medium, bottom = LoggerSpace.medium),
            verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
            if (field == null) {
                Text(if (live == null) "Valor indisponível" else "Somente leitura",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LoggerSpace.medium)) {
                ParameterValue("Atual", live ?: "Ainda não lido", Modifier.weight(1f))
                ParameterValue("Proposto", desired?.let { parameterValue(row, it) } ?: "—", Modifier.weight(1f))
            }
            HorizontalDivider()
            val toggle = ddtToggle(field.options)
            val current = desired ?: code
            if (toggle != null && current in setOf(toggle.on.toString(), toggle.off.toString())) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    Switch(checked = current == toggle.on.toString(),
                        onCheckedChange = { change((if (it) toggle.on else toggle.off).toString()) })
                    Text(if (current == toggle.on.toString()) "Ligado" else "Desligado", Modifier.weight(1f))
                    if (desired != null) TextButton(onClick = { change(null) }) { Text("Desfazer") }
                }
            } else {
                if (field.options.isNotEmpty()) {
                    var menu by remember { mutableStateOf(false) }
                    OutlinedButton(onClick = { menu = true }) {
                        Text(current?.let { parameterValue(row, it) } ?: "Escolher opção")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        field.options.forEach { option ->
                            DropdownMenuItem(text = { Text(parameterValue(row, option.code.toString())) }, onClick = {
                                change(option.code.toString())
                                menu = false
                            })
                        }
                    }
                } else {
                    OutlinedTextField(desired.orEmpty(), { change(it.take(128)) }, Modifier.fillMaxWidth(),
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType =
                            if (field.decimal != null) KeyboardType.Decimal else KeyboardType.Text),
                        label = { Text(when {
                            field.ascii -> "Texto ASCII"
                            field.decimal != null -> "Valor decimal ${field.decimal.unit}".trimEnd()
                            else -> "Valor hexadecimal"
                        }) },
                        isError = desired != null && runCatching { field.encode(desired) }.isFailure)
                }
                if (desired != null) TextButton(onClick = { change(null) }) { Text("Desfazer") }
            }
            if (!writable) {
                Text("Prévia offline", style = MaterialTheme.typography.bodySmall)
                if (desired != null) {
                    var technical by remember { mutableStateOf(false) }
                    TextButton(onClick = { technical = !technical }) {
                        Text(if (technical) "Ocultar comando" else "Ver comando de prévia")
                    }
                    if (technical) {
                        runCatching { row.request?.preview(field, desired) }.fold(
                            onSuccess = { it?.let { preview -> TechnicalText(preview) } },
                            onFailure = { Text(it.message ?: "Valor inválido", color = MaterialTheme.colorScheme.error) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ParameterValue(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}
