package br.redlogger

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File

class RenaultDiagnosticsTest {
    private fun module(tx: String, rx: String): RenaultModule {
        val root = Json.parseToJsonElement("""{
            "requests":[{"name":"Sensors","sentbytes":"220101","minbytes":5,
              "receivebyte_dataitems":{"A":{"firstbyte":4},"B":{"firstbyte":5}}},
              {"sentbytes":"1902AF"}],
            "data":{"A":{"unit":"V"},"B":{"unit":"C"}},
            "devices":[{"dtc":4660,"name":"Sensor"}]}""").jsonObject
        return RenaultModule(CatalogModule("$tx.json", tx, "ABS", "CAN", "01"), DdtCanTarget(tx, rx), root)
    }

    @Test fun validatesUdsAndLegacyFrames() {
        val ecu = module("740", "760")
        val read = requireNotNull(ecu.faults)
        val result = decodeModuleFaults(read, "5902FF12345609AABBCC04", ecu.names)
        assertEquals(2, result.size)
        assertEquals("DTC 123456 · Sensor · status 0x09 · presente · confirmada", result.first())
        assertTrue(result.last().endsWith("pendente"))
        assertTrue(decodeModuleFaults(read, "5902AF", emptyMap()).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { decodeModuleFaults(read, "5902FF123456", emptyMap()) }
        assertThrows(IllegalStateException::class.java) { decodeModuleFaults(read, "7F1911", emptyMap()) }
        val legacy = requireNotNull(faultRead("17FF00"))
        assertEquals("DTC 1234 · Sensor · status 0x40", decodeModuleFaults(legacy, "5701123440", ecu.names).single())
        assertThrows(IllegalArgumentException::class.java) { decodeModuleFaults(legacy, "5702123440", ecu.names) }
        assertNull(faultRead("14FFFFFF"))
        assertNull(faultRead("190200"))
    }

    @Test fun groupsFieldsByAddressAndRecordsMixedSession() = runBlocking {
        val modules = listOf(module("740", "760"), module("741", "761"))
        val watches = modules.flatMap { ecu -> listOf("A","B").map { Watch(ecu, ecu.reader.reads.single(), it) } }
        val groups = watchGroups(watches)
        assertEquals(2, groups.size)
        val commands = mutableListOf<String>()
        val rows = mutableListOf("utc,elapsed_ms,source,pid,value,unit,quality,phase,event,raw",
            "2026-01-01T00:00:00Z,10,OBD,0C,900,rpm,ok,,,410C")
        for (group in groups) {
            val values = pollGroup(group) { target, read ->
                commands += target.tx + read.requestHex
                if (target.tx == "740") "6201010102" else "6201010304"
            }
            for (watch in group) rows += values.getValue(watch.id).csv(watch, 30, "teste, frio")
        }
        assertEquals(listOf("740220101","741220101"), commands)
        assertTrue(rows[2].contains("\"1\",\"V\""))
        assertTrue(rows.last().contains("\"4\",\"C\""))
        val review = readSessionReview(rows.joinToString("\r\n").reader().buffered())
        assertEquals(5L, review.count)
        assertEquals(4, review.ddtCounts.size)
        assertEquals(20L, review.durationMs)
        assertEquals(900.0, review.statistics[12]?.average)
    }

    @Test fun isolatesTimeoutAndRejectsShortValues() = runBlocking {
        val ecu = module("740", "760")
        val group = listOf(Watch(ecu, ecu.reader.reads.single(), "A"))
        assertNull(pollGroup(group) { _, _ -> throw DdtNoResponse() }.values.single().value)
        assertNull(pollGroup(group) { _, _ -> "62010101" }.values.single().value)
        assertEquals("1", pollGroup(group) { _, _ -> "6201010102" }.values.single().value)
    }

    @Test fun readsRealDefinitions() {
        val dir = System.getenv("RED_LOGGER_DDT_FIXTURES")
        org.junit.jupiter.api.Assumptions.assumeTrue(dir != null)
        val files = File(requireNotNull(dir)).listFiles().orEmpty().filter { it.extension == "json" }
        assertEquals(5, files.size)
        for (file in files) {
            val root = Json.parseToJsonElement(file.readText()).jsonObject
            val obd = root.getValue("obd").jsonObject
            val entry = CatalogModule(file.name, file.name, "", "CAN", requireNotNull(obd.identText("funcaddr")))
            val ecu = RenaultModule(entry, requireNotNull(catalogCanTarget(entry, obd)), root)
            assertNotNull(ecu.faults, file.name)
            assertTrue(ecu.reader.reads.isNotEmpty())
            assertTrue(ecu.names.isNotEmpty())
        }
    }
    @Test fun bindsMatchingDefinitionAndReadsAbsThroughAdapter() = runBlocking {
        val zip = listOf(File("ecu.zip"), File("../ecu.zip")).firstOrNull { it.isFile }
        org.junit.jupiter.api.Assumptions.assumeTrue(zip != null)
        val archive = EcuArchive(requireNotNull(zip))
        val modules = archive.modules().filter { it.group.startsWith("ABS", true) && it.identities.isNotEmpty() }
        val target = archive.scanTargets(modules).first { scan ->
            scan.modules.any { module ->
                archive.entry(module.filename).contains("1902FF", true)
            }
        }
        val module = target.modules.first { archive.entry(it.filename).contains("1902FF", true) }
        val identity = module.identities.first { it.diagnosticVersion in 0..255 }
        val found = scanEcu(target) { _, request ->
            fun ascii(value: String) = value.map { hex(it.code) }.joinToString("")
            val body = when (request.requestHex) {
                "22F1A0" -> hex(identity.diagnosticVersion)
                "22F18A" -> ascii(identity.supplier)
                "22F194" -> ascii(identity.software)
                "22F195" -> ascii(identity.version)
                else -> throw DdtNoResponse()
            }
            request.prefix.joinToString("") { hex(it) } + body
        }
        assertTrue(module in found.matches)
        val ecu = RenaultModule(module, found.target.target, Json.parseToJsonElement(archive.entry(module.filename)).jsonObject)
        val request = requireNotNull(ecu.faults)
        val commands = mutableListOf<String>()
        val link = object : ElmLink {
            override suspend fun exchange(command: String): String {
                commands += command
                return if (command.startsWith("AT")) "OK" else "5902FF12345609"
            }
            override fun close() = Unit
        }
        val response = readDdtResponse(link, ecu.target, request)
        assertTrue(decodeModuleFaults(request, response, ecu.names).single().contains("123456"))
        assertEquals(listOf("ATSH" + ecu.target.tx, "ATCRA" + ecu.target.rx, request.requestHex,
            "ATSH7E0", "ATCRA7E8"), commands)
    }

}
