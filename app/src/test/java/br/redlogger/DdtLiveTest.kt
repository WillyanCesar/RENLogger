package br.redlogger

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DdtLiveTest {
    private val target = DdtCanTarget("742", "762")
    private val read = DdtRead("Tensão", "22EF00", listOf(0x62, 0xEF, 0), 4, JsonObject(emptyMap()))

    @Test fun usesTargetAndRestoresObdHeaders() = runBlocking {
        val link = FakeLink("62EF007B")
        assertEquals("62EF007B", readDdtResponse(link, target, read))
        assertEquals(listOf("ATSH742", "ATCRA762", "22EF00", "ATSH7E0", "ATCRA7E8"), link.commands)
    }

    @Test fun restoresObdAfterNoResponseAndRejectsWriteBeforeSending() {
        val link = FakeLink("NO DATA")
        assertThrows(IllegalStateException::class.java) { runBlocking { readDdtResponse(link, target, read) } }
        assertEquals(listOf("ATSH7E0", "ATCRA7E8"), link.commands.takeLast(2))
        link.commands.clear()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { readDdtResponse(link, target, read.copy(requestHex = "2EEF00FF")) }
        }
        assertTrue(link.commands.isEmpty())
    }

    @Test fun reportsRestoreFailureToSession() {
        val link = FakeLink("62EF007B", reject = "ATCRA7E8")
        assertThrows(DdtTransportFailure::class.java) {
            runBlocking { readDdtResponse(link, target, read) }
        }
        assertNull(DdtCanTarget.from(DdtEntry("arquivo", "", protocol = "CAN", tx = "7DF", rx = "762")))
    }

    @Test fun preservesNegativeReplyAndIdentifiesSessionRejection() {
        val link = FakeLink("7F227F")
        val failure = assertThrows(DdtResponseMismatch::class.java) {
            runBlocking { readDdtResponse(link, target, read) }
        }
        assertEquals("7F227F", failure.raw)
        assertTrue(failure.message.orEmpty().contains("0x7F"))
        assertEquals(listOf("ATSH7E0", "ATCRA7E8"), link.commands.takeLast(2))
    }

    private class FakeLink(private val reply: String, private val reject: String? = null) : ElmLink {
        val commands = mutableListOf<String>()
        override suspend fun exchange(command: String): String {
            commands.add(command)
            return when {
                command == reject -> "?"
                command.startsWith("AT") -> "OK"
                else -> reply
            }
        }
        override fun close() = Unit
    }
}
