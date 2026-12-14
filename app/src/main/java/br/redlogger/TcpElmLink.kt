package br.redlogger

import java.io.EOFException
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class TcpElmLink(private val host: String, private val port: Int) : ElmMonitorLink {
    private val socket = Socket()

    override suspend fun connect() = socketOperation {
        socket.soTimeout = 10_000
        socket.tcpNoDelay = true
        socket.connect(InetSocketAddress(host, port), 8_000)
    }

    override suspend fun monitor(consume: (String) -> Boolean) = socketOperation {
        socket.soTimeout = 0
        streamElmMonitor(socket.getInputStream(), socket.getOutputStream(), consume)
    }

    override suspend fun exchange(command: String): String = socketOperation {
        val output = socket.getOutputStream()
        output.write((command + "\r").toByteArray(Charsets.US_ASCII))
        output.flush()
        val input = socket.getInputStream()
        val raw = StringBuilder()
        while (raw.length < 8192) {
            val byte = input.read()
            if (byte < 0) throw EOFException("Adaptador Wi-Fi desconectado")
            if (byte != '>'.code) raw.append(byte.toChar())
            else if (raw.isNotBlank()) return@socketOperation elmReply(command, raw.toString())
            else raw.clear()
        }
        error("Resposta ELM excedeu o limite")
    }

    private suspend fun <T> socketOperation(action: () -> T): T = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { close() }
        Dispatchers.IO.dispatch(continuation.context, Runnable {
            if (!continuation.isActive) return@Runnable
            try {
                continuation.resume(action())
            } catch (error: Exception) {
                continuation.resumeWithException(error)
            }
        })
    }

    override fun close() { runCatching { socket.close() } }
}
