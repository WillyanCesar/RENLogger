package br.redlogger

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WorkshopProcedureTest {
    private val reader = DdtReader(Json.parseToJsonElement("""{"requests": [
        {"name":"Primeira","sentbytes":"220101"},
        {"name":"Segunda","sentbytes":"220102","sendbyte_dataitems":{"Opção":{"firstbyte":3}}}
    ]}""").jsonObject)

    @Test fun resolvesActionsInLayoutOrderAndReportsFields() {
        val layout = parseDdtLayout(Json.parseToJsonElement("""{"screens":{"Teste":{"buttons":[
            {"text":"Ação","send":[{"RequestName":"Segunda","Delay":"200"},{"RequestName":"Primeira"}]}
        ]}}}""").jsonObject)
        val plan = reader.planWorkshop(layout.screens.getValue("Teste").actions.single().steps)
        assertEquals(listOf(WorkshopStep("Segunda", 200), WorkshopStep("Primeira", 0)), plan.steps)
        assertEquals(listOf("Opção"), plan.fields)
    }

    @Test fun invalidActionIsRejectedBeforeSimulation() {
        assertThrows(IllegalArgumentException::class.java) { reader.planWorkshop(listOf(WorkshopStep("Ausente", 0))) }
        assertThrows(IllegalArgumentException::class.java) { reader.planWorkshop(listOf(WorkshopStep("Primeira", -1))) }
    }

    @Test fun reportsPartialProgressWhenTheLastStepFails() = runBlocking {
        val plan = reader.planWorkshop(listOf(WorkshopStep("Primeira", 0), WorkshopStep("Segunda", 0)))
        val steps = mutableListOf<Int>()
        val success = simulateWorkshop(plan, WorkshopScenario.Success) { steps += it }
        assertEquals(listOf(1, 2), steps)
        assertEquals(2, success.completed)
        assertEquals(1, simulateWorkshop(plan, WorkshopScenario.Rejection) {}.completed)
        assertEquals(1, simulateWorkshop(plan, WorkshopScenario.Timeout) {}.completed)
    }
}
