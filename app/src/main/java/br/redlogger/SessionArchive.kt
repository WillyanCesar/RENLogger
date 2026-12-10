package br.redlogger

import java.io.File
import java.io.OutputStream
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class SavedSession(val id: String, val updatedAt: Instant, val vehicleId: String? = null)

internal class SessionArchive(private val directory: File, private val legacy: File) {
    fun list(): List<SavedSession> = (directory.listFiles().orEmpty().filter {
        it.isFile && it.name.matches(archiveName)
    } + listOfNotNull(legacy.takeIf(File::isFile))).map {
        SavedSession(it.name, Instant.ofEpochMilli(it.lastModified()),
            archiveName.matchEntire(it.name)?.groups?.get(1)?.value)
    }.sortedByDescending { it.updatedAt }

    fun commit(staging: File, vehicleId: String? = null) {
        require(vehicleId == null || vehicleId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Identificador de veículo inválido" }
        val vehiclePrefix = vehicleId?.let { "$it~" }.orEmpty()
        check(directory.isDirectory || directory.mkdirs()) { "Pasta de sessões indisponível" }
        java.nio.file.Files.move(staging.toPath(), File(directory, "sessao-$vehiclePrefix${UUID.randomUUID()}.csv").toPath(),
            StandardCopyOption.ATOMIC_MOVE)
    }

    fun review(id: String): SessionReview = resolve(id).bufferedReader().use(::readSessionReview)

    suspend fun playback(id: String, position: Long): PlaybackWindow =
        resolve(id).bufferedReader().use { readPlaybackWindow(it, position) }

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

    private val archiveName = Regex("sessao-(?:([A-Za-z0-9_-]{1,64})~)?[0-9a-f-]{36}\\.csv")
}
