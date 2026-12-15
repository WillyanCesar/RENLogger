package br.redlogger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DdtCustomizationTest {
    @Test fun offersLiveReviewForACompatibleFieldFromTheSameWriteRequest() {
        val root = Json.parseToJsonElement("""{
            "requests":[{"name":"READ","sentbytes":"220101","minbytes":4,
                "receivebyte_dataitems":{"Language_CF":{"firstbyte":4}}},
                {"name":"WRITE","sentbytes":"2E010100","replybytes":"6E0101",
                "sendbyte_dataitems":{"Language_CF":{"firstbyte":4}}}],
            "data":{"Language_CF":{"lists":{"11":"Français","27":"Português"}}}}""").jsonObject
        val reader = DdtReader(root)
        val configs = reader.displayConfigurations()
        val request = requireNotNull(reader.customization("WRITE"))
        val field = request.fields.single()
        assertEquals(listOf(DdtConfigurationChange(configs.single(), "27")),
            approvedDdtDraft(configs, request, mapOf(field to "27")))
        assertNull(approvedDdtDraft(configs, request.copy(name = "OUTRO"), mapOf(field to "27")))
        assertNull(approvedDdtDraft(configs, request, mapOf(field to "99")))
        assertNull(approvedDdtDraft(configs, request, emptyMap()))
    }

    @Test fun editsTwoFieldsWithoutChangingCommandOrNeighboringBits() {
        val reader = DdtReader(Json.parseToJsonElement("""{
            "requests":[{"name":"Write","sentbytes":"2E0101AA55","sendbyte_dataitems":{
                "Option":{"firstbyte":4,"bitoffset":0},"Value":{"firstbyte":4,"bitoffset":4},
                "Overlap":{"firstbyte":4,"bitoffset":2},"Command":{"firstbyte":1}}}],
            "data":{"Option":{"bitscount":4,"lists":{"3":"Teste"}},"Value":{"bitscount":4,"scaled":true,"step":2},
                "Overlap":{"bitscount":4},"Command":{"bitscount":8}}}""").jsonObject)
        val action = requireNotNull(reader.customization("Write"))
        assertEquals(listOf("Option", "Value", "Overlap"), action.fields.map { it.name })
        val (option, value, overlap) = action.fields
        assertEquals("2E 01 01 35 55", action.preview(mapOf(option to "3", value to "10")))
        assertEquals("2E 01 01 AA 55", action.preview(emptyMap()))
        assertThrows(IllegalArgumentException::class.java) {
            action.preview(mapOf(option to "3", overlap to "0"))
        }
    }

    @Test fun previewsDdt4AllLittleEndianLayoutWithoutEnablingAmbiguousLiveWrite() {
        val root = Json.parseToJsonElement("""{
            "endian":"Big","requests":[
              {"name":"READ","sentbytes":"220112","minbytes":8,
                "receivebyte_dataitems":{"User_1 setting(Brightness)":{"firstbyte":7,"bitoffset":7,"endian":"Little"}}},
              {"name":"WRITE","sentbytes":"2E0112112233ABCD","replybytes":"6E0112",
                "sendbyte_dataitems":{"User_1 setting(Brightness)":{"firstbyte":7,"bitoffset":7,"endian":"Little"}}}],
            "data":{"User_1 setting(Brightness)":{"bitscount":5,"lists":{"10":"Padrão"}}}}""").jsonObject
        val reader = DdtReader(root)
        val request = requireNotNull(reader.customization("WRITE"))
        assertEquals("2E 01 12 11 22 33 2B CA", request.preview(request.fields.single(), "10"))
        assertTrue(reader.displayConfigurations().isEmpty())

        val consistent = DdtReader(Json.parseToJsonElement(root.toString().replace("Little", "Big")).jsonObject)
            .displayConfigurations().single()
        assertEquals("112233AAAD", consistent.withValue("112233ABCD", "10"))
        assertEquals("10", consistent.rawValue("112233AAAD").toString())
        assertThrows(IllegalArgumentException::class.java) { consistent.withValue("112233ABCD", "21") }
    }
}
