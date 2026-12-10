package br.redlogger

import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SessionVehicleTest {
    @TempDir lateinit var directory: File

    @Test fun keepsVehicleAssignmentsAndExportsLegacyFiles() {
        val legacy = File(directory, "legacy.csv").apply { writeText("legacy") }
        val archive = SessionArchive(File(directory, "sessions"), legacy)
        val staging = File(directory, "recording.csv")
        staging.writeText("first")
        archive.commit(staging, "sandero")
        staging.writeText("second")
        archive.commit(staging, "56dbaafd-d4a7-4b66-bfeb-5852eba8124e")
        staging.writeText("older")
        archive.commit(staging)
        val sessions = archive.list()
        assertEquals(2, sessions.count { it.vehicleId == null })
        val first = sessions.single { it.vehicleId == "sandero" }
        val second = sessions.single { it.vehicleId == "56dbaafd-d4a7-4b66-bfeb-5852eba8124e" }
        for ((id, expected) in listOf(first.id to "first", second.id to "second", legacy.name to "legacy")) {
            val output = ByteArrayOutputStream()
            archive.write(id, output, zipped = false)
            assertEquals(expected, output.toString(Charsets.UTF_8.name()))
        }
    }
}
