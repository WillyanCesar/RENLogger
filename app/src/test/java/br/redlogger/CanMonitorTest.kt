package br.redlogger

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CanMonitorTest {
    @Test fun parsesHeaderAndDlcWithoutDiscardingRawData() {
        assertEquals(CanFrame(12, "7E8", "02410C"),
            parseCanMonitorFrame("7E8302410C", 3, 12))
        assertEquals(CanFrame(34, "18DAF110", "1023"),
            parseCanMonitorFrame("18 DA F1 10 2 10 23", 8, 34))
        assertNull(parseCanMonitorFrame("7E8802410C", 3, 12))
        assertNull(parseCanMonitorFrame("20DAF11021023", 8, 34))
    }

    @Test fun streamsOnlyTheMonitorAndStopCommands() {
        val input = ByteArrayInputStream("7E8100\r18DAF1101AB\rBUFFER FULL\r>".toByteArray())
        val output = ByteArrayOutputStream()
        val records = mutableListOf<String>()
        streamElmMonitor(input, output) {
            records += it
            it != "BUFFER FULL"
        }
        assertEquals("ATMA\r\r", output.toString("US-ASCII"))
        assertEquals(listOf("7E8100", "18DAF1101AB", "BUFFER FULL"), records)
    }

    @Test fun captureCsvRoundTripsAndRejectsNonMonotonicFrames() {
        val capture = CanCapture(Instant.EPOCH, ElmProtocol.CAN_11_500,
            listOf(CanFrame(1, "7E8", ""), CanFrame(920, "123", "001122")))
        val restored = parseCanCapture(capture.toCsv())
        assertEquals(capture.started, restored.started)
        assertEquals(capture.protocol, restored.protocol)
        assertEquals(capture.frames, restored.frames)
        assertThrows(IllegalArgumentException::class.java) {
            parseCanCapture(capture.copy(frames = capture.frames.reversed()).toCsv())
        }
    }
}
