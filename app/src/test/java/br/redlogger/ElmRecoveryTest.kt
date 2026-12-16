package br.redlogger

import java.io.EOFException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ElmRecoveryTest {
    @Test fun backsOffOnlyTheMissingReadingAndResetsOnSuccess() {
        val backoff = ElmReadBackoff<String>()
        backoff.received("222449", false, 1000)
        assertFalse(backoff.isDue("222449", 1749))
        assertTrue(backoff.isDue("22244A", 1001))
        assertTrue(backoff.isDue("222449", 1750))
        backoff.received("222449", true, 1750)
        assertTrue(backoff.isDue("222449", 1751))
    }
    @Test fun recoversTransportErrorsWithBoundedDelays() = runBlocking {
        val attempts = mutableListOf<Int>()
        val waits = mutableListOf<Long>()
        var calls = 0
        val result = withElmRecovery(true, { attempt, _ -> attempts.add(attempt) }, { waits.add(it) }) {
            if (++calls < 3) throw EOFException("Conexão interrompida")
            "conectado"
        }
        assertEquals("conectado", result)
        assertEquals(listOf(1, 2), attempts)
        assertEquals(listOf(750L, 2_000L), waits)
    }

    @Test fun stopsAfterTwoRetriesAndDoesNotRetryCancellationOrConfigurationErrors() {
        var calls = 0
        assertThrows(EOFException::class.java) {
            runBlocking { withElmRecovery(true, { _, _ -> }, {}) { calls++; throw EOFException() } }
        }
        assertEquals(3, calls)
        assertThrows(CancellationException::class.java) {
            runBlocking { withElmRecovery(true, { _, _ -> fail<Unit>("Cancelamento não admite nova tentativa") }, {}) {
                throw CancellationException()
            } }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { withElmRecovery(true, { _, _ -> fail<Unit>("Configuração inválida não admite nova tentativa") }, {}) {
                throw IllegalArgumentException()
            } }
        }
    }
}
