package br.redlogger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File

class DdtDecimalTest {
    @Test fun convertsLocalizedAndSignedValuesWithoutRounding() {
        val field = requireNotNull(ddtDecimalField(Json.parseToJsonElement(
            """{"bitscount":8,"scaled":true,"signed":true,"step":1,"offset":2,"divideby":2}"""
        ).jsonObject))
        assertEquals("0xFD", field.preview("-0,5"))
        assertEquals("0x7F", field.preview("64,5"))
        assertThrows(IllegalArgumentException::class.java) { field.preview("65") }
        assertThrows(IllegalArgumentException::class.java) { field.preview("1,25") }
        assertThrows(IllegalArgumentException::class.java) { field.preview("0xFF") }
    }

    @Test fun identifiesScaledInputsFromTheOriginalRenaultLayouts() {
        val fixtures = System.getenv("RED_LOGGER_DDT_FIXTURES")
        org.junit.jupiter.api.Assumptions.assumeTrue(!fixtures.isNullOrBlank())
        val inputs = File(requireNotNull(fixtures)).listFiles().orEmpty().filter { it.name.endsWith(".json") }
        val supported = inputs.sumOf { definition ->
            val layout = File(definition.path + ".layout")
            val reader = DdtReader(Json.parseToJsonElement(definition.readText().removePrefix("\uFEFF")).jsonObject)
            parseDdtLayout(Json.parseToJsonElement(layout.readText().removePrefix("\uFEFF")).jsonObject)
                .screens.values.flatMap { it.inputs }.count { reader.decimalInput(it) != null }
        }
        assertTrue(supported > 0, "Nenhum campo decimal localizado nas telas Renault originais")
    }
}
