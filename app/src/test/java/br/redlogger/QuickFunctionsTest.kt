package br.redlogger

import java.io.File
import java.util.zip.ZipFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class QuickFunctionsTest {
    @Test fun flashOptionsUseCatalogCodes() {
        val options = ddtOptions(Json.parseToJsonElement("""{"lists":{"1":"THREE_FLASH_PER_CSW_MODE",
            "0":"ONE_FLASH_PER_CSW_MODE","2":"FIVE_FLASH_PER_CSW_MODE","3":"MOTORWAY_FLASHER_STATUS_NOT_USED"}}""").jsonObject)
        assertEquals(listOf("1 piscada", "3 piscadas", "5 piscadas"), options.map { it.label })
        assertEquals("1", options.single { it.label == "3 piscadas" }.code.toString())
        assertNotEquals(quickLabel("REAR_WIPER_CF"), quickLabel("REAR_WIPER_WITH_REVERSE_CF"))
    }

    @Test fun catalogCoverage() {
        val output = System.getenv("REN_QUICK_REPORT") ?: return
        val archive = File("../ecu_catalogo_organizado.zip")
        val modules = EcuArchive(archive).modules()
        ZipFile(archive).use { zip ->
            val entries = zip.entries().asSequence().associateBy { it.name.substringAfterLast('/') }
            File(output).bufferedWriter().use { writer ->
                writer.write("Grupo;Módulo;Definição;Categoria;Função;Campo;Leitura;Gravação;Situação\n")
                fun row(vararg values: String) {
                    writer.write(values.joinToString(";") { "\"" + it.replace("\"", "\"\"") + "\"" } + "\n")
                }
                for (module in modules) {
                    val root = zip.getInputStream(entries.getValue(module.filename)).use {
                        Json.parseToJsonElement(it.readBytes().decodeToString()).jsonObject
                    }
                    val reader = DdtReader(root)
                    val target = (root["obd"] as? kotlinx.serialization.json.JsonObject)?.let { metadata ->
                        ElmProtocol.entries.firstNotNullOfOrNull { catalogCanTarget(module, metadata, it) }
                    }
                    val configs = if (target == null || module.identities.isEmpty() || !module.hasLayout) emptyList()
                        else RenaultModule(module, target, root).configurations
                    val functions = quickFunctions(reader, configs)
                    if (functions.isEmpty()) row(module.group, module.name, module.filename, "", "", "", "", "", "Sem atalho")
                    for (item in functions) {
                        val status = when {
                            item.ambiguous -> "Leitura ambígua"
                            item.config != null -> "Editável após identificação"
                            item.read != null -> "Consulta"
                            else -> "Sem leitura vinculada"
                        }
                        row(module.group, module.name, module.filename, item.label.group, item.label.title,
                            item.name, item.read?.requestHex.orEmpty(), item.config?.writeRequest.orEmpty(), status)
                    }
                }
            }
        }
    }
}
