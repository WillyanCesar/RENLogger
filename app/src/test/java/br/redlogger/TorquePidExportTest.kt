package br.redlogger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TorquePidExportTest {
    @Test fun exportsCatalogVoltageWithRenaultCommandAndPhysicalHeader() {
        val reader = reader("Big", """{"unit":"mV","bitscount":16,"scaled":true,"step":2}""")
        val read = reader.reads.single()
        val pid = requireNotNull(reader.torquePid(read, "Sonda, pré"))
        assertEquals("222449", pid.command)
        assertEquals("(A*256+B)*2", pid.equation)
        assertEquals("0", pid.minimum)
        assertEquals("131070", pid.maximum)
        assertEquals("800.0", reader.decode(read, "6224490190").single().value)
        val csv = torqueCsv(listOf(pid), injectionCanTarget)
        assertTrue(csv.contains("\"DDT Sonda, pré\",\"DDT1\",\"222449\""))
        assertTrue(csv.lineSequence().drop(1).first().endsWith("\"mV\",\"7E0\""))
    }

    @Test fun preservesSignedLittleEndianAndRejectsUnsupportedLayouts() {
        val reader = reader("Little", """{"unit":"mA","bitscount":16,"scaled":true,"signed":true}""")
        val read = reader.reads.single()
        val pid = requireNotNull(reader.torquePid(read, "Sonda, pré"))
        assertEquals("(signed(B)*256+A)", pid.equation)
        assertEquals("-32768", pid.minimum)
        assertEquals("-256.0", reader.decode(read, "62244900FF").single().value)
        val unsupported = reader("Little", """{"unit":"mA","bitscount":12,"scaled":true}""")
        assertNull(unsupported.torquePid(unsupported.reads.single(), "Sonda, pré"))
    }

    private fun reader(endian: String, field: String) = DdtReader(Json.parseToJsonElement("""{
        "endian":"$endian",
        "requests":[{"name":"Sondas","sentbytes":"222449","minbytes":5,
            "receivebyte_dataitems":{"Sonda, pré":{"firstbyte":4}}}],
        "data":{"Sonda, pré":$field}
    }""").jsonObject)
}
