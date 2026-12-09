package br.redlogger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AnalysisTest {
    @Test fun decodesScaledSignedAndEnumeratedDdtFields() {
        val reader = DdtReader(Json.parseToJsonElement("""
            {"endian":"Big","data":{
                "Torque":{"bitscount":16,"signed":true,"scaled":true,"divideby":10,"unit":"N.m"},
                "Modo":{"bitscount":2,"lists":{"2":"Ativo"}},
                "Contador":{"bitscount":16}
            },"requests":[
                {"name":"Leitura","minbytes":8,"sentbytes":"22EF00","receivebyte_dataitems":{
                   "Torque":{"firstbyte":4},"Modo":{"firstbyte":6,"bitoffset":2},
                   "Contador":{"firstbyte":7,"endian":"Little"}
                }},
                {"name":"Gravação","sentbytes":"2EEF00","receivebyte_dataitems":{"Torque":{"firstbyte":4}}}
            ]}
        """).jsonObject)
        val read = reader.reads.single()
        val values = reader.decode(read, "62 EF 00 FF EC 20 34 12").associate { it.name to it.value }
        assertEquals(mapOf("Torque" to "-2.0", "Modo" to "Ativo", "Contador" to "0x1234"), values)
        assertThrows(IllegalArgumentException::class.java) { reader.decode(read, "62 EF 01 FF EC 20 34 12") }
        assertThrows(IllegalArgumentException::class.java) { reader.decode(read, "62 EF 00 FF") }
    }

    @Test fun calculatesStatisticsFromAllSamplesAndExcludesMissingValues() {
        val header = "utc,elapsed_ms,source,pid,value,unit,quality,phase,event,raw"
        val rows = (0..600).map { index ->
            val value = when (index) { 0 -> "0.0"; 600 -> ""; else -> "10.0" }
            val quality = if (index == 600) "sem_resposta_valida" else "ok"
            "2026-01-01T00:00:00Z,${1000 + index},Simulação,07,$value,%,$quality,,,"
        }
        val review = (listOf(header) + rows).joinToString("\n").reader().buffered().use(::readSessionReview)
        assertEquals(601L, review.count)
        assertEquals(540, review.tail.size)
        assertEquals(600L, review.durationMs)
        val stats = review.statistics.getValue(7)
        assertEquals(600L, stats.valid)
        assertEquals(1L, stats.invalid)
        assertEquals(0.0, stats.minimum)
        assertEquals(10.0, stats.maximum)
        assertEquals(5990.0 / 600, stats.average!!, 0.000001)
    }
}
