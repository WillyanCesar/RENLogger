package br.redlogger

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun WorkshopSimulationDialog(action: DdtAction, reader: DdtReader?, close: () -> Unit) {
    val prepared = remember(action, reader) {
        runCatching { requireNotNull(reader) { "Importe a definição correspondente ao layout" }.planWorkshop(action.steps) }
    }
    val plan = prepared.getOrNull()
    val scope = rememberCoroutineScope()
    var scenario by remember { mutableStateOf(WorkshopScenario.Success) }
    var step by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    AlertDialog(onDismissRequest = { if (!running) close() },
        title = { Text("Simular ${action.label}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Simulação offline")
                if (plan == null) {
                    Text(prepared.exceptionOrNull()?.message.orEmpty(), color = MaterialTheme.colorScheme.error)
                } else {
                    plan.steps.forEachIndexed { index, request ->
                        Text("${index + 1}. ${request.name} · ${request.delayMs} ms declarados")
                    }
                    if (plan.fields.isNotEmpty()) Text("Campos declarados: ${plan.fields.joinToString()}")
                    WorkshopScenario.entries.forEach { option ->
                        FilterChip(selected = scenario == option, enabled = !running,
                            onClick = { scenario = option; result = null }, label = { Text(option.label) })
                    }
                    if (running) Text("Etapa $step de ${plan.steps.size}")
                    result?.let { Text(it) }
                }
            }
        },
        confirmButton = {
            Button(enabled = !running && plan != null, onClick = {
                val confirmed = plan ?: return@Button
                running = true
                step = 0
                result = null
                job = scope.launch {
                    try {
                        val outcome = simulateWorkshop(confirmed, scenario) { step = it }
                        result = "${outcome.message} · ${outcome.completed}/${confirmed.steps.size} etapas concluídas"
                    } finally {
                        running = false
                    }
                }
            }) { Text("Iniciar simulação") }
        },
        dismissButton = {
            TextButton(onClick = {
                if (running) {
                    job?.cancel()
                    result = "Simulação interrompida"
                } else close()
            }) { Text(if (running) "Interromper" else "Fechar") }
        }
    )
}
