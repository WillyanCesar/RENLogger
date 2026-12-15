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
    configure: ((List<DdtConfigurationChange>) -> Unit)? = null, close: () -> Unit) {
    var selected by remember { mutableStateOf(requests.first()) }
    var menu by remember { mutableStateOf(false) }
    val changes = remember(selected) { mutableStateMapOf<DdtCustomizationField, String>() }
    val preview = remember(selected, changes.toMap()) { runCatching { selected.preview(changes.toMap()) } }
    val draft = if (configure != null && preview.isSuccess) approvedDdtDraft(configurations, selected, changes.toMap())
        else null
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.fillMaxSize().padding(LoggerSpace.medium),
                verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                Text("Personalizar parâmetros DDT", style = MaterialTheme.typography.titleLarge)
                Text("Prévia offline da requisição")
                TextButton(onClick = close) { Text("Fechar") }
                Box {
                    OutlinedButton(onClick = { menu = true }) { Text(selected.name) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        requests.forEach { request ->
                            DropdownMenuItem(text = { Text(request.name) }, onClick = { selected = request; menu = false })
                        }
                    }
                }
                Text("Modelo do catálogo")
                TechnicalText(selected.preview(emptyMap()))
                Text("Requisição montada")
                preview.onSuccess { TechnicalText(it) }.onFailure {
                    Text(it.message ?: "Valor incompatível", color = MaterialTheme.colorScheme.error)
                }
                if (draft != null && configure != null) {
                    Button(onClick = { configure(draft) }) { Text("Revisar gravação na ECU") }
                } else if (configure != null && changes.isNotEmpty() && preview.isSuccess) {
                    Text("A seleção atual está disponível para prévia offline.")
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    items(selected.fields, key = { it.name }) { field ->
                        var expanded by remember(selected) { mutableStateOf(false) }
                        Column {
                            Text(field.name, style = MaterialTheme.typography.titleSmall)
                            val toggle = ddtToggle(field.options)
                            if (toggle != null) Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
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
                            if (field in changes) TextButton(onClick = { changes.remove(field) }) { Text("Usar valor do modelo") }
                        }
                    }
                }
            }
        }
    }
}
