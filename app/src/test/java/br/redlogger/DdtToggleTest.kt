package br.redlogger

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class DdtToggleTest {
    @Test fun appliesCatalogPolarityAndLeavesAmbiguousPairsAsLists() {
        fun options(off: String, on: String) = ddtOptions(Json.parseToJsonElement(
            """{"lists":{"0":"$off","1":"$on"}}""").jsonObject)
        val normal = requireNotNull(ddtToggle(options("false", "true")))
        assertEquals("1", normal.on.toString())
        val inverted = requireNotNull(ddtToggle(options("not inhibited", "inhibited")))
        assertEquals("0", inverted.on.toString())
        assertEquals("1", inverted.off.toString())
        assertNull(ddtToggle(options("Mode A", "Mode B")))
    }

    @Test fun findsSwitchesInTheOrganizedCatalogAndPreservesOtherBits() {
        val file = sequenceOf(File("ecu_catalogo_organizado.zip"), File("../ecu_catalogo_organizado.zip"))
            .firstOrNull(File::isFile)
        assumeTrue(file != null)
        val archive = EcuArchive(requireNotNull(file))
        fun fields(name: String, body: Boolean = false) = DdtReader(
            Json.parseToJsonElement(archive.entry(name)).jsonObject).displayConfigurations(body)

        val cluster = fields("AMD_Cluster_v1.0_20210421T150705.json")
        assertEquals("0", cluster.single { it.field == "WelcomeSequenceInhibition_CF" }.toggle?.on.toString())
        val language = cluster.single { it.field == "DisplayableLanguage_P2_CF.Portuguese.Brazilian" }
        assertEquals("0825", language.withValue("0025", language.toggle!!.on.toString()))
        assertEquals("0025", language.withValue("0825", language.toggle!!.off.toString()))

        val bcm = fields("BCM_C1A_B3_DDT_20-FD_bis2_20200703T140827.json", body = true)
        val welcome = bcm.single { it.field == "WELCOME_CF" }
        val on = welcome.toggle!!.on.toString()
        val changed = welcome.withValue("00", on)
        assertEquals(on, welcome.rawValue(changed).toString())
        assertEquals(1, changed.toInt(16).countOneBits())
    }
}
