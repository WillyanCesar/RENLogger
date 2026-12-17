package br.redlogger

import java.io.File
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val manualDriveId = Regex("[A-Za-z0-9_-]{20,100}")
private const val maxManualBytes = 128L * 1024 * 1024

internal data class SanderoManual(val id: String, val name: String, val model: String, val section: String) {
    val title get() = name.removeSuffix(".pdf")
    val subtitle get() = listOf(model, section).filter(String::isNotEmpty).joinToString(" · ")
}

internal fun readSanderoManuals(lines: Sequence<String>): List<SanderoManual> = buildList {
    var model = ""
    var section = ""
    val ids = mutableSetOf<String>()
    for (line in lines.map(String::trim).filter(String::isNotEmpty)) {
        if (line.startsWith('[') && line.endsWith(']')) {
            val heading = line.removeSurrounding("[", "]")
            model = heading.substringBefore(" > ")
            section = heading.substringAfter(" > ", "")
        } else {
            val id = line.substringBefore('|')
            val name = line.substringAfter('|', "")
            require(model.isNotBlank() && manualDriveId.matches(id) && ids.add(id) && name.endsWith(".pdf", true))
            add(SanderoManual(id, name, model, section))
        }
    }
}

internal suspend fun openSanderoManual(directory: File, id: String, reload: Boolean = false): File {
    require(manualDriveId.matches(id))
    check(directory.isDirectory || directory.mkdirs()) { "Não foi possível preparar o cache de manuais." }
    val target = File(directory, "$id.pdf")
    if (!reload && target.isFile) return target
    val temporary = File.createTempFile("manual-", ".part", directory)
    val context = currentCoroutineContext()
    fun connect(url: String, cookie: String? = null) = (URI(url).toURL().openConnection() as HttpsURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("Accept-Encoding", "identity")
        cookie?.let { setRequestProperty("Cookie", it) }
    }
    var connection = connect("https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t")
    try {
        if (connection.responseCode == 200 && connection.contentType?.startsWith("text/html", true) == true) {
            val cookie = connection.headerFields.entries.firstOrNull { it.key.equals("Set-Cookie", true) }
                ?.value?.joinToString("; ") { it.substringBefore(';') }
            val page = connection.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(128 * 1024)
                var length = 0
                while (length < buffer.size) {
                    context.ensureActive()
                    val count = reader.read(buffer, length, buffer.size - length)
                    if (count < 0) break
                    length += count
                }
                String(buffer, 0, length)
            }
            val confirmed = driveConfirmationUrl(page, id)
                ?: error("O Drive não liberou o PDF. Confira o compartilhamento do arquivo.")
            connection.disconnect()
            connection = connect(confirmed, cookie)
        }
        check(connection.responseCode == 200) { "O Drive não disponibilizou o PDF. Confira o compartilhamento ou tente novamente." }
        val expectedBytes = connection.contentLengthLong
        check(expectedBytes <= maxManualBytes) { "Manual acima do limite de 128 MB." }
        connection.inputStream.buffered().use { input ->
            val signature = "%PDF-".toByteArray(Charsets.US_ASCII)
            check(signature.all { input.read() == it.toInt() }) { "O Drive retornou uma página em vez do PDF." }
            temporary.outputStream().buffered().use { output ->
                output.write(signature)
                var size = signature.size.toLong()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    size += count
                    check(size <= maxManualBytes) { "Manual acima do limite de 128 MB." }
                    output.write(buffer, 0, count)
                }
                check(expectedBytes < 0 || expectedBytes == size) { "Download incompleto. Tente novamente." }
            }
        }
        context.ensureActive()
        check(temporary.renameTo(target)) { "Não foi possível salvar o manual." }
        return target
    } finally {
        connection.disconnect()
        temporary.delete()
    }
}
