package br.redlogger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RenaultFaultDetailTest {
    private val reader = DdtReader(Json.parseToJsonElement("""{
        "data":{"Counter":{"bitscount":8,"unit":"cycles"}}
    }""").jsonObject)

    private fun template(command: String) = faultDetailTemplate(Json.parseToJsonElement("""{
        "sentbytes":"$command",
        "sendbyte_dataitems":{"DTCMaskRecord":{"firstbyte":3}},
        "receivebyte_dataitems":{"Counter":{"firstbyte":8}}
    }""").jsonObject)

    @Test fun decodesExtendedCounterOnlyForMatchingFaultAndRecord() {
        val request = requireNotNull(template("190600000082")).request("013009")
        assertEquals("190601300982", request.requestHex)
        assertTrue(decodeFaultDetail(reader, request, "5906013009088203").contains("Counter · 3 cycles"))
        assertThrows(IllegalArgumentException::class.java) {
            decodeFaultDetail(reader, request, "590601300A088203")
        }
        assertThrows(IllegalArgumentException::class.java) {
            decodeFaultDetail(reader, request, "5906013009088103")
        }
    }

    @Test fun preservesSnapshotWithoutInventingItsSensorLayout() {
        val request = requireNotNull(template("1904000000FF")).request("013009")
        val reply = "59040130090801012249AB"
        val detail = decodeFaultDetail(reader, request, reply)
        assertTrue(detail.contains("Primeiro identificador · 2249"))
        assertTrue(detail.last().endsWith(reply))
        assertThrows(IllegalArgumentException::class.java) {
            decodeFaultDetail(reader, request, "590401300908010122")
        }
    }

    @Test fun rejectsFixedDtcAndUnmappedAggregateExtendedData() {
        assertNull(template("190401300901"))
        assertNull(template("1906000000FF"))
        assertNull(faultDetailPrefix("14FFFFFF"))
    }
}
