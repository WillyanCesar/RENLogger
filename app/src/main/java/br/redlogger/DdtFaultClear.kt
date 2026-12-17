package br.redlogger

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal fun declaresDdtFaultClear(request: JsonObject): Boolean {
    if (!request.identText("sentbytes").orEmpty().filterNot(Char::isWhitespace).equals("14FFFFFF", true) ||
        !request.identText("replybytes").orEmpty().filterNot(Char::isWhitespace).equals("54", true)) return false
    val fields = request["sendbyte_dataitems"]
    val restrictions = request["deny_sds"]
    return (fields == null || fields is JsonObject && fields.isEmpty()) &&
        (restrictions == null || restrictions is JsonArray && restrictions.isEmpty())
}

internal data class DdtFaultClearResult(val remaining: List<ModuleFaultRecord>, val raw: String, val executed: Boolean)

internal suspend fun executeDdtFaultClear(ecu: RenaultModule, expected: RenaultIdentity,
    read: suspend (DdtCanTarget, DdtRead) -> String,
    beforeClear: (List<ModuleFaultRecord>, String) -> Unit,
    clear: suspend () -> String,
    acknowledged: () -> Unit): DdtFaultClearResult {
    require(ecu.canClearFaults) { "A definição não declara uma limpeza DTC compatível" }
    val request = checkNotNull(ecu.faults)
    val identification = scanEcuWithSessions(EcuScanTarget(ecu.target, listOf(ecu.module)), read)
    check(identification.identity == expected && identification.matches.singleOrNull() == ecu.module) {
        "A identificação atual da ECU não corresponde ao módulo confirmado"
    }
    val before = read(ecu.target, request)
    val records = moduleFaultRecords(request, before, ecu.names)
    if (records.isEmpty()) return DdtFaultClearResult(records, before, false)
    beforeClear(records, before)
    check(clear() == "54") { "A ECU não confirmou a limpeza dos DTCs" }
    acknowledged()
    val after = read(ecu.target, request)
    return DdtFaultClearResult(moduleFaultRecords(request, after, ecu.names), after, true)
}
