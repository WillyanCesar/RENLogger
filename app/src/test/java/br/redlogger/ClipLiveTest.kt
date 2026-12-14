package br.redlogger

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ClipLiveTest {
    private fun signature(value: Int) = ClipIdFrame("2180", listOf(0x61, 0x80), listOf(ClipIdByte(1, 0xF0, value)))
    private fun module(ref: String, frame: ClipIdFrame) = ClipModule(ref, "Injeção", "1", "CAN", "CAN",
        "FG$ref", "SG$ref", "STD_B", "7A", "7E0", "7E8", "6/14", setOf("500000"), listOf(frame))
    private val original = module("A", signature(0x50))
    private val formula = ClipFormula("M*2", listOf(ClipMnemonic("M", "222449", "622449", 4, 0, 8, false, false)))
    private fun vehicle(vararg modules: ClipModule) = ClipVehicle("Teste", "1", "X", "1", modules.toList())

    @Test fun confirmsUniqueEcuBeforeReadingTheParameter() = runBlocking {
        val route = clipLiveRoute(vehicle(original, module("B", signature(0xA0))), original, ElmProtocol.CAN_11_500)
        val seen = mutableListOf<String>()
        val frames = readClipLive(route, formula) { target, query ->
            assertEquals(injectionCanTarget, target)
            seen.add(query.requestHex)
            if (query.requestHex == "2180") "61805B" else "62244906"
        }
        assertEquals(listOf("2180", "222449"), seen)
        assertEquals("12", formula.evaluate(frames))
    }

    @Test fun refusesAnAmbiguousEcuWithoutReadingTheParameter() {
        val route = clipLiveRoute(vehicle(original, module("B", signature(0x50))), original, ElmProtocol.CAN_11_500)
        val seen = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) {
            runBlocking { readClipLive(route, formula) { _, query -> seen.add(query.requestHex); "61805B" } }
        }
        assertEquals(listOf("2180"), seen)
        assertThrows(IllegalArgumentException::class.java) {
            clipLiveRoute(vehicle(original), original, ElmProtocol.CAN_11_250)
        }
    }

    @Test fun interpretsClipRanksAndRejectsSignaturesThatOnlyEchoTheRequest() {
        val read = """
            <ECUInformations><Ids><IdFrame request="22F194" response="62" length="4"/>
            <IdByte rank="%s" mask="FF" value="%s"/></Ids></ECUInformations>
        """.trimIndent()
        val real = parseClipIdentification(parseClipXml(read.format("1", "4D").byteInputStream(), 4096)).single()
        assertTrue(real.matches("62F1944D"))
        assertFalse(real.matches("62F194"))
        assertFalse(real.matches("62F1934D"))
        assertTrue(parseClipIdentification(parseClipXml(read.format("0", "94").byteInputStream(), 4096)).isEmpty())
    }
}
