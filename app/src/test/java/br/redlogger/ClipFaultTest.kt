package br.redlogger

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ClipFaultTest {
    @Test fun mapsCatalogDfCodesAndKeepsUnknownFaults() {
        val labels = clipFaultLabels(
            listOf(ClipParameter("DF001", "Sensor de teste", "", "", "", "DEFAULT1")),
            mapOf("DEFAULT1" to """<Default codeDTC="304"/>""")
        )
        val uds = requireNotNull(clipFaultRequest("UDS"))
        val decoded = decodeClipFaults(uds, "5902FF0130090812345601", labels)
        assertEquals(listOf("013009", "123456"), decoded.map(ClipFault::dtc))
        assertEquals(ClipFaultLabel("DF001", "Sensor de teste"), decoded.first().description)
        assertTrue(decoded.first().status.contains("confirmada"))
        assertNull(decoded.last().description)
        assertEquals("0130", decodeClipFaults(requireNotNull(clipFaultRequest("STD_A")), "5701013080", labels).single().dtc)
        assertThrows(IllegalArgumentException::class.java) { decodeClipFaults(uds, "5902FF0130", labels) }
    }

    @Test fun readsFaultsOnlyAfterIdentityConfirmation() {
        val frame = ClipIdFrame("2180", listOf(0x61, 0x80), listOf(ClipIdByte(1, 0xFF, 0x42)))
        val module = ClipModule("A", "Injeção", "1", "CAN", "CAN", "FGA", "SGA", "STD_B",
            "7A", "7E0", "7E8", "6/14", setOf("500000"), listOf(frame))
        val vehicle = ClipVehicle("Teste", "1", "1", "1", listOf(module))
        val route = clipLiveRoute(vehicle, module, ElmProtocol.CAN_11_500)
        val commands = mutableListOf<String>()
        val raw = runBlocking { readClipFaults(route) { _, request ->
            commands.add(request.requestHex)
            if (request.requestHex == "2180") "618042" else "5902FF"
        } }
        assertEquals("5902FF", raw)
        assertEquals(listOf("2180", "1902AF"), commands)
        commands.clear()
        assertThrows(IllegalStateException::class.java) {
            runBlocking { readClipFaults(route) { _, request -> commands.add(request.requestHex); "618043" } }
        }
        assertEquals(listOf("2180"), commands)
        assertNull(clipFaultRequest("FAILFLAG"))
    }
}
