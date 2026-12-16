package br.redlogger

import java.util.Locale
import java.text.NumberFormat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

internal fun VehicleProfile.usesSanderoOxygenProfile(): Boolean =
    id == "sandero" || diagnosticText("$name $description").let { "sandero" in it && "1.0" in it && "sce" in it }

internal fun sanderoOxygenWatches(): Map<Signal, Watch> {
    // EMS312X V1.0 and V1.1 share these physical CAN reads and report unsigned big-endian mV.
    val definition = Json.parseToJsonElement("""{
        "endian":"Big",
        "requests":[
            {"name":"Oxygen upstream","sentbytes":"222449","minbytes":5,
             "receivebyte_dataitems":{"Upstream oxygen sensor voltage":{"firstbyte":4}}},
            {"name":"Oxygen downstream","sentbytes":"22244A","minbytes":5,
             "receivebyte_dataitems":{"Downstream oxygen sensor voltage":{"firstbyte":4}}}
        ],
        "data":{
            "Upstream oxygen sensor voltage":{"bitscount":16,"scaled":true,"unit":"mV"},
            "Downstream oxygen sensor voltage":{"bitscount":16,"scaled":true,"unit":"mV"}
        }
    }""").jsonObject
    val module = CatalogModule("sandero-oxygen", "Sandero 1.0 SCe", "Injection", "CAN", "7A")
    return RenaultModule(module, injectionCanTarget, definition).oxygenWatches()
}

internal fun Signal.isOxygenVoltage() = pid in 0x14..0x15

internal fun oxygenMillivolts(value: Double, unit: String): Double? = when (unit.trim().lowercase(Locale.ROOT)) {
    "v" -> value * 1000.0
    "mv" -> value
    else -> null
}?.takeIf(Double::isFinite)

internal fun isOxygenVoltageField(name: String, unit: String): Boolean {
    val text = diagnosticText(name)
    return RenaultParameterGroup.Oxygen.matches(text) &&
        !Regex("heater|heating|chauff|aquec").containsMatchIn(text) &&
        oxygenMillivolts(0.0, unit) != null
}

internal fun formatMeasurement(value: String, unit: String, oxygen: Boolean = false): String {
    if (oxygen) value.toDoubleOrNull()?.let { oxygenMillivolts(it, unit) }?.let {
        return "${formatMillivolts(it)} mV"
    }
    return "$value $unit".trimEnd()
}

internal fun formatMillivolts(value: Double) =
    NumberFormat.getNumberInstance().apply {
        isGroupingUsed = false
        maximumFractionDigits = 2
    }.format(value)

internal fun PlaybackRow.oxygenVoltage(): Boolean =
    if (key.first.startsWith("DDT ")) isOxygenVoltageField(value.label, value.unit)
    else key.second.toIntOrNull(16) in 0x14..0x15

internal fun RenaultModule.oxygenWatches(): Map<Signal, Watch> {
    val candidates = reader.reads.flatMap { read ->
        read.fields.keys.mapNotNull { field ->
            if (reader.fieldUnit(field).lowercase(Locale.ROOT) !in setOf("v", "mv")) return@mapNotNull null
            val name = diagnosticText(field + " " + reader.fieldComment(field).orEmpty())
            if (!Regex("oxygen|oxygene|lambda|sonda|sonde").containsMatchIn(name) ||
                Regex("heater|heating|chauff|aquec|reference|consigne|target|simulat|wide.?band|large bande|uego").containsMatchIn(name)
            ) return@mapNotNull null
            val pre = Regex("upstream|amont|pre.catal").containsMatchIn(name)
            val post = Regex("downstream|aval|post.catal|pos.catal").containsMatchIn(name)
            if (pre == post) return@mapNotNull null
            val signal = signals.first { it.pid == if (pre) 0x14 else 0x15 }
            signal to Watch(this, read, field)
        }
    }
    return candidates.groupBy({ it.first }, { it.second }).mapNotNull { (signal, watches) ->
        watches.distinctBy { Triple(it.read.requestHex, it.field, it.read.fields[it.field]) }
            .singleOrNull()?.let { signal to it }
    }.toMap()
}

internal fun LiveValue.oxygenVolts(): Double? {
    val factor = when (unit.lowercase(Locale.ROOT)) {
        "v" -> 1.0
        "mv" -> 0.001
        else -> return null
    }
    return value?.toDoubleOrNull()?.times(factor)?.takeIf(Double::isFinite)
}
