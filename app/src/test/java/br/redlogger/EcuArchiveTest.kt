package br.redlogger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

class EcuArchiveTest {
    @Test fun opensOriginalCatalogAndEngineLayout() {
        val file = sequenceOf(File("ecu.zip"), File("../ecu.zip")).firstOrNull(File::isFile)
        assumeTrue(file != null, "ECU.zip não está disponível")
        val archive = EcuArchive(requireNotNull(file))
        val modules = archive.modules()
        assertTrue(modules.size > 4000)
        val engine = modules.first { it.filename.startsWith("EMS312x", ignoreCase = true) }
        val reader = DdtReader(Json.parseToJsonElement(archive.entry(engine.filename)).jsonObject)
        val layout = parseDdtLayout(Json.parseToJsonElement(archive.entry(engine.filename + ".layout")).jsonObject)
        val workspace = DdtWorkspace(layout, reader)
        assertTrue(layout.screens.values.flatMap { it.displays }.any {
            workspace.read(it.request)?.fields?.containsKey(it.name) == true
        })
    }
}
