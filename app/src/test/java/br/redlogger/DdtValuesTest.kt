package br.redlogger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DdtValuesTest {
    @Test fun resolvesStatesNumbersAndUnknownCodesFromDefinitions() {
        val reader = DdtReader(Json.parseToJsonElement("""
            {"data":{
              "Power":{"bitscount":8,"lists":{"0":"OFF","1":"ON"}},
              "Enabled":{"bitscount":8,"lists":{"0":"false","1":"true"}},
              "Counter":{"bitscount":8},
              "Time":{"bitscount":8,"unit":"s"}
            },"requests":[
              {"name":"Read","sentbytes":"220101","receivebyte_dataitems":{
                "Power":{"firstbyte":4},"Enabled":{"firstbyte":5},"Counter":{"firstbyte":6},"Time":{"firstbyte":7}}},
              {"name":"Write","sentbytes":"2E010100","sendbyte_dataitems":{"Power":{"firstbyte":4}}}
            ]}
        """).jsonObject)
        val read = reader.reads.single()
        assertEquals(listOf("Ligado", "Não", "0x2A", "10"),
            reader.decode(read, "62 01 01 01 00 2A 0A").map { it.value })
        assertEquals(listOf("0x02", "Sim", "42", "10"),
            reader.decode(read, "62 01 01 02 01 2A 0A", decimalRaw = true).map { it.value })
        assertEquals(listOf("Desligado", "Ligado"),
            reader.inputOptions(DdtDisplay("Power", "Write")).map { it.label })
        assertTrue(reader.inputOptions(DdtDisplay("Enabled", "Write")).isEmpty())
    }

    @Test fun explainsTheThrottleLearningItemFromTheScreenshot() {
        val explanation = explainDdtItem("DataRead.Throttle valve offset - first learnings successfully done",
            DdtItemRole.Capture)
        assertEquals("Aprendizado inicial da posição da borboleta concluído", explanation.translation)
        assertTrue(explanation.purpose.contains("calibração"))
        assertEquals("Gravação", explainDdtItem("Écriture", DdtItemRole.Action).translation)
        assertNull(explainDdtItem("Unknown procedure", DdtItemRole.Action).translation)
    }

    @Test fun recognizesResetsFromProcedureNamesAndButtonRequests() {
        val basic = DdtScreen("Maintenance", emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertFalse(DdtSection.Resets.matches("Menu", basic))
        assertTrue(DdtSection.Resets.matches("Réinitialisation", basic))
        assertTrue(DdtSection.Resets.matches("Menu",
            basic.copy(actions = listOf(DdtAction("Appliquer", listOf(WorkshopStep("ECU_RESET_EEPROM", 0)))))))
    }
}
