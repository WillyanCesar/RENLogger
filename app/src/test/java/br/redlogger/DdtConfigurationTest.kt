package br.redlogger

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DdtConfigurationTest {
    private val identity = RenaultIdentity(68, "001", "00DC", "1000")
    private val signature = "6180000000000044303031200000000000DC1000000000000000"
    private fun ecu(group: String = "Cluster", field: String = "Language_CF", bit: Int = 0): RenaultModule {
        val module = CatalogModule("cluster.json", "Painel", group, "CAN", "7A", identities = setOf(identity))
        return RenaultModule(module, injectionCanTarget, Json.parseToJsonElement("""
            {"endian":"Big","requests":[
                {"name":"read","sentbytes":"220101","minbytes":4,"receivebyte_dataitems":{"$field":{"firstbyte":4}}},
                {"name":"write","sentbytes":"2E01010B","replybytes":"6E0101","deny_sds":[],
                 "sendbyte_dataitems":{"$field":{"firstbyte":4,"bitoffset":$bit}}}],
             "data":{"$field":{"lists":{"11":"French","27":"Portuguese Brazilian","255":"Not used"}}}}
        """).jsonObject)
    }

    @Test fun acceptsOnlyAnEntireCataloguedDisplayFieldAndAnOfferedValue() {
        val field = ecu().configurations.single()
        assertEquals("1B", field.payload("27"))
        assertThrows(IllegalArgumentException::class.java) { field.payload("255") }
        assertThrows(IllegalArgumentException::class.java) { field.currentPayload("6201011B00") }
        assertTrue(ecu(group = "Injection").configurations.isEmpty())
        assertTrue(ecu(field = "Brake pedal").configurations.isEmpty())
        assertTrue(ecu(bit = 7).configurations.isEmpty())
    }

    @Test fun recordsPreviousValueAndChecksTheSameDidAfterWrite() = runBlocking {
        val module = ecu()
        val config = module.configurations.single()
        var live = "0B"
        val calls = mutableListOf<String>()
        val result = executeDdtChanges(module, identity, listOf(DdtConfigurationChange(config, "27")), read = { _, read ->
            calls += read.requestHex
            if (read.requestHex == "2180") signature else "620101$live"
        }, audit = {}, saveOriginal = { calls += "backup $it" }, write = { value -> calls += "2E0101$value"; live = value })
        assertEquals(DdtConfigurationResult("0B", "1B", true), result)
        assertEquals(listOf("2180", "220101", "backup 6201010B", "2E01011B", "220101"), calls)
    }

    @Test fun leavesMismatchUnconfirmedAndNeverResendsTheWrite() {
        val module = ecu()
        var writes = 0
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                executeDdtConfiguration(module, identity, module.configurations.single(), "27",
                    read = { _, read -> if (read.requestHex == "2180") signature else "6201010B" },
                    audit = {}, write = { writes++ })
            }
        }
        assertEquals(1, writes)
    }

    @Test fun reviewsAndWritesTwoTogglesInOneRegisterWhilePreservingOtherBits() = runBlocking {
        val first = "DisplayableLanguage_P2_CF.French"
        val second = "DisplayableLanguage_P2_CF.English"
        val positions = """{"$first":{"firstbyte":4,"bitoffset":7},"$second":{"firstbyte":4,"bitoffset":6}}"""
        val toggle = """{"bitscount":1,"lists":{"0":"Not displayable","1":"Displayable"}}"""
        val root = Json.parseToJsonElement("""{"requests":[
            {"name":"read","sentbytes":"220111","minbytes":4,"receivebyte_dataitems":$positions},
            {"name":"write","sentbytes":"2E011100","replybytes":"6E0111","sendbyte_dataitems":$positions}],
            "data":{"$first":$toggle,"$second":$toggle}}""").jsonObject
        val entry = CatalogModule("cluster.json", "Painel", "Cluster", "CAN", "7A", identities = setOf(identity))
        val module = RenaultModule(entry, injectionCanTarget, root)
        val request = requireNotNull(module.reader.customization("write"))
        val fields = request.fields.associateBy { it.name }
        val draft = requireNotNull(approvedDdtDraft(module.configurations, request,
            mapOf(fields.getValue(first) to "0", fields.getValue(second) to "1")))

        val french = draft[0].field
        val english = draft[1].field
        assertThrows(IllegalArgumentException::class.java) {
            validateDdtChanges(listOf(draft[0], draft[1].copy(field = english.copy(packing = french.packing))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateDdtChanges(listOf(draft[0], draft[1].copy(field = english.copy(writeRequest = "outro"))))
        }

        var live = "A1"
        val calls = mutableListOf<String>()
        val result = executeDdtChanges(module, identity, draft, read = { _, read ->
            calls += read.requestHex
            if (read.requestHex == "2180") signature else "620111$live"
        }, audit = {}, write = { value -> calls += "2E0111$value"; live = value })
        assertEquals(DdtConfigurationResult("A1", "A2", true), result)
        assertEquals(listOf("2180", "220111", "2E0111A2", "220111"), calls)

        calls.clear()
        live = "A1"
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                executeDdtChanges(module, identity, draft, read = { _, read ->
                    calls += read.requestHex
                    if (read.requestHex == "2180") signature else "620111$live"
                }, audit = {}, write = { value ->
                    calls += "2E0111$value"
                    live = "A6"
                })
            }
        }
        assertEquals(listOf("2180", "220111", "2E0111A2", "220111"), calls)
    }
}
