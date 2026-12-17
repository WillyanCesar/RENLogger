package br.redlogger

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun WorkshopSimulationDialog(action: DdtAction, reader: DdtReader?, close: () -> Unit,
    readLive: (suspend (DdtRead) -> String)? = null) {
    val prepared = remember(action, reader) {
        runCatching { requireNotNull(reader) { "Importe a definição correspondente ao layout" }.planWorkshop(action.steps) }
    }
    val plan = prepared.getOrNull()
    val scope = rememberCoroutineScope()
    var scenario by remember { mutableStateOf(WorkshopScenario.Success) }
    var step by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf("") }
    var liveValues by remember { mutableStateOf<List<DdtReading>>(emptyList()) }
    var job by remember { mutableStateOf<Job?>(null) }
    AlertDialog(onDismissRequest = { if (!running) close() },
        title = { Text(action.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(when {
                    plan?.authentication == true -> "Procedimento protegido · autenticação indisponível"
                    plan?.readOnly != null && readLive != null -> "Consulta disponível na ECU identificada"
                    else -> "Simulação offline"
                })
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
                    liveValues.forEach { value -> Text("${value.name} · ${value.value ?: "Indisponível"} ${value.unit}".trimEnd()) }
                    result?.let { Text(it) }
                    if (plan.readOnly != null && readLive != null && reader != null) {
                        OutlinedButton(enabled = !running, onClick = {
                            val reads = plan.readOnly
                            running = true
                            mode = "Consulta"
                            result = null
                            step = 0
                            liveValues = emptyList()
                            job = scope.launch {
                                try {
                                    for ((index, read) in reads.withIndex()) {
                                        step = index + 1
                                        delay(requireNotNull(plan.steps[index].delayMs))
                                        liveValues = liveValues + reader.decode(read, readLive(read))
                                    }
                                    result = "Consulta concluída"
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    result = failure.message ?: "Falha na consulta"
                                } finally {
                                    running = false
                                }
                            }
                        }) { Text("Consultar ECU") }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = !running && plan != null, onClick = {
                val confirmed = plan ?: return@Button
                running = true
                step = 0
                mode = "Simulação"
                liveValues = emptyList()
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
                    result = "$mode interrompida"
                } else close()
            }) { Text(if (running) "Interromper" else "Fechar") }
        }
    )
}
