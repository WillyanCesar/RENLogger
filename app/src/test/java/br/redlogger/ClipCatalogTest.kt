package br.redlogger

import java.io.ByteArrayInputStream
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ClipCatalogTest {
    @TempDir lateinit var folder: Path

    @Test fun importsVehicleNetworksAndExposesParameterCodesOffline() = runBlocking {
        val file = folder.resolve("pyrendata.zip").toFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            fun xml(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            xml("base/VEHICLES/TCOM_01.XML", """
                <Vehicle defaultText="Veículo Teste" vehTypeCode="X" TCOM="01" indexTopo="2">
                  <Connector><CANNetwork canH="6" canL="14">
                    <CanId targetAddress="7A" idTx="07E0" idRx="07E8"/>
                    <EcuList><EcuKind idFamily="1">
                      <EcuRef name="INJ" doc="Injeção"/><EcuRef name="ABS"/>
                    </EcuKind></EcuList>
                  </CANNetwork></Connector>
                </Vehicle>
            """.trimIndent())
            xml("base/EcuRenault/Uces.xml", """
                <Ecus><EcuData name="INJ" stdType="STD_B">
                    <ModelId>FG01.XML</ModelId><OptimizerId>SG01.XML</OptimizerId>
                    <ECUInformations><Protocol value="CAN"/><Address targetAddress="7A"/></ECUInformations>
                </EcuData></Ecus>
            """.trimIndent())
            xml("base/EcuRenault/Sessions/fg01.xml", """
                <Session><Parameter codeMR="PR001" name="PR">
                   <Label defaultText="Rotação"/><Unit defaultText="rpm"/><Limits min="0" max="8000"/>
                </Parameter><Command codeMR="RZ001" name="Reset"/>
                <State codeMR="ET001" name="ST">
                    <Interpretation><Correspondance value="1" defaultText="Ativo"/></Interpretation>
                </State></Session>
            """.trimIndent())
        }
        val catalog = ClipCatalog(file)
        val index = catalog.index()
        val vehicle = index.vehicles.single()
        assertEquals("Veículo Teste", vehicle.name)
        assertEquals(1, index.missingModules)
        val module = vehicle.modules.first()
        assertEquals("7E0", module.tx)
        assertEquals("7E8", module.rx)
        assertEquals("6/14", module.pins)
        assertEquals(listOf(ClipParameter("ET001", "ST", "", "", "", "ST", mapOf("1" to "Ativo")),
            ClipParameter("PR001", "Rotação", "rpm", "0", "8000", "PR"),
            ClipParameter("RZ001", "Reset", "", "", "", "Reset")), catalog.parameters(module.model))
    }

    @Test fun rejectsExternalEntityBeforeParsing() {
        val xml = """<!DOCTYPE root [<!ENTITY secret SYSTEM "file:///foo">]><root>&secret;</root>"""
        for (encoding in listOf(Charsets.UTF_8, Charsets.UTF_16)) {
            val data = xml.toByteArray(encoding)
            assertThrows(IllegalArgumentException::class.java) { parseClipXml(ByteArrayInputStream(data), 4096) }
        }
    }
}
