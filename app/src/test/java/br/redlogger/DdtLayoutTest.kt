package br.redlogger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class DdtLayoutTest {
    @TempDir lateinit var directory: Path

    @Test fun linksLayoutToDefinitionAndDecodesNamedDisplay() {
        val library = DdtLibrary(directory.toFile())
        library.save("gep.json", definition)
        library.save("gep.json.layout", layout)
        val entries = library.list()
        val pair = matchingDefinition("gep.json.layout", entries)!!
        val layoutKey = entries.single { it.name == "gep.json.layout" }.storageKey!!
        val workspace = library.workspace(layoutKey, pair.storageKey)
        val screen = workspace.layout.screens.getValue("Medi��es")
        assertEquals(listOf("Medi��es"), workspace.layout.categories.first().screens)
        assertEquals("Outras telas", workspace.layout.categories.last().name)
        assertEquals(listOf("Tens�o", "Torque"), screen.displays.map { it.name })
        assertEquals(listOf("Leitura"), screen.startup)
        assertEquals("Configura��o", screen.inputs.single().name)
        val request = workspace.read(screen.displays.first().request)!!
        val data = checkNotNull(workspace.reader).decode(request, "62 EF 00 7B")
        assertEquals(DdtReading("Tens�o", "12.3", "V"), data.single())
        assertTrue(workspace.eligible(screen.actions.first()))
        assertFalse(workspace.eligible(screen.actions.last()))
        assertFalse(library.workspace(layoutKey, null).eligible(screen.actions.first()))
    }

    @Test fun avoidsAmbiguousLayoutAndRequestBindings() {
        val first = DdtEntry("gep.json", "", ecu = "A", storageKey = "A")
        val second = first.copy(ecu = "B", storageKey = "B")
        assertNull(matchingDefinition("gep.json.layout", listOf(first, second)))
        assertNull(matchingDefinition("gep2.json.layout", listOf(first)))
        val repeated = definition.replace("""{"name":"Escrita","sentbytes":"2EEF00"}""",
            """{"name":"Leitura","sentbytes":"22EF01","receivebyte_dataitems":{"Tens�o":{"firstbyte":4}}}""")
        val workspace = DdtWorkspace(parseDdtLayout(Json.parseToJsonElement(layout).jsonObject),
            DdtReader(Json.parseToJsonElement(repeated).jsonObject))
        assertNull(workspace.read("Leitura"))
    }

    private val definition = """
        {"ecuname":"GEP de teste","obd":{"protocol":"CAN"},
         "data":{"Tens�o":{"scaled":true,"divideby":10,"unit":"V"}},
         "requests":[{"name":"Leitura","minbytes":4,"sentbytes":"22EF00","receivebyte_dataitems":{"Tens�o":{"firstbyte":4}}},
                     {"name":"Escrita","sentbytes":"2EEF00"}]}
    """

    private val layout = """
        {"categories":{"Diagn�stico":["Medi��es","Inexistente"]},"screens":{
          "Medi��es":{"labels":[{"text":"Par�metros"}],"presend":[{"RequestName":"Leitura"}],
            "displays":[{"text":"Torque","request":"Outra","rect":{"top":30}},
                        {"text":"Tens�o","request":"Leitura","rect":{"top":10}}],
            "inputs":[{"text":"Configura��o","request":"Escrita"}],
            "buttons":[{"text":"Ler","send":[{"RequestName":"Leitura"}]},
                       {"text":"Gravar","send":[{"RequestName":"Escrita"}]}]},
          "Sem categoria":{}
        }}
    """
}
