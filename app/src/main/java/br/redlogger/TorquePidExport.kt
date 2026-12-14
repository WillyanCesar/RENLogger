package br.redlogger

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import kotlinx.serialization.json.JsonObject

internal data class TorquePid(
    val label: String,
    val command: String,
    val equation: String,
    val minimum: String,
    val maximum: String,
    val unit: String
)

internal fun torquePid(read: DdtRead, field: String, definition: JsonObject, item: JsonObject,
    inheritedEndian: String): TorquePid? {
    if (definition.identText("bytesascii") == "true" ||
        (definition["lists"] as? JsonObject)?.isNotEmpty() == true) return null
    val first = item.identText("firstbyte")?.toIntOrNull() ?: return null
    val offset = item.identText("bitoffset")?.toIntOrNull() ?: 0
    val bits = definition.identText("bitscount")?.toIntOrNull() ?: 8
    if (bits !in 1..32 || offset !in 0..7 || first !in (read.prefix.size + 1)..(read.prefix.size + 26)) return null
    val little = when (item.identText("endian")?.takeUnless { it == "Inherited" } ?: inheritedEndian) {
        "Little" -> true
        "Big", "" -> false
        else -> return null
    }
    val signed = definition.identText("signed") == "true"
    val byteAligned = bits % 8 == 0 && offset == 0
    if (signed && (!byteAligned || bits > 16) || little && !byteAligned) return null
    val count = (bits + offset + 7) / 8
    val start = first - 1 - read.prefix.size
    val end = start + count
    if (end > 26 || count > 4) return null
    val bytes = (start until end).map { ('A' + it).toString() }.let { if (little) it.reversed() else it }
    val components = bytes.mapIndexed { index, letter ->
        val byte = if (index == 0 && signed) "signed($letter)" else letter
        val factor = 1L shl (8 * (bytes.lastIndex - index))
        if (factor == 1L) byte else "$byte*$factor"
    }
    val value = components.singleOrNull() ?: "(${components.joinToString("+")})"
    val shift = count * 8 - offset - bits
    val unsignedLimit = BigInteger.ONE.shiftLeft(bits)
    val raw = if (byteAligned) value else {
        val shifted = if (shift == 0) value else "($value>$shift)"
        "($shifted&${unsignedLimit - BigInteger.ONE})"
    }
    val scaled = definition.identText("scaled") == "true"
    val unit = definition.identText("unit").orEmpty().takeUnless { it == "-" }.orEmpty()
    if (!scaled && unit.isEmpty() && bits != 1) return null
    val scale = if (scaled) {
        val parameters = if (definition.identText("bitscount") == null)
            JsonObject(definition + ("bitscount" to kotlinx.serialization.json.JsonPrimitive(bits))) else definition
        ddtDecimalField(parameters) ?: return null
    } else DdtDecimalField(bits, signed, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, unit)
    val equation = when {
        scale.divisor.compareTo(BigDecimal.ONE) != 0 -> "(($raw*(${scale.step.plain()}))+(${scale.offset.plain()}))/(${scale.divisor.plain()})"
        scale.offset.signum() != 0 -> "($raw*${scale.step.plain()})+(${scale.offset.plain()})"
        scale.step.compareTo(BigDecimal.ONE) != 0 -> "$raw*${scale.step.plain()}"
        else -> raw
    }
    val limit = if (signed) unsignedLimit.shiftRight(1) else unsignedLimit
    val low = if (signed) limit.negate() else BigInteger.ZERO
    fun convert(n: BigInteger) =
        (n.toBigDecimal() * scale.step + scale.offset).divide(scale.divisor, MathContext.DECIMAL64)
    val bounds = listOf(convert(low), convert(limit - BigInteger.ONE)).sorted()
    return TorquePid(field, read.requestHex, equation, bounds.first().plain(), bounds.last().plain(), unit)
}

internal fun torqueCsv(pids: List<TorquePid>, target: DdtCanTarget): String {
    require(target.tx.length == 3) { "Cabeçalho Torque incompatível" }
    require(pids.isNotEmpty()) { "Nenhum parâmetro compatível para exportar" }
    fun quote(value: String): String = "\"${value.replace(Regex("[\\r\\n\\p{Cntrl}]"), " ").replace("\"", "\"\"")}\""
    val headings = listOf("Name", "ShortName", "ModeAndPID", "Equation", "Min Value", "Max Value", "Units", "OBD Header")
    return buildString {
        appendLine(headings.joinToString(",", transform = ::quote))
        pids.forEachIndexed { index, pid ->
            val shortName = "DDT${index + 1}"
            appendLine(listOf("DDT ${pid.label}", shortName, pid.command, pid.equation, pid.minimum, pid.maximum,
                pid.unit, target.tx).joinToString(",", transform = ::quote))
        }
    }
}

private fun BigDecimal.plain() = stripTrailingZeros().toPlainString()
