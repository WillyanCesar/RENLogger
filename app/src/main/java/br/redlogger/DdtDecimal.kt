package br.redlogger

import kotlinx.serialization.json.*
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Locale

internal data class DdtDecimalField(
    val bits: Int,
    val signed: Boolean,
    val step: BigDecimal,
    val offset: BigDecimal,
    val divisor: BigDecimal,
    val unit: String
) {
    private val modulus = BigInteger.ONE.shiftLeft(bits)
    private val min = if (signed) modulus.shiftRight(1).negate() else BigInteger.ZERO
    private val max = (if (signed) modulus.shiftRight(1) else modulus).subtract(BigInteger.ONE)

    fun preview(input: String): String {
        val normalized = input.trim().replace(',', '.')
        require(normalized.length <= 128 && decimal.matches(normalized)) {
            "Informe um número decimal válido."
        }
        val value = normalized.toBigDecimal()
        val (raw, remainder) = (value * divisor - offset).divideAndRemainder(step)
        require(remainder.signum() == 0) { "O valor não corresponde à resolução deste campo." }
        val integer = raw.toBigIntegerExact()
        require(integer in min..max) { "O valor está fora da faixa definida para este campo." }
        val unsigned = if (integer.signum() < 0) integer + modulus else integer
        val hex = unsigned.toString(16).uppercase(Locale.ROOT).padStart((bits + 3) / 4, '0')
        return "0x$hex"
    }

    private companion object {
        val decimal = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")
    }
}

internal fun ddtDecimalField(definition: JsonObject): DdtDecimalField? {
    fun field(key: String) = (definition[key] as? JsonPrimitive)?.contentOrNull
    val bits = field("bitscount")?.toIntOrNull()?.takeIf { it in 1..64 } ?: return null
    if (field("scaled") != "true" || field("bytesascii") == "true" ||
        (definition["lists"] as? JsonObject)?.isNotEmpty() == true) return null
    fun scale(key: String, default: BigDecimal): BigDecimal? {
        if (key !in definition) return default
        val value = field(key)?.takeIf { it.length <= 64 }?.toBigDecimalOrNull() ?: return null
        return value.takeIf { it.scale() in -32..32 }
    }
    val step = scale("step", BigDecimal.ONE)?.takeUnless { it.signum() == 0 } ?: return null
    val offset = scale("offset", BigDecimal.ZERO) ?: return null
    val divisor = scale("divideby", BigDecimal.ONE)?.takeUnless { it.signum() == 0 } ?: return null
    return DdtDecimalField(bits, field("signed") == "true", step, offset, divisor, field("unit").orEmpty())
}
