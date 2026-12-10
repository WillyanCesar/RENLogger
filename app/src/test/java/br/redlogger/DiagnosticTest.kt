package br.redlogger

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DiagnosticTest {
    @Test fun demoEndToEnd() = runBlocking {
        val obd = Obd(Simulator())
        assertEquals("ELM virtual", obd.setup())
        assertTrue(signals.all { it.pid in obd.discover() })
        val ltft = obd.sample(signals.first { it.pid == 7 }) { 123 }
        assertEquals(0.0, ltft.value)
        assertEquals(123L, ltft.elapsedMs)
        assertEquals(listOf("P0420"), obd.faults().first)
    }

    @Test fun acceptsEchoedAtCommandsAndNormalizesCase() = runBlocking {
        val link = object : ElmLink {
            override suspend fun exchange(command: String) = when (command) {
                "ATZ" -> "ATZ\r\nELM327 v1.5\r"
                "ATI" -> "ati\rELM327 v1.5\r"
                else -> "$command\r\n ok \r"
            }
            override fun close() = Unit
        }
        assertEquals("ELM327 v1.5", Obd(link).setup())
        assertEquals("410C1AF8", elmReply("010C", "01 0c\r\n410C1AF8\r"))
    }

    @Test fun keepsAdapterErrorInSetupMessage() {
        val link = object : ElmLink {
            override suspend fun exchange(command: String) = if (command == "ATZ") "ELM327" else "$command\r?\r"
            override fun close() = Unit
        }
        val failure = assertThrows(IllegalStateException::class.java) { runBlocking { Obd(link).setup() } }
        assertEquals("Adaptador recusou ATE0 (?)", failure.message)
    }

    @Test fun invalidResponseIsNotZero() = runBlocking {
        val link = object : ElmLink {
            override suspend fun exchange(command: String) = "NO DATA"
            override fun close() = Unit
        }
        assertNull(Obd(link).sample(signals.first()) { 1 }.value)
    }

    @Test fun validatesTransportPayload() {
        assertEquals(listOf(128), payload("SEARCHING...\r410780\r", listOf(65, 7)))
        assertNull(payload("4107XX", listOf(65, 7)))
        assertNull(payload("410680", listOf(65, 7)))
        assertEquals(listOf("P0420", "P0300", "P0171"), decodeFaults("008\r0:430304200300\r1:0171"))
        assertThrows(IllegalStateException::class.java) { decodeFaults("43020420") }
        assertEquals(emptyList<String>(), decodeFaults("4300"))
    }

    @Test fun inventoriesBothSchemas(): Unit {
        assertTrue(inspectDdt("ecu.json", """{"ecuname":"Teste","obd":{},"requests":[{}],"data":{"rpm":{}}}""")
            .summary.contains("1 requisições"))
        assertTrue(inspectDdt("ecu.json.layout", """{"screens":{"dashboard":{}}}""").summary.contains("1 telas"))
        assertThrows(IllegalArgumentException::class.java) { inspectDdt("x.json", "{}") }
    }

    @Test fun permitsMultilineCsvFields() {
        assertEquals("\"a\n\"\"b\"\"\"", csvField("a\n\"b\""))
    }
}
