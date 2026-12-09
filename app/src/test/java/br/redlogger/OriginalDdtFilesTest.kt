package br.redlogger

import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class OriginalDdtFilesTest {
    @TempDir lateinit var storage: File

    @Test fun importsAndExercisesFiveOriginalPairs() {
        val location = System.getenv("RED_LOGGER_DDT_FIXTURES")
        assumeTrue(!location.isNullOrBlank(), "Indique a pasta com os cinco pares originais")
        val input = File(location!!)
        val files = input.listFiles().orEmpty().filter {
            it.isFile && (it.name.endsWith(".json") || it.name.endsWith(".json.layout"))
        }
        assertEquals(10, files.size)
        val library = DdtLibrary(storage)
        files.forEach { file -> library.save(file.name, file.readText().removePrefix("\uFEFF")) }
        val entries = library.list()
        assertEquals(10, entries.size)
        for (layout in entries.filter { it.name.endsWith(".json.layout") }) {
            val definition = requireNotNull(matchingDefinition(layout.name, entries)) { layout.name }
            val workspace = library.workspace(layout.storageKey!!, definition.storageKey)
            val reader = requireNotNull(workspace.reader)
            val screens = workspace.layout.screens.values
            val fields = screens.flatMap { it.displays }
            val linked = fields.count { workspace.read(it.request)?.fields?.containsKey(it.name) == true }
            assertTrue(linked > 0, layout.name)
            val source = Json.parseToJsonElement(File(input, definition.name).readText().removePrefix("\uFEFF")).jsonObject
            val templates = source.getValue("requests").jsonArray.map { it.jsonObject }
                .associateBy { it["name"]?.jsonPrimitive?.contentOrNull }
            var decoded = 0
            for (requestName in fields.map { it.request }.distinct()) {
                val read = workspace.read(requestName) ?: continue
                val template = templates[requestName]?.get("replybytes")?.jsonPrimitive?.contentOrNull ?: continue
                val sample = runCatching { reader.decode(read, template) }.getOrNull() ?: continue
                if (sample.any { it.value != null }) decoded++
            }
            assertTrue(decoded > 0, layout.name)
            val actions = screens.flatMap { it.actions }
            println("${definition.ecu}|${layout.name}|${screens.size}|${workspace.layout.categories.size}|" +
                "${fields.size}|$linked|${reader.reads.size}|$decoded|${actions.count(workspace::eligible)}|${actions.size}")
            if (definition.name.startsWith("GEP_")) {
                val read = requireNotNull(workspace.read("RDBLI _ System Frame"))
                val response = "61010C80".padEnd(read.minimum * 2, '0')
                val voltage = reader.decode(read, response).single { it.name == "Voltage" }
                assertEquals(DdtReading("Voltage", "12.5", "Volt"), voltage)
            }
        }
    }
}
