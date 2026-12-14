package br.redlogger

import java.util.Locale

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
