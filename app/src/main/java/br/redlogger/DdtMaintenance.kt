package br.redlogger

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal enum class MaintenanceReset(val label: String, val request: String, val command: String,
    val counter: String, val counterField: String) {
    Oil("Troca de óleo", "RoutineControl.OilDrainReset_V2", "3101500200", "22280A", "MSCGeneralOdoOilChgTarget"),
    Service("Revisão periódica", "RoutineControl.ServiceReset_V2", "3101500500", "222809", "MSCGeneralOdoServiceTarget");

    val reply get() = "71" + command.drop(2)
}

internal data class ResetPlan(val operation: MaintenanceReset, val waitMs: Long, val counter: DdtRead)

internal fun RenaultModule.maintenancePlans(layout: DdtLayout): List<ResetPlan> {
    if (module.group !in setOf("TDB", "Tableau de bord", "Cluster", "METER")) return emptyList()
    fun fixed(name: String, command: String, reply: String): JsonObject? {
        val node = reader.uniqueRequest(name) ?: return null
        if (node.identText("sentbytes") != command || node.identText("replybytes") != reply) return null
        if (node["deny_sds"]?.let { it !is JsonArray || it.isNotEmpty() } == true) return null
        if (node["sendbyte_dataitems"]?.let { it !is JsonObject || it.isNotEmpty() } == true) return null
        return node
    }
    val extended = "StartDiagnosticSession.Extended"
    fixed(extended, "1003", "5003") ?: return emptyList()
    fixed("StartDiagnosticSession.Default", "1001", "5001") ?: return emptyList()
    return MaintenanceReset.entries.mapNotNull { reset ->
        val request = fixed(reset.request, reset.command, reset.reply) ?: return@mapNotNull null
        val status = (request["receivebyte_dataitems"] as? JsonObject)
            ?.get("RoutineStatusRecord.RoutineInfo") as? JsonObject ?: return@mapNotNull null
        if (status.identText("firstbyte") != "5" || status.identText("bitoffset") != "4" ||
            request.identText("minbytes") != "5") return@mapNotNull null
        val counter = reader.reads.singleOrNull { it.requestHex == reset.counter && reset.counterField in it.fields }
            ?: return@mapNotNull null
        val steps = layout.screens.values.flatMap { it.actions }.map { it.steps }
            .filter { it.map(WorkshopStep::name) == listOf(extended, reset.request) }.distinct().singleOrNull()
            ?: return@mapNotNull null
        val wait = steps.last().delayMs ?: return@mapNotNull null
        if (steps.first().delayMs != 0L || wait !in 0L..1000L) return@mapNotNull null
        ResetPlan(reset, wait, counter)
    }
}

internal suspend fun runMaintenance(plan: ResetPlan, ensureRequested: () -> Unit,
    exchange: suspend (String) -> String, audit: (String) -> Unit): String {
    val reset = plan.operation
    var sent = false
    var disconnected = false
    try {
        val open = exchange("1003")
        check(open.startsWith("5003")) { "Sessão estendida recusada" }
        try {
            delay(plan.waitMs)
            ensureRequested()
            audit("${reset.label} · envio autorizado")
            sent = true
            val reply = exchange(reset.command)
            check(reply == reset.reply) { "Fim da rotina sem confirmação · $reply" }
            audit("${reset.label} · rotina encerrada pela ECU")
        } catch (e: Exception) {
            disconnected = isElmConnectionFailure(e) || e is CancellationException
            throw e
        } finally {
            if (!disconnected) check(exchange("1001").startsWith("5001")) { "Retorno à sessão padrão sem confirmação" }
        }
        return "${reset.label} · rotina concluída"
    } catch (e: Exception) {
        val state = if (sent) "resultado a verificar antes de repetir" else "operação interrompida antes do reset"
        audit("${reset.label} · $state · ${e.message.orEmpty()}")
        throw e
    }
}
