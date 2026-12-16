package br.redlogger

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RenaultOxygenTest {
    @Test fun pollsSanderoBothWaysWithoutCatalogOrIdentification() = runBlocking {
        val watches = sanderoOxygenWatches()
        assertEquals(mapOf(0x14 to "222449", 0x15 to "22244A"),
            watches.entries.associate { (signal, watch) -> signal.pid to watch.read.requestHex })
        val before = watches.getValue(signals.single { it.pid == 0x14 })
        val after = watches.getValue(signals.single { it.pid == 0x15 })
        val missing = pollGroup(listOf(before)) { _, _ -> throw DdtNoResponse() }
        val healthy = pollGroup(listOf(after)) { target, read ->
            assertEquals(injectionCanTarget, target)
            assertEquals("22244A", read.requestHex)
            "62244A02D0"
        }
        assertEquals(null, missing.getValue(before.id).oxygenVolts())
        assertEquals(0.72, requireNotNull(healthy.getValue(after.id).oxygenVolts()), 0.00001)
    }
    @Test fun displaysSensorVoltagesInMillivoltsWithoutRescalingMillivoltReadings() {
        assertEquals("720 mV", formatMeasurement("0.72", "V", oxygen = true))
        assertEquals("720 mV", formatMeasurement("720", "mV", oxygen = true))
        assertEquals("13.8 V", formatMeasurement("13.8", "V"))
        assertEquals("1.02", formatMeasurement("1.02", "", oxygen = true))
        assertTrue(isOxygenVoltageField("Tension sonde oxygène amont", "V"))
        assertFalse(isOxygenVoltageField("Tension chauffage sonde oxygène", "V"))
        assertFalse(isOxygenVoltageField("Courant sonde oxygène", "mA"))
    }
    @Test fun identifiesUegoCurrentAndRequestedLambdaByNameAndUnit() {
        val root = Json.parseToJsonElement("""{
            "requests":[{"name":"O2","sentbytes":"222501","minbytes":5,
                "receivebyte_dataitems":{"O2 Sensor internal raw pump current":{"firstbyte":4},
                    "Lambda target":{"firstbyte":5}}}],
            "data":{"O2 Sensor internal raw pump current":{"unit":"A","comment":"UEGO_iIPmpSegS1B1"},
                "Lambda target":{"unit":"-"}}}""").jsonObject
        val ecu = RenaultModule(CatalogModule("ems.json", "EMS", "Injection", "CAN", "7A"), injectionCanTarget, root)
        val read = ecu.reader.reads.single()
        val watches = read.fields.keys.map { Watch(ecu, read, it) }
        assertEquals(listOf("Corrente de bombeamento", "Lambda solicitado"), watches.map { it.oxygenMeasurement() })
        assertEquals(listOf(RenaultParameterGroup.Oxygen, RenaultParameterGroup.Oxygen), watches.map { it.parameterGroup() })
        assertEquals(emptyMap<Signal, Watch>(), ecu.oxygenWatches())
    }

    @Test fun usesCatalogRequestsAndNormalizesVoltageWithoutPickingHeater() = runBlocking {
        val root = Json.parseToJsonElement("""{
            "requests":[{"name":"Sensors","sentbytes":"222449","minbytes":7,
                "receivebyte_dataitems":{"Tension sonde amont":{"firstbyte":4},
                    "Upstream oxygen heater voltage":{"firstbyte":6}}}],
            "data":{"Tension sonde amont":{"bitscount":16,"scaled":true,"step":2,"unit":"mV"},
                "Upstream oxygen heater voltage":{"bitscount":16,"scaled":true,"unit":"V"}}
        }""").jsonObject
        val ecu = RenaultModule(CatalogModule("ems.json", "EMS", "Injection", "CAN", "7A"),
            injectionCanTarget, root)
        val watches = ecu.oxygenWatches()
        assertEquals(listOf(0x14), watches.keys.map { it.pid })
        val watch = watches.values.single()
        val values = pollGroup(listOf(watch)) { _, request ->
            assertEquals("222449", request.requestHex)
            "62244901900000"
        }
        assertEquals(0.8, requireNotNull(values.getValue(watch.id).oxygenVolts()), 0.00001)
    }
}
