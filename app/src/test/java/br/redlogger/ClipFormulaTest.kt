package br.redlogger

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ClipFormulaTest {
    private val fragments = linkedMapOf(
        "Parameter\\REF" to "<Parameter><Computation><Value>M*0.5+N/2</Value><Mnemo name='M'/><Mnemo name='N'/></Computation></Parameter>",
        "Mnemonic\\M" to "<Mnemonic><MnemoDatas littleEndian='1' type='SNUM16' bitsLength='16'/><ServiceID name='S1'/></Mnemonic>",
        "Mnemonic\\N" to "<Mnemonic><MnemoDatas type='UNUM8' bitsLength='4'/><ServiceID name='S2'/></Mnemonic>",
        "Service\\S1" to "<Service><Start><Request val='222449'/><Simple val='62'><MnemoLocation name='M' startByte='4' startBit='0'/></Simple></Start></Service>",
        "Service\\S2" to "<Service><Start><Request val='2112'/><Simple val='6112'><MnemoLocation name='N' startByte='3' startBit='0'/></Simple></Start></Service>"
    )

    @Test fun readsPlainAndEncodedSgAndComputesFromTwoReplies() {
        for (encoded in listOf(false, true)) {
            val decoded = parseClipOptimizer(sg(fragments, encoded))
            assertEquals(fragments, decoded)
            val formula = clipFormula(decoded, "REF")
            assertEquals(listOf("222449", "2112"), formula.commands)
            assertEquals("-48", formula.evaluate(mapOf("222449" to "62 24 49 9C FF", "2112" to "611250")))
        }
    }

    @Test fun rejectsWrongIdentifierAndShortReply() {
        val formula = clipFormula(fragments, "REF")
        assertThrows(IllegalArgumentException::class.java) {
            formula.evaluate(mapOf("222449" to "62244A9CFF", "2112" to "611250"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            formula.evaluate(mapOf("222449" to "6224499C", "2112" to "611250"))
        }
    }

    @Test fun rejectsDynamicCommandsAndTruncatedOptimizer() {
        val invalid = fragments + ("Service\\S1" to fragments.getValue("Service\\S1").replace("222449", "2E2449"))
        assertThrows(IllegalArgumentException::class.java) { clipFormula(invalid, "REF") }
        val invalidFormula = fragments + ("Parameter\\REF" to fragments.getValue("Parameter\\REF").replace("N/2", "N?2:3"))
        assertThrows(IllegalArgumentException::class.java) { clipFormula(invalidFormula, "REF") }
        assertThrows(IllegalArgumentException::class.java) { parseClipOptimizer(sg(fragments, true).copyOf(65)) }
    }

    @Test fun evaluatesStateMasksAndMapsTheCatalogLabel() {
        val state = fragments + ("State\\STATE1" to """
            <State><Computation><Value>((N#2)&amp;1)==1</Value><Mnemo name='N'/></Computation></State>
        """.trimIndent())
        val decoded = parseClipOptimizer(sg(state, true))
        val formula = clipFormula(decoded, "STATE1", ClipFormulaKind.State, mapOf("0" to "Inativo", "1" to "Ativo"))
        assertEquals("Ativo", formula.evaluate(mapOf("2112" to "611250")))
        assertEquals("Inativo", formula.evaluate(mapOf("2112" to "611230")))
    }

    @Test fun decodesFullLengthAsciiIdentificationFromItsPhysicalReply() {
        val entries = linkedMapOf(
            "Identification\\VIN" to "<Identification><Computation><Value>\"VIN \"+\$HexaToAscii\$(DATA)</Value><Mnemo name='DATA'/></Computation></Identification>",
            "Mnemonic\\DATA" to "<Mnemonic><MnemoDatas bitsLength='136'/><ServiceID name='READ'/></Mnemonic>",
            "Service\\READ" to "<Service><Start><Request val='22F190'/><Simple val='62'><MnemoLocation name='DATA' startByte='4' startBit='0'/></Simple></Start></Service>"
        )
        val formula = clipFormula(parseClipOptimizer(sg(entries, false)), "VIN", ClipFormulaKind.Identification)
        val vin = "93Y5SRD04KJ123456"
        val hex = vin.map { hex(it.code) }.joinToString("")
        assertEquals("VIN $vin", formula.evaluate(mapOf("22F190" to "62F190$hex")))
        assertThrows(IllegalArgumentException::class.java) { formula.evaluate(mapOf("22F190" to "62F191$hex")) }
        assertThrows(IllegalArgumentException::class.java) { formula.evaluate(mapOf("22F190" to "62F190${hex.dropLast(2)}")) }
    }

    private fun sg(entries: Map<String, String>, encoded: Boolean): ByteArray {
        val table = 0x30
        val end = table + entries.keys.sumOf { 12 + 2 * it.length }
        val data = ByteArray(end + entries.values.sumOf { 2 * it.length })
        if (encoded) data[0] = 0x55
        fun writeWord(offset: Int, value: Int) {
            val word = if (encoded) value xor offset xor 0x5555 else value
            data[offset] = word.toByte()
            data[offset + 1] = (word ushr 8).toByte()
        }
        fun writeInt(offset: Int, value: Int) {
            writeWord(offset, value and 0xFFFF)
            writeWord(offset + 2, value ushr 16)
        }
        fun writeString(offset: Int, value: String) {
            value.forEachIndexed { index, char -> writeWord(offset + 2 * index, char.code) }
        }
        writeInt(0x14, 0)
        writeInt(0x18, table)
        writeInt(table - 8, end)
        var index = table
        var pointer = end
        entries.forEach { (key, value) ->
            writeInt(index, pointer)
            writeInt(index + 4, value.length)
            writeInt(index + 8, key.length)
            writeString(index + 12, key)
            writeString(pointer, value)
            index += 12 + key.length * 2
            pointer += value.length * 2
        }
        return data
    }
}
