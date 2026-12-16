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
    LoggerDialog("Testes de atuadores", ecu.module.name, "Módulo", { if (!busy) close() },
        if (ready) "Conectado" else "Offline") {
            Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                Text("Teste da tela multimídia", style = MaterialTheme.typography.titleMedium)
                LoggerNotice("Condições do teste", "Mantenha o veículo parado. A cor selecionada é exibida por dois segundos.")
                Text("Padrão de teste", style = MaterialTheme.typography.titleSmall)
                ecu.displayTests.forEach { test ->
                    FilterChip(selected == test, onClick = { selected = test; status = ""; error = "" },
                        enabled = !busy, label = { Text(test.label) })
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (status.isNotBlank()) Text(status)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            Button(enabled = ready && !busy && selected != null, modifier = Modifier.fillMaxWidth(), onClick = {
                val test = selected ?: return@Button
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
            }
    }
}
