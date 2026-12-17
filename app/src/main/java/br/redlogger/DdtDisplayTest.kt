package br.redlogger

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal enum class DdtDisplayTest(val label: String, val startName: String, val start: String,
    val startReply: String, val stopName: String) {
    White("Tela branca", "R_AFS_IO_START_DISPLAYTEST", "2F90050301", "6F90050301", "R_AFS_IO_STOP_DISPLAYTEST"),
    Black("Tela preta", "R_AFS_IO_START_DISPLAY_TEST_BLACK", "2F90050302", "6F9005", "R_AFS_IO_STOP_DISPLAY_TEST_BLACK");

    val stop get() = "2F900500"
    val stopReply get() = "6F9005"
}

internal fun ddtDisplayTests(module: CatalogModule, requests: List<JsonObject>): List<DdtDisplayTest> {
    if (module.group !in setOf("Navigation-UCC-ITM", "ITM(A-IVI)")) return emptyList()
    fun declares(name: String, request: String, reply: String): Boolean {
        val node = requests.filter { it.identText("name") == name }.singleOrNull() ?: return false
        val fields = node["sendbyte_dataitems"]
        val sessions = node["deny_sds"]
        return node.identText("sentbytes")?.filterNot(Char::isWhitespace).equals(request, true) &&
            node.identText("replybytes")?.filterNot(Char::isWhitespace).equals(reply, true) &&
            (fields == null || fields is JsonObject && fields.isEmpty()) &&
            (sessions == null || sessions is JsonArray && sessions.isEmpty())
    }
    return DdtDisplayTest.entries.filter { test ->
        declares(test.startName, test.start, test.startReply) && declares(test.stopName, test.stop, test.stopReply)
    }
}

internal const val displayTestDurationMs = 2_000L

internal suspend fun runDdtDisplayTest(
    ecu: RenaultModule,
    expected: RenaultIdentity,
    test: DdtDisplayTest,
    read: suspend (DdtCanTarget, DdtRead) -> String,
    speed: suspend () -> Double?,
    ensureRequested: () -> Unit,
    exchange: suspend (start: Boolean) -> Unit,
    audit: (String) -> Unit,
    hold: suspend (Long) -> Unit = { delay(it) }
) {
    require(test in ecu.displayTests) { "Teste de tela incompatível com esta definição DDT" }
    val identity = scanEcuWithSessions(EcuScanTarget(ecu.target, listOf(ecu.module)), read)
    check(identity.identity == expected && identity.matches.singleOrNull() == ecu.module) {
        "A identidade atual da ECU não corresponde ao módulo confirmado"
    }
    check(speed() == 0.0) { "O teste exige uma leitura atual de velocidade igual a 0 km/h" }
    ensureRequested()
    audit("${test.label} · início solicitado · ${test.start}")
    var failed: Exception? = null
    try {
        exchange(true)
        audit("${test.label} · início confirmado pela ECU")
        hold(displayTestDurationMs)
    } catch (failure: Exception) {
        failed = failure
        throw failure
    } finally {
        // An interrupted exchange may have reached the ECU. Attempt release on the same connection.
        try {
            withContext(NonCancellable) { withTimeout(5_000) { exchange(false) } }
            audit("${test.label} · encerramento confirmado pela ECU")
        } catch (stopFailure: Exception) {
            audit("${test.label} · encerramento sem confirmação · ${stopFailure.message.orEmpty()}")
            if (failed == null) throw stopFailure
            if (failed !== stopFailure) failed.addSuppressed(stopFailure)
        }
    }
}
