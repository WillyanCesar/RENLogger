package br.redlogger

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class SessionPlaybackTest {
    @Test fun seeksAcrossWindowsAndCarriesPreviousReadings() = runBlocking {
        val csv = """utc,elapsed_ms,source,pid,value,unit,quality,phase,event,raw
            |2026-01-01T00:00:00Z,900,OBD,0C,800,rpm,ok,,,410C
            |2026-01-01T00:00:00Z,10900,DDT ABS,def|2101|Check|Speed,42,km/h,ok,Ensaio,"Marca, 1","linha 1
            |linha 2"
            |2026-01-01T00:00:00Z,11100,OBD,0C,,rpm,timeout,Ensaio,,
            |2026-01-01T00:00:00Z,20900,OBD,0C,850,rpm,ok,,,
        """.trimMargin()
        fun read() = csv.reader().buffered()
        val start = read().use { readPlaybackWindow(it, 0) }
        assertEquals(listOf(0L), start.rows.map { it.time })
        val next = read().use { readPlaybackWindow(it, 10_000) }
        assertEquals("800", next.previous.single().value.value)
        assertEquals(listOf(10_000L, 10_200L), next.rows.map { it.time })
        assertEquals("Marca, 1", next.rows.first().event)
        assertFalse(next.rows.last().value.valid)
        read().use { reader ->
            val cursor = PlaybackCursor(reader)
            assertEquals(start, cursor.window(0))
            assertEquals(next, cursor.window(10_000))
            val end = cursor.window(20_000)
            assertEquals("850", end.rows.single().value.value)
            assertEquals(2, end.previous.size)
        }
    }
}
