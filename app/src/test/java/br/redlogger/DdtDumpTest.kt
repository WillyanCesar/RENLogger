package br.redlogger

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class DdtDumpTest {
    @Test fun importsOnlyUnambiguousPositiveReads() {
        val dump = """
            22 24 49:62 24 49 01 90
            22 24 4A:62 24 4A 00 01
            22244A:62244A0002
            2180:7F2178
            2E2449:6E2449
            22F190:62F1914142
        """.trimIndent()
        assertEquals(mapOf("222449" to "6224490190"), parseDdtDump(dump))
    }

    @Test fun permitsPositiveResponseFollowingPendingFrame() {
        assertEquals(listOf(0x01, 0x90), payload("7F2278\n6224490190", listOf(0x62, 0x24, 0x49)))
    }

    @Test fun matchesExtendedCatalogAddressOnlyAtItsBusRate() {
        val module = CatalogModule("ecu.json", "ECU", "ECM_29", "CAN", "15")
        val obd = Json.parseToJsonElement("""{
            "protocol":"CAN","funcaddr":"15","baudrate":250000,
            "send_id":"18DA15F1","recv_id":"18DAF115"
        }""").jsonObject
        assertEquals(DdtCanTarget("18DA15F1", "18DAF115"), catalogCanTarget(module, obd, ElmProtocol.CAN_29_250))
        assertEquals(null, catalogCanTarget(module, obd, ElmProtocol.CAN_29_500))
        assertEquals(null, catalogCanTarget(module, obd, ElmProtocol.CAN_11_250))
    }
}
