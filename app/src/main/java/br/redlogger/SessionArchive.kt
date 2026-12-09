package br.redlogger

import java.io.File
import java.io.OutputStream
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class SavedSession(val id: String, val updatedAt: Instant)

internal class SessionArchive(private val directory: File, private val legacy: File) {
    fun list(): List<SavedSession> = (directory.listFiles().orEmpty().filter {
        it.isFile && it.name.matches(archiveName)
    } + listOfNotNull(legacy.takeIf(File::isFile))).map {
        SavedSession(it.name, Instant.ofEpochMilli(it.lastModified()))
    }.sortedByDescending { it.updatedAt }

    fun commit(staging: File) {
        check(directory.isDirectory || directory.mkdirs()) { "Pasta de sessões indisponível" }
        java.nio.file.Files.move(staging.toPath(), File(directory, "sessao-${UUID.randomUUID()}.csv").toPath(),
            StandardCopyOption.ATOMIC_MOVE)
    }

    fun review(id: String): SessionReview = resolve(id).bufferedReader().use(::readSessionReview)

    private fun resolve(id: String): File = if (id == legacy.name) legacy else {
            require(id.matches(archiveName)) { "Sessão inválida" }
            File(directory, id)
        }
    fun write(id: String, output: OutputStream, zipped: Boolean) {
        resolve(id).inputStream().use { input ->
            if (zipped) ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("telemetria.csv"))
                input.copyTo(zip)
                zip.closeEntry()
            } else input.copyTo(output)
        }
    }

    private val archiveName = Regex("sessao-[0-9a-f-]{36}\\.csv")
}
