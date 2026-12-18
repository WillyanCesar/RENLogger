package br.redlogger

import java.io.File
import java.io.OutputStream
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

internal data class SavedSession(val id: String, val updatedAt: Instant, val vehicleId: String? = null)

internal class SessionArchive(private val directory: File, private val legacy: File) {
    fun list(): List<SavedSession> = (directory.listFiles().orEmpty().filter {
        it.isFile && it.name.matches(archiveName)
    } + listOfNotNull(legacy.takeIf(File::isFile))).map {
        SavedSession(it.name, Instant.ofEpochMilli(it.lastModified()),
            archiveName.matchEntire(it.name)?.groups?.get(1)?.value)
    }.sortedByDescending { it.updatedAt }

    fun commit(staging: File, vehicleId: String? = null): File {
        require(vehicleId == null || vehicleId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Identificador de veículo inválido" }
        val vehiclePrefix = vehicleId?.let { "$it~" }.orEmpty()
        check(directory.isDirectory || directory.mkdirs()) { "Pasta de sessões indisponível" }
        return java.nio.file.Files.move(staging.toPath(), File(directory, "sessao-$vehiclePrefix${UUID.randomUUID()}.csv").toPath(),
            StandardCopyOption.ATOMIC_MOVE).toFile()
    }

    fun review(id: String): SessionReview = resolve(id).bufferedReader().use(::readSessionReview)

    fun playback(id: String, positions: Flow<Long>): Flow<PlaybackWindow> = flow {
        val file = resolve(id)
        val recent = LinkedHashMap<Long, PlaybackWindow>(8, 0.75f, true)
        var reader: java.io.BufferedReader? = null
        var cursor: PlaybackCursor? = null
        try {
            positions.collect { start ->
                val window = recent[start] ?: run {
                    val source = cursor?.takeIf { start >= it.nextStart } ?: run {
                        reader?.close()
                        val opened = file.bufferedReader()
                        reader = opened
                        PlaybackCursor(opened).also { cursor = it }
                    }
                    source.window(start).also {
                        recent[start] = it
                        if (recent.size > 8) recent.remove(recent.keys.first())
                    }
                }
                emit(window)
            }
        } finally {
            reader?.close()
        }
    }.flowOn(Dispatchers.IO)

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
