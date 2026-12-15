package br.redlogger

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun DdtDisplayTestDialog(ecu: RenaultModule, ready: Boolean, model: LoggerModel, audit: (String) -> Unit,
    close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<DdtDisplayTest?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = { if (!busy) close() },
        title = { Text("Teste da tela multimídia") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                Text(ecu.module.name)
                Text("Com o veículo parado, observe se a tela apresenta a cor selecionada. O app solicita o encerramento após dois segundos.")
                ecu.displayTests.forEach { test ->
                    FilterChip(selected == test, onClick = { selected = test; status = ""; error = "" },
                        enabled = !busy, label = { Text(test.label) })
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (status.isNotBlank()) Text(status)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text("Fechar") } },
        confirmButton = {
            TextButton(enabled = ready && !busy && selected != null, onClick = {
                val test = selected ?: return@TextButton
                busy = true
                status = ""
                error = ""
                scope.launch {
                    try {
                        model.testDdtDisplay(ecu, test) { event ->
                            audit(event)
                            status = event
                        }
                        status = "A ECU confirmou o início e o encerramento. Confira visualmente o resultado."
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) {
                        error = failure.message ?: "Teste sem confirmação"
                        audit("${test.label} · teste não concluído · $error")
                    } finally { busy = false }
                }
            }) { Text("Confirmar teste") }
        })
}
