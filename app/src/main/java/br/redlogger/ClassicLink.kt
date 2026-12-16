package br.redlogger

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.io.EOFException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@SuppressLint("MissingPermission")
internal class ClassicLink(device: BluetoothDevice) : ElmMonitorLink {
    private val socket = device.createRfcommSocketToServiceRecord(
        UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    )

    override suspend fun connect() = blocking(15_000) { socket.connect() }

    override suspend fun monitor(consume: (String) -> Boolean) = blocking(25_000) {
        streamElmMonitor(socket.inputStream, socket.outputStream, consume)
    }

    override suspend fun exchange(command: String): String = blocking(10_000) {
        socket.outputStream.write((command + "\r").toByteArray(Charsets.US_ASCII))
        socket.outputStream.flush()
        val raw = buildString {
            val input = socket.inputStream
            while (length < 8192) {
                val byte = input.read()
                if (byte < 0) throw EOFException("Bluetooth desconectado")
                if (byte == '>'.code) {
                    // A bare prompt during reset may be left over from opening the socket.
                    if (isBlank() && command == "ATZ") {
                        clear()
                        continue
                    }
                    return@buildString
                }
                append(byte.toChar())
            }
            error("Resposta ELM excedeu o limite")
        }
        elmReply(command, raw)
    }

    private suspend fun <T> blocking(ms: Long, action: () -> T): T = withTimeout(ms) {
        suspendCancellableCoroutine { continuation ->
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
    }

    override fun close() { runCatching { socket.close() } }
}
