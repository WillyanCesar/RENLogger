package br.redlogger

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal data class WorkshopStep(val name: String, val delayMs: Long?)
internal data class WorkshopPlan(
    val steps: List<WorkshopStep>,
    val fields: List<String>,
    val readOnly: List<DdtRead>?,
    val authentication: Boolean
)
internal enum class WorkshopScenario(val label: String) {
    Success("Resposta positiva"), Rejection("Resposta negativa"), Timeout("Tempo limite")
}
internal data class WorkshopResult(val completed: Int, val message: String)

internal fun DdtReader.planWorkshop(steps: List<WorkshopStep>): WorkshopPlan {
    require(steps.isNotEmpty() && steps.size <= 100) { "Sequência ausente ou extensa demais" }
    require(steps.all { it.name.isNotBlank() && it.delayMs != null && it.delayMs in 0..30_000 }) {
        "Nome de requisição ou intervalo inválido"
    }
    val fields = steps.flatMap { workshopFields(it.name) }.distinct()
    val readsByName = reads.groupBy(DdtRead::name)
    val reads = steps.mapNotNull { readsByName[it.name]?.singleOrNull() }
    return WorkshopPlan(steps, fields, reads.takeIf { it.size == steps.size && fields.isEmpty() },
        steps.any { workshopRequiresAuthentication(it.name) })
}

internal suspend fun simulateWorkshop(plan: WorkshopPlan, scenario: WorkshopScenario,
    onStep: (Int) -> Unit): WorkshopResult {
    for ((index, step) in plan.steps.withIndex()) {
        onStep(index + 1)
        delay(requireNotNull(step.delayMs).coerceIn(100, 1000))
        val accepted = withTimeoutOrNull(450) {
            if (index == plan.steps.lastIndex && scenario == WorkshopScenario.Timeout) delay(900)
            index != plan.steps.lastIndex || scenario != WorkshopScenario.Rejection
        }
        if (accepted == null) return WorkshopResult(index, "Tempo limite em ${step.name}")
        if (!accepted) return WorkshopResult(index, "Resposta negativa em ${step.name}")
    }
    return WorkshopResult(plan.steps.size, "Sequência concluída em simulação")
}
