package br.redlogger

import java.math.BigInteger
import java.util.Locale
import kotlinx.serialization.json.JsonObject

internal data class DdtPackedField(val start: Int, val offset: Int, val bits: Int, val little: Boolean) {
    val width get() = (bits + 7) / 8
    private val span get() = (bits + offset + 7) / 8
    private val mask get() = BigInteger.ONE.shiftLeft(bits) - BigInteger.ONE
    private val shift get() = if (little) offset else span * 8 - offset - bits

    // DDT4All writes little-endian fields in sections of the first, full and last bytes.
    // Its read path is separate and may address different bits on unaligned layouts.
    private fun writePositions(): List<Int> {
        if (!little) return (offset until offset + bits).toList()
        val end = 8 - offset
        val first = (maxOf(0, end - bits) until end).toList()
        val remaining = bits - first.size
        val tail = remaining % 8
        val fullEnd = 8 + remaining / 8 * 8
        return first + (8 until fullEnd).toList() + (if (tail == 0) emptyList() else (fullEnd + 8 - tail until fullEnd + 8).toList())
    }

    fun wireMask(): Map<Int, Int> = writePositions().groupBy { start + it / 8 }
        .mapValues { (_, positions) -> positions.fold(0) { acc, bit -> acc or (1 shl (7 - bit % 8)) } }

    fun encodeTemplate(frame: List<Int>, value: BigInteger): List<Int> {
        require(start < frame.size && span <= frame.size - start) { "Campo fora da requisição" }
        require(value.signum() >= 0 && value.bitLength() <= bits) { "Valor fora da faixa de bits do campo" }
        val copy = frame.toMutableList()
        writePositions().forEachIndexed { index, bit ->
            val position = start + bit / 8
            val bitMask = 1 shl (7 - bit % 8)
            copy[position] = if (value.testBit(bits - 1 - index)) copy[position] or bitMask
            else copy[position] and bitMask.inv()
        }
        return copy
    }

    fun extract(frame: List<Int>): BigInteger? {
        if (start >= frame.size || span > frame.size - start) return null
        val number = frame.subList(start, start + span).joinToString("", transform = ::hex).toBigInteger(16)
        val masked = number.shiftRight(shift).and(mask)
        return if (little) reverse(masked) else masked
    }

    fun encode(frame: List<Int>, value: BigInteger): List<Int> {
        require(start < frame.size && span <= frame.size - start) { "Campo fora da requisição" }
        require(value.signum() >= 0 && value.bitLength() <= width * 8) { "Valor fora do tamanho do campo" }
        val wireValue = if (little) reverse(value) else value
        require(wireValue.bitLength() <= bits) { "Valor fora da faixa de bits do campo" }
        val block = frame.subList(start, start + span).joinToString("", transform = ::hex).toBigInteger(16)
        val merged = block.andNot(mask.shiftLeft(shift)).or(wireValue.shiftLeft(shift))
        val bytes = merged.toString(16).padStart(span * 2, '0').chunked(2).map { it.toInt(16) }
        return frame.take(start) + bytes + frame.drop(start + span)
    }

    private fun reverse(value: BigInteger) =
        value.toString(16).padStart(width * 2, '0').chunked(2).asReversed().joinToString("").toBigInteger(16)
}

internal fun ddtPackedField(item: JsonObject, definition: JsonObject, inheritedEndian: String): DdtPackedField? {
    val start = item.identText("firstbyte")?.toIntOrNull()?.takeIf { it in 1..4096 }?.minus(1) ?: return null
    val offset = (item.identText("bitoffset")?.toIntOrNull() ?: 0).takeIf { it in 0..7 } ?: return null
    val bits = (definition.identText("bitscount")?.toIntOrNull() ?: 8).takeIf { it in 1..512 } ?: return null
    val endian = item.identText("endian")?.takeUnless { it == "Inherited" } ?: inheritedEndian
    if (endian !in listOf("", "Big", "Little")) return null
    return DdtPackedField(start, offset, bits, endian == "Little")
}

internal data class DdtCustomizationField(val name: String, val packing: DdtPackedField,
    val options: List<DdtValueOption>, val decimal: DdtDecimalField?, val ascii: Boolean) {
    fun encode(input: String): BigInteger {
        if (options.isNotEmpty()) return requireNotNull(options.firstOrNull { it.code.toString() == input }?.code) {
            "Escolha uma opção do catálogo"
        }
        if (decimal != null) return decimal.preview(input).removePrefix("0x").toBigInteger(16)
        if (ascii) {
            require(packing.bits % 8 == 0 && packing.offset == 0 && input.length <= packing.width &&
                input.all { it.code in 32..126 }) { "O texto deve caber no campo e conter apenas caracteres ASCII imprimíveis" }
            return input.padEnd(packing.width).map { hex(it.code) }.joinToString("").toBigInteger(16)
        }
        val raw = input.trim().uppercase(Locale.ROOT).removePrefix("0X")
        require(raw.matches(Regex("[0-9A-F]{1,${packing.width * 2}}"))) { "Informe um valor hexadecimal dentro do tamanho do campo" }
        return raw.toBigInteger(16)
    }
}

internal data class DdtCustomization(val name: String, val template: List<Int>, val fields: List<DdtCustomizationField>) {
    fun preview(field: DdtCustomizationField, input: String): String {
        return preview(mapOf(field to input))
    }

    fun preview(inputs: Map<DdtCustomizationField, String>): String {
        require(inputs.keys.all { it in fields }) { "Campo não pertence à requisição" }
        val touched = mutableMapOf<Int, Int>()
        var result = template
        for ((field, input) in inputs) {
            for ((byte, mask) in field.packing.wireMask()) {
                val previous = touched[byte] ?: 0
                require((previous and mask) == 0) { "Campos selecionados ocupam os mesmos bits" }
                touched[byte] = previous or mask
            }
            result = field.packing.encodeTemplate(result, field.encode(input))
        }
        return result.joinToString(" ", transform = ::hex)
    }
}
