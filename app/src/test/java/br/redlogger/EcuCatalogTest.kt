package br.redlogger

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EcuCatalogTest {
    @TempDir lateinit var directory: Path

    @Test fun keepsUnavailableRowsAndPlansUniquePhysicalTargets() = runBlocking {
        val file = directory.resolve("ecu.zip").toFile()
        val row = """{"address":"26","group":"BCM","protocol":"CAN"}"""
        val obd = """{"obd":{"funcaddr":"26","protocol":"CAN","send_id":"745","recv_id":"765","baudrate":500000}}"""
        ZipOutputStream(file.outputStream()).use { zip ->
            fun add(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
            add("db.json", """{"a.json":$row,"b.json":$row,"missing.json":$row}""")
            add("08_Carroceria_Acesso_Portas_Bancos_e_Energia/BCM/a.json", obd)
            add("08_Carroceria_Acesso_Portas_Bancos_e_Energia/BCM/a.json.layout", "{}")
            add("b.json", obd)
        }
        val archive = EcuArchive(file)
        val modules = archive.modules()
        assertEquals(3, modules.size)
        assertEquals(setOf("08_Carroceria_Acesso_Portas_Bancos_e_Energia"), modules.map { it.category }.toSet())
        assertEquals("{}", archive.entry("a.json.layout"))
        assertEquals(listOf("a.json"), modules.filter { it.available }.map { it.filename })
        assertFalse(modules.single { it.filename == "missing.json" }.hasDefinition)
        assertTrue(includeUnavailableModules(modules).any { it.name == "ABS/ESP" && !it.available })
        val target = archive.scanTargets(modules).single()
        assertEquals(DdtCanTarget("745", "765"), target.target)
        assertEquals(setOf("a.json", "b.json"), target.modules.map { it.filename }.toSet())
    }

    @Test fun originalZipProvidesTargetsAcrossCategories() = runBlocking {
        val file = sequenceOf(File("ecu.zip"), File("../ecu.zip")).firstOrNull(File::isFile)
        assumeTrue(file != null)
        val archive = EcuArchive(requireNotNull(file))
        val targets = archive.scanTargets(archive.modules())
        assertTrue(targets.size > 20, "Poucos endereços CAN extraídos do ECU.zip")
        assertTrue(targets.any { it.target == DdtCanTarget("745", "765") })
        assertTrue(targets.any { it.target == injectionCanTarget })
        println("${targets.size} endereços físicos para ${targets.sumOf { it.modules.size }} definições CAN")
    }

    @Test fun usesReadOnlyUdsFallbackAndKeepsTheExactMatch() = runBlocking {
        val module = CatalogModule("bcm.json", "BCM", "BCM", "CAN", "26",
            identities = setOf(RenaultIdentity(68, "CONTINENTAL", "AB01", "0002")))
        val target = EcuScanTarget(DdtCanTarget("745", "765"), listOf(module))
        val queried = mutableListOf<String>()
        val result = scanEcu(target) { physical, request ->
            assertEquals(target.target, physical)
            queried += request.requestHex
            when (request.requestHex) {
                "2180" -> throw DdtNoResponse()
                "22F1A0" -> "62 F1 A0 44"
                "22F18A" -> "62 F1 8A 43 4F 4E 54 49 4E 45 4E 54 41 4C 20 00"
                "22F194" -> "62 F1 94 41 42 30 31"
                "22F195" -> "62 F1 95 30 30 30 32"
                else -> error("Comando inesperado")
            }
        }
        assertEquals(listOf(module), result.matches)
        assertEquals(listOf("2180", "22F1A0", "22F18A", "22F194", "22F195"), queried)
        assertEquals("Sem resposta", scanEcu(target) { _, _ -> throw DdtNoResponse() }.message)
    }
}
