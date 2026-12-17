package br.redlogger

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun MaintenanceMenu(ecu: RenaultModule, layout: DdtLayout, model: LoggerModel, ready: Boolean,
    audit: (String) -> Unit) {
    val plans = remember(ecu, layout) { ecu.maintenancePlans(layout) }
    if (plans.isEmpty()) return
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ResetPlan?>(null) }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    Box {
        OutlinedButton(onClick = { menu = true }) { Text("RZ · Manutenção do painel") }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            plans.forEach { plan ->
                DropdownMenuItem(text = { Text(plan.operation.label) }, onClick = {
                    selected = plan
                    menu = false
                    result = ""
                })
            }
        }
    }
    val plan = selected ?: return
    AlertDialog(onDismissRequest = { if (!running) selected = null },
        title = { Text(plan.operation.label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                Text(ecu.module.name)
                TechnicalText(plan.operation.request)
                if (result.isNotBlank()) Text(result)
                else {
                    Text("Reinicia o lembrete do painel. Confirme apenas após o serviço realizado, com o veículo parado, ignição ligada e motor desligado.")
                    if (!ready) Text("Exige identificação única em CAN de 11 bits a 500 kbit/s e gravação de dados encerrada.")
                }
                if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            if (result.isBlank()) Button(enabled = ready && !running, onClick = {
                if (running) return@Button
                running = true
                scope.launch {
                    try {
                        result = model.resetMaintenance(ecu, layout, plan, audit)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        result = "Confira o estado do painel. " + (failure.message ?: "Resultado indisponível")
                        audit("${plan.operation.label} · $result")
                    } finally { running = false }
                }
            }) { Text("Confirmar reset") }
        },
        dismissButton = { TextButton(enabled = !running, onClick = { selected = null }) { Text("Fechar") } })
}
