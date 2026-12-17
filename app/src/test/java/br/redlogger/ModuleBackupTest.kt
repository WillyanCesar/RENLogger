package br.redlogger

import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ModuleBackupTest {
    private val definition = """{
        "requests":[{"name":"Sensores","sentbytes":"222449","minbytes":5,
            "receivebyte_dataitems":{"Tension sonde amont":{"firstbyte":4}}}],
        "data":{"Tension sonde amont":{"bitscount":16,"scaled":true,"unit":"mV"}}
    }"""
    private val identity = ModuleBackupIdentity("sandero", "ems.json", definitionDigest(definition),
        injectionCanTarget, RenaultIdentity(1, "ABC", "0100", "0001"))
    private val base = ModuleBackup(identity, Instant.EPOCH, 2, mapOf("222449" to "6224490190"))

    @Test fun roundTripsIdentityAndRetainsPartialCaptureCount() {
        assertEquals(base, parseModuleBackup(base.encode()))
        assertThrows(IllegalArgumentException::class.java) {
            parseModuleBackup(base.copy(responses = mapOf("2E2449" to "6E2449")).encode())
        }
    }

    @Test fun detectsAlteredBackupResponse() {
        val encoded = base.encode()
        assertThrows(IllegalArgumentException::class.java) {
            parseModuleBackup(encoded.replace("6224490190", "62244901F4"))
        }
    }

    @Test fun comparesDecodedValuesAndRejectsOtherVehicles() {
        val reader = DdtReader(Json.parseToJsonElement(definition).jsonObject)
        val changed = base.copy(responses = mapOf("222449" to "62244901F4"))
        assertEquals(listOf(BackupReadingChange("222449 · Tension sonde amont", "400.0 mV", "500.0 mV")),
            reviewBackups(reader, base, changed))
        assertTrue(reviewBackups(reader, base, base).isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            reviewBackups(reader, base, changed.copy(identity = identity.copy(vehicleId = "outro")))
        }
    }
}
