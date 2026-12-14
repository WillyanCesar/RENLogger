package br.redlogger

import java.io.IOException
import kotlinx.coroutines.TimeoutCancellationException

internal data class ElmSessionStats(
    val requests: Int = 0,
    val noResponse: Int = 0,
    val transportErrors: Int = 0,
    val totalTimeMs: Long = 0
) {
    val averageMs get() = if (requests == 0) 0L else totalTimeMs / requests
}

internal class MeasuredElmLink(
    private val delegate: ElmLink,
    private val elapsed: () -> Long,
    private val publish: (ElmSessionStats) -> Unit
) : ElmLink {
    private var stats = ElmSessionStats()
    private var lastUpdate = elapsed()

    override suspend fun exchange(command: String): String {
        if (command.startsWith("AT")) return delegate.exchange(command)
        val start = elapsed()
        var noResponse = false
        var failed = false
        try {
            return delegate.exchange(command).also {
                noResponse = it.isBlank() || it.trim().equals("NO DATA", true)
            }
        } catch (error: IOException) {
            failed = true
            throw error
        } catch (error: TimeoutCancellationException) {
            failed = true
            throw error
        } finally {
            val end = elapsed()
            stats = ElmSessionStats(stats.requests + 1, stats.noResponse + if (noResponse) 1 else 0,
                stats.transportErrors + if (failed) 1 else 0, stats.totalTimeMs + (end - start).coerceAtLeast(0))
            if (failed || end - lastUpdate >= 1_000) {
                lastUpdate = end
                publish(stats)
            }
        }
    }

    fun publishFinal() = publish(stats)
    override fun close() = delegate.close()
}
