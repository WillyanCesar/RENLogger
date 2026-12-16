package br.redlogger

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

internal fun isElmConnectionFailure(error: Throwable): Boolean =
    error is IOException || error is TimeoutCancellationException || error is DdtTransportFailure

internal suspend fun <T> withElmRecovery(
    reconnect: Boolean,
    onRetry: (Int, Exception) -> Unit,
    pause: suspend (Long) -> Unit = { delay(it) },
    connect: suspend () -> T
): T {
    val waits = if (reconnect) listOf(750L, 2_000L) else emptyList()
    var next = 0
    while (true) {
        try {
            return connect()
        } catch (failure: Exception) {
            // A local I/O timeout may be retried, while cancellation of the session always takes priority.
            currentCoroutineContext().ensureActive()
            if (!isElmConnectionFailure(failure) || next >= waits.size) throw failure
            onRetry(next + 1, failure)
            pause(waits[next++])
        }
    }
}

internal fun Throwable.rethrowElmConnectionFailure() {
    if (this is CancellationException || isElmConnectionFailure(this)) throw this
}

internal class ElmReadBackoff<K> {
    private data class Miss(val count: Int, val retryAt: Long)
    private val missed = mutableMapOf<K, Miss>()

    fun isDue(key: K, now: Long): Boolean = now >= (missed[key]?.retryAt ?: now)

    fun received(key: K, valid: Boolean, now: Long) {
        if (valid) {
            missed.remove(key)
            return
        }
        val count = ((missed[key]?.count ?: 0) + 1).coerceAtMost(4)
        missed[key] = Miss(count, now + (750L shl (count - 1)))
    }
}
