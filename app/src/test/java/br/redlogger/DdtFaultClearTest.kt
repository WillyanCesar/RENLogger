package br.redlogger

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DdtFaultClearTest {
    private val signature = "6180000000000044303031200000000000DC1000000000000000"
    private val identity = RenaultIdentity(68, "001", "00DC", "1000")
    private fun ecu(command: String = "14FFFFFF"): RenaultModule {
        val module = CatalogModule("ecu.json", "Injeção", "Injection", "CAN", "7A", identities = setOf(identity))
        return RenaultModule(module, injectionCanTarget, Json.parseToJsonElement("""
            {"requests":[{"sentbytes":"1902AF"},{"sentbytes":"$command","replybytes":"54","deny_sds":[]}]}
        """).jsonObject)
    }

    @Test fun identifiesReadsAndClearsOnceThenChecksRemainingFaults() = runBlocking {
        val calls = mutableListOf<String>()
        var faultReads = 0
        val result = executeDdtFaultClear(ecu(), identity, read = { _, request ->
            calls += request.requestHex
            if (request.requestHex == "2180") signature
            else if (++faultReads == 1) "5902FF01300908" else "5902FF"
        }, beforeClear = { before, _ ->
            assertEquals("013009", before.single().code)
            calls += "audit"
        }, clear = { calls += "14FFFFFF"; "54" }, acknowledged = { calls += "ack" })
        assertTrue(result.executed)
        assertTrue(result.remaining.isEmpty())
        assertEquals(listOf("2180", "1902AF", "audit", "14FFFFFF", "ack", "1902AF"), calls)
    }

    @Test fun rejectsAnUnverifiedEcuAndSkipsClearWhenNoFaultWasRead() = runBlocking {
        assertFalse(ecu("14000000").canClearFaults)
        assertThrows(IllegalStateException::class.java) {
            runBlocking { executeDdtFaultClear(ecu(), identity.copy(version = "9999"),
                read = { _, _ -> signature }, beforeClear = { _, _ -> fail<Unit>("Identidade divergente") },
                clear = { fail<String>("Não enviar limpeza") }, acknowledged = {}) }
        }
        val result = executeDdtFaultClear(ecu(), identity, read = { _, request ->
            if (request.requestHex == "2180") signature else "5902FF"
        }, beforeClear = { _, _ -> fail<Unit>("Sem DTC para limpar") },
            clear = { fail<String>("Não enviar limpeza") }, acknowledged = {})
        assertFalse(result.executed)
    }
}
