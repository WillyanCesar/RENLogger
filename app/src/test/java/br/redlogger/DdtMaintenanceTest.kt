package br.redlogger

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class DdtMaintenanceTest {
    private val oil = MaintenanceReset.Oil
    private val plan = ResetPlan(oil, 0, DdtRead("target", oil.counter, listOf(98, 40, 10), 7, JsonObject(emptyMap())))

    @Test fun sendsOnceAndClosesOnRejection() {
        val calls = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                runMaintenance(plan, {}, { command ->
                    calls += command
                    when (command) {
                        "1003" -> "5003"
                        "1001" -> "5001"
                        else -> "7101500201"
                    }
                }, {})
            }
        }
        assertEquals(listOf("1003", oil.command, "1001"), calls)
    }

    @Test fun acceptsOnlyTheExpectedCompletion() = runBlocking {
        val commands = mutableListOf<String>()
        runMaintenance(plan, {}, { command ->
            commands += command
            when (command) {
                "1003" -> "5003003201F4"
                "1001" -> "5001"
                else -> oil.reply
            }
        }, {})
        assertEquals(listOf("1003", oil.command, "1001"), commands)
    }

    @Test fun classifiesSignalsWithoutInventingNumericCodes() {
        val reader = DdtReader(Json.parseToJsonElement("""{"data":{"rpm":{"scaled":true},
            "running":{"bitscount":1},"temp":{"codeMR":"PR123"}}}""").jsonObject)
        assertEquals("PR", reader.family(plan.counter, "rpm"))
        assertEquals("ET", reader.family(plan.counter, "running"))
        assertEquals("PR123", reader.family(plan.counter, "temp"))
        assertEquals("ID", reader.family(plan.counter.copy(requestHex = "22F190"), "vin"))
    }

    @Test fun cancellationBeforeSendClosesSession() {
        val commands = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                runMaintenance(plan, { error("Cancelado") }, { command ->
                    commands += command
                    if (command == "1003") "5003" else "5001"
                }, {})
            }
        }
        assertEquals(listOf("1003", "1001"), commands)
    }

    @Test fun readsPanelDefinitionAndLayout() {
        val file = File("../ecu_catalogo_organizado.zip")
        assumeTrue(file.isFile)
        val archive = EcuArchive(file)
        val name = "AMD_Cluster_v1.0_20210421T150705.json"
        val root = Json.parseToJsonElement(archive.entry(name)).jsonObject
        val layout = parseDdtLayout(Json.parseToJsonElement(archive.entry("$name.layout")).jsonObject)
        val ecu = RenaultModule(CatalogModule(name, "Panel", "TDB", "CAN", "51"), DdtCanTarget("743", "763"), root)
        assertEquals(MaintenanceReset.entries.toSet(), ecu.maintenancePlans(layout).map { it.operation }.toSet())
        assertTrue(ecu.maintenancePlans(layout.copy(screens = emptyMap())).isEmpty())
    }
}
