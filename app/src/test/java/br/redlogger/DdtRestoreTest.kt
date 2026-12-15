package br.redlogger

import java.math.BigDecimal
import java.math.BigInteger
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DdtRestoreTest {
    private val identity = ModuleBackupIdentity("vehicle", "ecu.json", "A".repeat(64), injectionCanTarget,
        RenaultIdentity(1, "001", "00DC", "1000"))
    private val read = DdtRead("Idioma", "220101", listOf(0x62, 1, 1), 4, JsonObject(emptyMap()))
    private val field = DdtConfiguration("Language_CF", "Idioma", read, 1, false,
        listOf(DdtValueOption(BigInteger.valueOf(27), "Português")), null)

    private fun backup(raw: String) = ModuleBackup(identity, Instant.EPOCH, 1, mapOf("220101" to raw))

    @Test fun requiresMatchingVehicleTargetIdentityAndDefinition() {
        val imported = parseModuleBackup(backup("6201011B").encode())
        assertEquals(listOf(DdtRestoreValue(field, "27")), ddtRestoreValues(imported, identity, listOf(field)))
        for (other in listOf(identity.copy(vehicleId = "outro"), identity.copy(sha256 = "B".repeat(64)),
            identity.copy(target = DdtCanTarget("742", "762")), identity.copy(ecu = identity.ecu.copy(version = "1001")))) {
            assertThrows(IllegalArgumentException::class.java) { ddtRestoreValues(imported, other, listOf(field)) }
        }
    }

    @Test fun skipsUnlistedOptionsAndTruncatedOrExtraBytes() {
        for (raw in listOf("620101FF", "620101", "6201011B00", "6201021B")) {
            assertTrue(ddtRestoreValues(backup(raw), identity, listOf(field)).isEmpty())
        }
    }

    @Test fun reconstructsSignedScaledLittleEndianWithoutRounding() {
        val decimal = DdtDecimalField(16, true, BigDecimal("0.5"), BigDecimal.ZERO, BigDecimal.ONE, "V")
        val scaled = field.copy(byteCount = 2, littleEndian = true, options = emptyList(), decimal = decimal)
        val result = ddtRestoreValues(backup("620101FEFF"), identity, listOf(scaled)).single()
        assertEquals("-1", result.input)
        assertEquals("FEFF", result.field.payload(result.input))
    }
}
