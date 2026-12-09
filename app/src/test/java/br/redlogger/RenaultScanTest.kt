package br.redlogger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

class RenaultScanTest {
    // 26-byte synthetic frame using identifiers from the EMS312X catalog.
    private val sample = "61 80 00 00 00 00 00 44 30 30 31 20 00 00 00 00 00 DC 10 00 00 00 00 00 00 00"

    @Test fun parsesLegacyFrameAndRejectsNegativeTruncatedAndWrongService() {
        val identity = RenaultIdentity(68, "001", "00DC", "1000")
        assertEquals(identity, parseRenaultR2(sample))
        val chunks = sample.split(' ').chunked(7).mapIndexed { i, chunk -> "$i: ${chunk.joinToString(" ")}" }
        assertEquals(identity, parseRenaultR2((listOf("01A") + chunks).joinToString("\r")))
        assertNull(parseRenaultR2("NO DATA"))
        assertNull(parseRenaultR2("7F 21 12"))
        assertNull(parseRenaultR2(sample.dropLast(3)))
        assertNull(parseRenaultR2(sample.replaceFirst("61 80", "61 81")))
    }

    @Test fun preservesAmbiguityAndRejectsDifferentVersionsAndAddresses() {
        val exact = """{"address":"7A","protocol":"CAN","autoidents":[{"diagnostic_version":"68",
            "supplier_code":"001","soft_version":"00dc","version":"1000"}]}"""
        val index = Json.parseToJsonElement(
            """{"same-a.json":$exact,"same-b.json":$exact,
               "wrong-version.json":${exact.replace("1000", "2000")},
               "wrong-address.json":${exact.replace("7A", "51")},
               "wrong-protocol.json":${exact.replace("CAN", "KWP2000")}}"""
        ).jsonObject
        assertEquals(listOf("same-a.json", "same-b.json"),
            matchInjectionDefinitions(index, requireNotNull(parseRenaultR2(sample))))
    }

    @Test fun syntheticIdentityResolvesAgainstOriginalEcuArchive() {
        val zip = sequenceOf(File("ecu.zip"), File("../ecu.zip")).firstOrNull(File::isFile)
        assumeTrue(zip != null)
        val matches = EcuArchive(requireNotNull(zip)).injectionMatches(requireNotNull(parseRenaultR2(sample)))
        assertTrue(matches.any { it.contains("EMS312X", ignoreCase = true) && it.contains("5F0") })
    }
}
