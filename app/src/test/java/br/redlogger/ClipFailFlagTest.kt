package br.redlogger

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ClipFailFlagTest {
    private val definition = ClipParameter("DF001", "Indicador de teste", "", "", "", "DEFAULT1")
    private val entries = mapOf(
        "DEFAULT1" to """<Default>
            <Computation><Value>F</Value><Mnemo name="F"/></Computation>
            <Interpretation name="InfoPeriod"><Value>P</Value><Mnemo name="P"/></Interpretation>
        </Default>""",
        "Mnemonic\\F" to """<Mnemonic><MnemoDatas bitsLength="1"/><ServiceID name="S"/></Mnemonic>""",
        "Mnemonic\\P" to """<Mnemonic><MnemoDatas bitsLength="8"/><ServiceID name="S"/></Mnemonic>""",
        "Service\\S" to """<Service><Start><Request val="2112"/><Simple val="6112">
            <MnemoLocation name="F" startByte="3" startBit="7"/>
            <MnemoLocation name="P" startByte="4" startBit="0"/>
        </Simple></Start></Service>"""
    )

    @Test fun distinguishesPresentStoredAndUnavailableIndicators() {
        val rules = clipFailRules(listOf(definition), entries)
        fun status(frame: String) = evaluateClipFailFlags(rules, mapOf("2112" to frame)).single().status
        assertEquals(ClipFailStatus.Present, status("61120101"))
        assertEquals(ClipFailStatus.Stored, status("61120102"))
        assertEquals(ClipFailStatus.Absent, status("61120001"))
        assertEquals(ClipFailStatus.Unknown, status("61120103"))
        assertEquals(ClipFailStatus.Unknown, status("611201"))
        assertEquals(ClipFailStatus.Unknown, status("61130101"))
        assertEquals(ClipFailStatus.Unknown, evaluateClipFailFlags(rules, emptyMap()).single().status)
    }

    @Test fun keepsRulesWithoutPeriodOrReadableServicesIndeterminate() {
        val missingPeriod = entries + ("DEFAULT1" to """<Default>
            <Computation><Value>F</Value><Mnemo name="F"/></Computation>
        </Default>""")
        val rules = clipFailRules(listOf(definition), missingPeriod)
        assertEquals(ClipFailStatus.Unknown, evaluateClipFailFlags(rules, mapOf("2112" to "611201")).single().status)
        val unsupported = entries + ("Service\\S" to entries.getValue("Service\\S").replace("2112", "2E0012"))
        val invalid = clipFailRules(listOf(definition), unsupported)
        assertTrue(clipFailCommands(invalid).isEmpty())
        assertEquals(ClipFailStatus.Unknown, evaluateClipFailFlags(invalid, emptyMap()).single().status)
    }

    @Test fun sharesOneRequestForSeveralRulesAfterEcuConfirmation() = runBlocking {
        val signature = ClipIdFrame("2180", listOf(0x61, 0x80), listOf(ClipIdByte(1, 255, 0x42)))
        val module = ClipModule("M", "Teste", "1", "CAN", "CAN", "FG01", "SG01", "FAILFLAG",
            "7A", "7E0", "7E8", "6/14", setOf("500000"), listOf(signature))
        val vehicle = ClipVehicle("Teste", "1", "1", "1", listOf(module))
        val route = clipLiveRoute(vehicle, module, ElmProtocol.CAN_11_500)
        val rules = clipFailRules(listOf(definition, definition.copy(code = "DF002")), entries)
        val commands = mutableListOf<String>()
        val frames = readClipFailFlags(route, rules) { _, request ->
            commands += request.requestHex
            if (request.requestHex == "2180") "618042" else throw DdtNoResponse()
        }
        assertEquals(listOf("2180", "2112"), commands)
        assertTrue(evaluateClipFailFlags(rules, frames).all { it.status == ClipFailStatus.Unknown })
    }
}
