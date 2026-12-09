package br.redlogger

import com.obdpro.core.protocol.obd2.DtcDecoder

internal data class FrozenReading(val signal: Signal, val value: Double?, val raw: String)
internal data class FreezeFrame(val code: String?, val readings: List<FrozenReading>, val triggerRaw: String)

internal suspend fun readFreezeFrame(link: ElmLink): FreezeFrame {
    val triggerRaw = link.exchange("020200")
    val trigger = payload(triggerRaw, listOf(0x42, 0x02, 0x00))
    check(trigger?.size == 2) { "Quadro congelado 00 indisponível" }
    if (trigger.all { it == 0 }) return FreezeFrame(null, emptyList(), triggerRaw)
    val supported = mutableSetOf<Int>()
    for (base in listOf(0, 32, 64)) {
        val mask = payload(link.exchange("02${hex(base)}00"), listOf(0x42, base, 0))
        if (mask?.size != 4) break
        for (offset in 0..31) {
            if (mask[offset / 8] and (0x80 shr (offset % 8)) != 0) supported.add(base + offset + 1)
        }
        if (base + 32 !in supported) break
    }
    val readings = signals.filter { it.pid in supported }.map { signal ->
        val raw = link.exchange("02${hex(signal.pid)}00")
        val data = payload(raw, listOf(0x42, signal.pid, 0))
        val value = data?.takeIf { it.size == signal.definition.bytes }?.let {
            signal.definition.decode(it.map(Int::toByte).toByteArray())
        }
        FrozenReading(signal, value, raw)
    }
    return FreezeFrame(DtcDecoder.decode(trigger[0], trigger[1]), readings, triggerRaw)
}
