package br.redlogger

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DdtDisplayProcedureTest {
    private val identity = RenaultIdentity(68, "001", "00DC", "1000")
    private val signature = "6180000000000044303031200000000000DC1000000000000000"
    private fun module(group: String = "Navigation-UCC-ITM", stop: String = "2F900500"): RenaultModule {
        val target = CatalogModule("iv.json", "Multimídia", group, "CAN", "58", identities = setOf(identity))
        return RenaultModule(target, DdtCanTarget("747", "767"), Json.parseToJsonElement("""
            {"requests":[{"name":"R_AFS_IO_START_DISPLAYTEST","sentbytes":"2F90050301","replybytes":"6F90050301","deny_sds":[]},
                         {"name":"R_AFS_IO_STOP_DISPLAYTEST","sentbytes":"$stop","replybytes":"6F9005","deny_sds":[]}]}
        """).jsonObject)
    }

    @Test fun confirmsIdentityAndStationaryVehicleThenStopsAfterTwoSeconds() = runBlocking {
        val events = mutableListOf<String>()
        runDdtDisplayTest(module(), identity, DdtDisplayTest.White, read = { _, read ->
            events += read.requestHex
            signature
        }, speed = { events += "velocidade"; 0.0 }, ensureRequested = { events += "confirmação" },
            exchange = { start -> events += if (start) "início" else "fim" },
            audit = {}, hold = { events += it.toString() })
        assertEquals(listOf("2180", "velocidade", "confirmação", "início", "2000", "fim"), events)
    }

    @Test fun rejectsOtherModulesOrMissingStopAndDoesNotStartWhileMoving() {
        assertTrue(module(group = "ABS").displayTests.isEmpty())
        assertTrue(module(stop = "2F900600").displayTests.isEmpty())
        assertThrows(IllegalStateException::class.java) {
            runBlocking { runDdtDisplayTest(module(), identity, DdtDisplayTest.White,
                read = { _, _ -> signature }, speed = { 1.0 }, ensureRequested = {},
                exchange = { fail<Unit>("Não iniciar") }, audit = {}, hold = {}) }
        }
    }

    @Test fun attemptsStopEvenWhenTheStartReplyIsLost() {
        val sends = mutableListOf<Boolean>()
        assertThrows(DdtNoResponse::class.java) {
            runBlocking { runDdtDisplayTest(module(), identity, DdtDisplayTest.White,
                read = { _, _ -> signature }, speed = { 0.0 }, ensureRequested = {},
                exchange = { start -> sends += start; if (start) throw DdtNoResponse() },
                audit = {}, hold = { fail<Unit>("Início sem confirmação") }) }
        }
        assertEquals(listOf(true, false), sends)
    }
}
