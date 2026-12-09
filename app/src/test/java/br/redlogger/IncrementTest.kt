package br.redlogger

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.util.zip.ZipInputStream

class IncrementTest {
    @TempDir lateinit var directory: Path

    @Test fun freezeFrameFromSimulator() = runBlocking {
        val frame = readFreezeFrame(Simulator())
        assertEquals("P0420", frame.code)
        assertEquals(80.0, frame.readings.single().value)
    }

    @Test fun refusesDifferentFrameNumber() {
        val link = object : ElmLink {
            override suspend fun exchange(command: String) = "4202010420"
            override fun close() = Unit
        }
        assertThrows(IllegalStateException::class.java) { runBlocking { readFreezeFrame(link) } }
    }

    @Test fun persistsDistinctDdtDefinitions() {
        val folder = directory.resolve("ddt").toFile()
        val library = DdtLibrary(folder)
        val json = """{"ecuname":"Exemplo","obd":{"protocol":"CAN","send_id":"742","recv_id":"762","funcaddr":"04"},"requests":[]}"""
        library.save("primeiro.json", json)
        library.save("copia.json", json)
        library.save("telas.json.layout", """{"screens":{"Ler dados":{}},"categories":{}}""")
        val results = DdtLibrary(folder).list()
        assertEquals(listOf("primeiro.json", "telas.json.layout"), results.map { it.name })
        assertEquals("742", results.first().tx)
        assertEquals(listOf("Ler dados"), results.last().screens)
    }

    @Test fun keepsSessionsAndExportsOriginalCsvInZip() {
        val legacy = directory.resolve("ultima-sessao.csv").toFile().apply { writeText("original") }
        val store = SessionArchive(directory.resolve("sessoes").toFile(), legacy)
        val pending = directory.resolve("pending.csv").toFile().apply { writeText("nova sessão") }
        store.commit(pending)
        val saved = store.list().single { it.id != legacy.name }
        assertEquals(2, store.list().size)
        val output = ByteArrayOutputStream()
        store.write(saved.id, output, true)
        ZipInputStream(output.toByteArray().inputStream()).use {
            assertEquals("telemetria.csv", it.nextEntry.name)
            assertEquals("nova sessão", it.readBytes().decodeToString())
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.write("../private.csv", output, false)
        }
    }

    @Test fun reviewsMultilineRawResponseAndPreservesZero() {
        val row = listOf("2026-01-01T00:00:00Z", "1234", "Simulação", "07", "0.0", "%",
            "ok", "Aquecimento", "Aquecimento", "410780\r\n\"OK\"").joinToString(",") { csvField(it) }
        val csv = "utc,elapsed_ms,source,pid,value,unit,quality,phase,event,raw\r\n$row\r\n"
        val review = csv.reader().buffered().use(::readSessionReview)
        assertEquals(1L, review.count)
        assertEquals(0.0, review.tail.single().value)
        assertEquals("410780\r\n\"OK\"", review.tail.single().raw)
        assertEquals(listOf("1s · Aquecimento"), review.markers)
    }
}
