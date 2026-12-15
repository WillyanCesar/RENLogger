package br.redlogger

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DdtConfigurationDialog(ecu: RenaultModule, ready: Boolean, model: LoggerModel,
    identity: ModuleBackupIdentity?, audit: (String) -> Unit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var field by remember { mutableStateOf(ecu.configurations.first()) }
    var fieldMenu by remember { mutableStateOf(false) }
    var optionMenu by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var before by remember(field) { mutableStateOf("") }
    var currentCode by remember(field) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var backup by remember { mutableStateOf<ModuleBackup?>(null) }
    var restorables by remember { mutableStateOf<List<DdtRestoreValue>>(emptyList()) }
    var restoreMenu by remember { mutableStateOf(false) }
    var restoreSource by remember { mutableStateOf<ModuleBackup?>(null) }
    val resolver = LocalContext.current.contentResolver
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && identity != null) {
            busy = true
            error = ""
            status = ""
            backup = null
            restorables = emptyList()
            if (restoreSource != null) input = ""
            restoreSource = null
            scope.launch {
                try {
                    val (loaded, values) = withContext(Dispatchers.IO) {
                        val document = requireNotNull(resolver.openInputStream(uri)).use { parseModuleBackup(it.readBackupText()) }
                        document to ddtRestoreValues(document, identity, ecu.configurations)
                    }
                    backup = loaded
                    restorables = values
                    status = if (values.isEmpty()) "O backup não contém campos restauráveis para este módulo."
                        else "${values.size} campos restauráveis no backup."
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "Não foi possível abrir o backup" }
                finally { busy = false }
            }
        }
    }
    val encoded = remember(field, input) { runCatching { field.payload(input) }.getOrNull() }
    val choice = field.options.firstOrNull { it.code.toString() == input }
    val toggle = field.toggle
    val display = when (input) {
        toggle?.on?.toString() -> "Ligado"
        toggle?.off?.toString() -> "Desligado"
        else -> choice?.label ?: listOf(input, field.decimal?.unit.orEmpty()).filter(String::isNotBlank).joinToString(" ")
    }
    val canApply = ready && !busy && encoded != null && (restoreSource == null || restoreSource?.identity == identity)
    AlertDialog(onDismissRequest = { if (!busy && !confirm) close() },
        title = { Text("Configurações DDT") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                Text(ecu.module.name)
                OutlinedButton(enabled = identity != null && !busy, onClick = {
                    openBackup.launch(arrayOf("application/json", "application/octet-stream", "text/*"))
                }) { Text("Abrir backup DDT") }
                if (restorables.isNotEmpty() && backup?.identity == identity) Box {
                    TextButton(enabled = !busy, onClick = { restoreMenu = true }) { Text("Escolher valor do backup") }
                    DropdownMenu(expanded = restoreMenu, onDismissRequest = { restoreMenu = false }) {
                        restorables.forEach { saved ->
                            DropdownMenuItem(text = { Text(saved.field.label) }, onClick = {
                                field = saved.field
                                input = saved.input
                                restoreSource = backup
                                restoreMenu = false
                                status = ""
                                error = ""
                            })
                        }
                    }
                }
                restoreSource?.let { Text("Valor do backup · ${it.created}") }
                Box {
                    OutlinedButton(enabled = !busy, onClick = { fieldMenu = true }) { Text(field.label) }
                    DropdownMenu(expanded = fieldMenu, onDismissRequest = { fieldMenu = false }) {
                        ecu.configurations.forEach { option ->
                            DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                field = option
                                input = ""
                                restoreSource = null
                                fieldMenu = false
                                error = ""
                                status = ""
                            })
                        }
                    }
                }
                OutlinedButton(enabled = ready && !busy, onClick = {
                    busy = true
                    error = ""
                    before = ""
                    currentCode = null
                    scope.launch {
                        try {
                            val raw = model.readDdt(ecu.target, field.read)
                            val stored = field.currentPayload(raw)
                            val value = ecu.reader.decode(field.read, raw).singleOrNull()
                            val code = field.rawValue(stored)
                            currentCode = code.toString()
                            before = when (code) {
                                toggle?.on -> "Ligado"
                                toggle?.off -> "Desligado"
                                else -> value?.value?.let { "$it ${value.unit}".trimEnd() } ?: "0x$stored"
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: "Falha ao consultar o valor atual" }
                        finally { busy = false }
                    }
                }) { Text("Ler valor atual") }
                if (before.isNotBlank()) Text("Valor atual · $before")
                if (toggle != null) {
                    val visible = input.ifBlank { currentCode.orEmpty() }
                    Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                        Switch(checked = visible == toggle.on.toString(),
                            enabled = ready && !busy && visible in setOf(toggle.on.toString(), toggle.off.toString()),
                            onCheckedChange = { checked ->
                                input = (if (checked) toggle.on else toggle.off).toString()
                                restoreSource = null
                                error = ""
                                status = ""
                            })
                        Text(when (visible) {
                            toggle.on.toString() -> "Ligado"
                            toggle.off.toString() -> "Desligado"
                            else -> "Leia o valor atual para editar"
                        })
                    }
                    if (input.isNotBlank()) Text("Alteração para revisar · $display")
                } else if (field.options.isNotEmpty()) Box {
                    OutlinedButton(enabled = !busy, onClick = { optionMenu = true }) {
                        Text(choice?.label ?: "Escolher valor")
                    }
                    DropdownMenu(expanded = optionMenu, onDismissRequest = { optionMenu = false }) {
                        field.options.forEach { option ->
                            DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                input = option.code.toString()
                                restoreSource = null
                                optionMenu = false
                                error = ""
                                status = ""
                            })
                        }
                    }
                } else OutlinedTextField(input, { input = it.take(64); restoreSource = null; error = ""; status = "" }, enabled = !busy,
                    singleLine = true, label = { Text("Novo valor ${field.decimal?.unit.orEmpty()}".trimEnd()) })
                if (input.isNotBlank() && encoded == null) Text("Valor fora da faixa ou da resolução do campo.")
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (status.isNotBlank()) Text(status)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("Fechar") } },
        confirmButton = { TextButton(enabled = canApply, onClick = { confirm = true }) {
            Text(if (restoreSource == null) "Revisar gravação" else "Revisar restauração")
        } })
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Gravar ${field.label.lowercase()}?") },
        text = { Text("O valor solicitado é $display em ${ecu.module.name}. O app vai registrar o valor anterior e conferir a configuração após gravar.") },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancelar") } },
        confirmButton = {
            TextButton(enabled = canApply, onClick = {
                val restored = restoreSource
                confirm = false
                busy = true
                error = ""
                status = ""
                before = ""
                scope.launch {
                    try {
                        val result = model.configureDdt(ecu, field, input, { event ->
                            audit(if (restored == null) event else "Restauração DDT · backup ${restored.created} · $event")
                        }, backup = restored)
                        currentCode = field.rawValue(result.after).toString()
                        before = display
                        input = ""
                        restoreSource = null
                        status = if (result.changed) "Valor aplicado e confirmado por leitura." else "A ECU já estava configurada com esse valor."
                        audit("${field.label} · $status")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        error = e.message ?: "Falha ao confirmar gravação"
                        audit("${field.label} · operação sem confirmação final · $error")
                    } finally { busy = false }
                }
            }) { Text("Confirmar gravação") }
        })
}
