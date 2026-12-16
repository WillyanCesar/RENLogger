package br.redlogger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun DdtCustomizationDialog(requests: List<DdtCustomization>,
    configurations: List<DdtConfiguration> = emptyList(),
    currentCode: (DdtConfiguration) -> String? = { null },
    configure: ((List<DdtConfigurationChange>) -> Unit)? = null, close: () -> Unit) {
    var selected by remember { mutableStateOf(requests.first()) }
    var menu by remember { mutableStateOf(false) }
    var technical by remember { mutableStateOf(false) }
    val changes = remember(selected) { mutableStateMapOf<DdtCustomizationField, String>() }
    val preview = remember(selected, changes.toMap()) { runCatching { selected.preview(changes.toMap()) } }
    val draft = if (configure != null && preview.isSuccess) approvedDdtDraft(configurations, selected, changes.toMap())
        else null
    LoggerDialog("Personalizar parâmetros", if (configure != null) "Configurações DDT" else "Prévia offline",
        "Configurações", close) {
            Column(Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                if (requests.size > 1) Box {
                    OutlinedButton(onClick = { menu = true }) {
                        Text(configurations.firstOrNull { it.writeRequest == selected.name }?.label ?: selected.name)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        requests.forEach { request ->
                            DropdownMenuItem(text = { Text(request.name) }, onClick = { selected = request; menu = false })
                        }
                    }
                }
                TextButton(onClick = { technical = !technical }) {
                    Text(if (technical) "Ocultar detalhes técnicos" else "Detalhes técnicos")
                }
                if (technical) {
                    TechnicalText(selected.name)
                    Text("Modelo do catálogo")
                    TechnicalText(selected.preview(emptyMap()))
                    preview.getOrNull()?.let { TechnicalText(it) }
                }
                preview.onFailure {
                    Text(it.message ?: "Valor incompatível", color = MaterialTheme.colorScheme.error)
                }
                if (draft != null && configure != null) {
                    Button(onClick = { configure(draft) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (draft.size == 1) "Revisar alteração" else "Revisar ${draft.size} alterações")
                    }
                } else if (configure != null && changes.isNotEmpty() && preview.isSuccess) {
                    Text("A seleção atual está disponível para prévia offline.")
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    items(selected.fields, key = { it.name }) { field ->
                        var expanded by remember(selected) { mutableStateOf(false) }
                        LoggerCard(Modifier.fillMaxWidth()) {
                          Column(Modifier.padding(LoggerSpace.medium)) {
                            val config = configurations.firstOrNull {
                                it.field == field.name && it.writeRequest == selected.name
                            }
                            val label = config?.label ?: explainDdtItem(field.name, DdtItemRole.Input).translation ?: field.name
                            Text(if (technical) field.name else label, style = MaterialTheme.typography.titleSmall)
                            val toggle = ddtToggle(field.options)
                            val live = config?.let(currentCode)
                            val desired = changes[field]
                            val on = toggle?.on?.toString()
                            val off = toggle?.off?.toString()
                            if (on != null && off != null && (live == on || live == off)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Text(if (desired == null) {
                                        if (live == on) "Estado atual · Ligado" else "Estado atual · Desligado"
                                    } else {
                                        if (desired == on) "Alteração · Ligado" else "Alteração · Desligado"
                                    }, style = MaterialTheme.typography.bodySmall)
                                    Switch(checked = (desired ?: live) == on, onCheckedChange = { enabled ->
                                        val next = if (enabled) on else off
                                        if (next == live) changes.remove(field) else changes[field] = next
                                    })
                                }
                            } else if (toggle != null) Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                                FilterChip(changes[field] == toggle.on.toString(),
                                    onClick = { changes[field] = toggle.on.toString() }, label = { Text("Ligado") })
                                FilterChip(changes[field] == toggle.off.toString(),
                                    onClick = { changes[field] = toggle.off.toString() }, label = { Text("Desligado") })
                            } else if (field.options.isNotEmpty()) Box {
                                OutlinedButton(onClick = { expanded = true }) {
                                    Text(field.options.firstOrNull { it.code.toString() == changes[field] }?.label ?: "Escolher opção")
                                }
                                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                    field.options.forEach { option ->
                                        DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                            changes[field] = option.code.toString()
                                            expanded = false
                                        })
                                    }
                                }
                            } else OutlinedTextField(changes[field].orEmpty(), { changes[field] = it.take(128) },
                                singleLine = true, modifier = Modifier.fillMaxWidth(), label = {
                                    Text(when {
                                        field.ascii -> "Texto ASCII"
                                        field.decimal != null -> "Valor decimal ${field.decimal.unit}".trimEnd()
                                        else -> "Valor hexadecimal"
                                    })
                                })
                            if (field in changes) TextButton(onClick = { changes.remove(field) }) { Text("Remover alteração") }
                          }
                        }
                    }
                }
            }
    }
}
