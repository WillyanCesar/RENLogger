package br.redlogger

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale
import org.w3c.dom.Element

internal data class ClipMnemonic(val name: String, val command: String, val positive: String,
    val start: Int, val bit: Int, val size: Int, val little: Boolean, val signed: Boolean) {
    fun decodeHex(reply: String): String {
        val frame = reply.filterNot(Char::isWhitespace).uppercase(Locale.ROOT)
        require(frame.length in 2..8192 && frame.length % 2 == 0 &&
            frame.all { it in "0123456789ABCDEF" } && frame.startsWith(positive)) {
            "Resposta incompatível com $command"
        }
        val bytes = (size + bit + 7) / 8
        require(frame.length >= (start - 1 + bytes) * 2) { "Resposta truncada para $name" }
        val block = frame.substring((start - 1) * 2, (start - 1 + bytes) * 2)
        val hex = if (bit == 0 && size % 8 == 0) block else
            block.toBigInteger(16).shiftRight(bytes * 8 - (size + bit))
                .and(BigInteger.ONE.shiftLeft(size) - BigInteger.ONE).toString(16)
                .uppercase(Locale.ROOT).padStart(bytes * 2, '0')
        return if (little) hex.chunked(2).asReversed().joinToString("") else hex
    }

    fun decode(reply: String): Long {
        val value = decodeHex(reply).toLong(16)
        return if (signed && (value and (1L shl (size - 1))) != 0L) value - (1L shl size) else value
    }
}

internal enum class ClipFormulaKind(val prefix: String, val optimizerKey: String) {
    Parameter("PR", "Parameter"), State("ET", "State"), Identification("ID", "Identification");

    companion object {
        fun forCode(code: String) = entries.firstOrNull { code.startsWith(it.prefix) }
    }
}

internal data class ClipFormula(val equation: String, val inputs: List<ClipMnemonic>,
    val kind: ClipFormulaKind = ClipFormulaKind.Parameter, val states: Map<String, String> = emptyMap()) {
    val commands get() = inputs.map(ClipMnemonic::command).distinct()
    fun evaluate(frames: Map<String, String>): String {
        fun reply(input: ClipMnemonic) = requireNotNull(frames[input.command]) { "Falta resposta para ${input.command}" }
        if (kind == ClipFormulaKind.Identification) {
            val values = inputs.associate { it.name to it.decodeHex(reply(it)) }
            return clipIdentification(equation, values)
        }
        val values = inputs.associate { it.name to it.decode(reply(it)) }
        val raw = ArithmeticFormula(equation, values).evaluate().stripTrailingZeros().toPlainString()
        return states[raw] ?: raw
    }
}

internal fun clipFormula(entries: Map<String, String>, reference: String, kind: ClipFormulaKind = ClipFormulaKind.Parameter,
    states: Map<String, String> = emptyMap()): ClipFormula {
    val parameter = clipFragment(entries, "${kind.optimizerKey}\\$reference")
    val calculation = requireNotNull(parameter.elements("Computation").singleOrNull()) { "Fórmula ausente ou ambígua" }
    return compileClipFormula(entries, calculation, kind, states)
}

internal fun clipFragment(entries: Map<String, String>, key: String): Element {
    val value = requireNotNull(entries[key]?.takeIf(String::isNotBlank)) { "Definição CLIP ausente ($key)" }
    return value.byteInputStream().use { parseClipXml(it, 512 * 1024) }
}

internal fun compileClipFormula(entries: Map<String, String>, calculation: Element,
    kind: ClipFormulaKind = ClipFormulaKind.State, states: Map<String, String> = emptyMap()): ClipFormula {
    fun xml(key: String): Element {
        return clipFragment(entries, key)
    }
    val equation = calculation.first("Value")?.textContent?.trim().orEmpty()
    val inputs = calculation.elements("Mnemo").map { it.attr("name") }.distinct()
    require(inputs.size <= 32 && equation.length in 1..512) { "Fórmula CLIP fora dos limites" }
    val reads = inputs.map { name ->
        val mnemonic = xml("Mnemonic\\$name")
        val data = requireNotNull(mnemonic.first("MnemoDatas")) { "Campo sem descrição ($name)" }
        val serviceId = requireNotNull(mnemonic.elements("ServiceID").singleOrNull()?.attr("name")) {
            "Campo com serviço ausente ou ambíguo ($name)"
        }
        val service = xml("Service\\$serviceId")
        val start = requireNotNull(service.first("Start")) { "Serviço sem início definido" }
        val command = start.first("Request")?.attr("val").orEmpty().filterNot(Char::isWhitespace).uppercase(Locale.ROOT)
        require(command.matches(Regex("21[0-9A-F]{2}|22[0-9A-F]{4}"))) { "O serviço $serviceId não é uma leitura fixa 21 ou 22" }
        require(start.elements("Param").isEmpty()) { "A leitura $serviceId exige parâmetros de envio" }
        val simple = requireNotNull(service.elements("Simple").singleOrNull()) { "Resposta simples ausente ou ambígua" }
        val declared = simple.attr("val").filterNot(Char::isWhitespace).uppercase(Locale.ROOT)
        val expected = if (command.startsWith("21")) "61" + command.drop(2) else "62" + command.drop(2)
        require(declared.length in 2..64 && declared.length % 2 == 0 &&
            declared.all { it in "0123456789ABCDEF" } &&
            (declared.startsWith(expected) || expected.startsWith(declared))) { "Prefixo CLIP incompatível" }
        val prefix = if (declared.length > expected.length) declared else expected
        val position = requireNotNull(simple.elements("MnemoLocation").filter { it.attr("name") == name }.singleOrNull()) {
            "Campo sem posição única na resposta simples ($name)"
        }
        val first = position.attr("startByte").toIntOrNull() ?: 0
        val bit = position.attr("startBit").toIntOrNull() ?: -1
        val size = data.attr("bitsLength").toIntOrNull() ?: 0
        val signed = kind == ClipFormulaKind.Parameter && data.attr("type").startsWith("SNUM")
        val little = data.attr("littleEndian") == "1"
        val validSize = if (kind == ClipFormulaKind.Identification) bit == 0 && size in 8..512 && size % 8 == 0
            else size in 1..32
        require(first in (prefix.length / 2 + 1)..4096 && bit in 0..7 && validSize &&
            (!signed || (size in setOf(8, 16, 32) && data.attr("type") == "SNUM$size")) &&
            (!(signed || little) || (bit == 0 && size % 8 == 0))) { "Posição ou tipo CLIP incompatível ($name)" }
        ClipMnemonic(name, command, prefix, first, bit, size, little, signed)
    }
    if (kind == ClipFormulaKind.Identification) clipIdentification(equation, inputs.associateWith { "00" })
    else ArithmeticFormula(equation, inputs.associateWith { 0L }, validateOnly = true).evaluate()
    return ClipFormula(equation, reads, kind, states)
}

private val identificationTerm = Regex("""\$([A-Za-z]+)\$\(\s*([A-Za-z_][A-Za-z0-9_]*)\s*\)|"([^"\\\r\n]*)""" + "\"")

private fun clipIdentification(equation: String, values: Map<String, String>): String {
    var offset = 0
    fun space() { while (equation.getOrNull(offset)?.isWhitespace() == true) offset++ }
    return buildString {
        while (true) {
            space()
            val match = identificationTerm.matchAt(equation, offset)
                ?: error("Conversão de identificação CLIP não suportada na posição ${offset + 1}")
            val (_, function, name, literal) = match.groupValues
            if (function.isEmpty()) append(literal)
            else {
                val hex = requireNotNull(values[name]) { "Campo de identificação desconhecido ($name)" }
                when (function) {
                    "HexaToAscii" -> append(hex.chunked(2).map { it.toInt(16) }
                        .filter { it in 32..126 }.map(Int::toChar).joinToString(""))
                    "HexaToString", "HexaToDec" -> append(hex)
                    else -> error("Conversão de identificação CLIP não suportada ($function)")
                }
            }
            offset = match.range.last + 1
            space()
            if (offset == equation.length) break
            require(equation[offset++] == '+') { "Operador de identificação CLIP não suportado" }
        }
    }
}

private class ArithmeticFormula(private val source: String, private val values: Map<String, Long>,
    private val validateOnly: Boolean = false) {
    private var offset = 0
    private var depth = 0
    private val precision = MathContext.DECIMAL64
    // Keep integer division consistent with the Python 2 calculator in PyRen.
    private data class Value(val number: BigDecimal, val integer: Boolean)

    fun evaluate(): BigDecimal {
        val result = expression(0)
        space()
        require(offset == source.length) { "Operador CLIP não suportado na posição ${offset + 1}" }
        return result.number
    }

    private fun expression(minimum: Int): Value {
        require(++depth <= 32) { "Fórmula CLIP profunda demais" }
        try {
            var value = operand()
            while (true) {
                space()
                val op = operators.firstOrNull { source.startsWith(it, offset) } ?: return value
                val priority = precedence.getValue(op)
                if (priority < minimum) return value
                offset += op.length
                // PyRen leaves &, == and != without a PLY precedence declaration.
                val right = expression(if (priority == 0) priority else priority + 1)
                value = apply(op, value, right)
            }
        } finally {
            depth--
        }
    }

    private fun operand(): Value {
        require(++depth <= 32) { "Fórmula CLIP profunda demais" }
        try {
            if (take('+')) return operand()
            if (take('-')) return operand().let { Value(it.number.negate(), it.integer) }
            if (take('(')) {
                val value = expression(0)
                require(take(')')) { "Parêntese sem fechamento na fórmula CLIP" }
                return value
            }
            space()
            val match = token.matchAt(source, offset) ?: error("Expressão CLIP inválida na posição ${offset + 1}")
            offset = match.range.last + 1
            val text = match.value
            return when {
                text.startsWith("0x", true) -> Value(text.drop(2).toBigInteger(16).toBigDecimal(), true)
                text.first().isDigit() || text.first() == '.' -> {
                    val number = text.toBigDecimal()
                    require(number.scale() in -64..96) { "Expoente CLIP fora da faixa suportada" }
                    Value(number, '.' !in text && 'e' !in text.lowercase(Locale.ROOT))
                }
                else -> Value(requireNotNull(values[text]) { "Campo desconhecido na fórmula CLIP ($text)" }.toBigDecimal(), true)
            }
        } finally {
            depth--
        }
    }

    private fun apply(operator: String, a: Value, b: Value): Value {
        fun flag(value: Boolean) = Value(if (value) BigDecimal.ONE else BigDecimal.ZERO, true)
        fun integer(value: Value): BigInteger {
            require(value.integer) { "O operador $operator exige valores inteiros" }
            return value.number.toBigIntegerExact()
        }
        val order = a.number.compareTo(b.number)
        return when (operator) {
            "+" -> combine(a, b, BigDecimal::add)
            "-" -> combine(a, b, BigDecimal::subtract)
            "*" -> combine(a, b, BigDecimal::multiply)
            "/" -> {
                require(validateOnly || b.number.signum() != 0) { "Divisão por zero na fórmula CLIP" }
                val whole = a.integer && b.integer
                val result = when {
                    validateOnly -> BigDecimal.ZERO
                    whole -> a.number.divide(b.number, 0, RoundingMode.FLOOR)
                    else -> a.number.divide(b.number, precision)
                }
                Value(result, whole)
            }
            "&" -> Value(integer(a).and(integer(b)).toBigDecimal(), true)
            "#" -> {
                val shift = integer(b)
                require(shift.signum() >= 0 && shift <= BigInteger.valueOf(1024)) { "Posição de bit CLIP inválida" }
                flag(integer(a).testBit(shift.toInt()))
            }
            "==" -> flag(order == 0)
            "!=" -> flag(order != 0)
            "<=" -> flag(order <= 0)
            ">=" -> flag(order >= 0)
            "<" -> flag(order < 0)
            ">" -> flag(order > 0)
            "||" -> flag(a.number.signum() != 0 || b.number.signum() != 0)
            "&&" -> flag(a.number.signum() != 0 && b.number.signum() != 0)
            else -> error("Operador CLIP incompatível")
        }
    }

    private fun combine(a: Value, b: Value, operation: (BigDecimal, BigDecimal, MathContext) -> BigDecimal): Value {
        val integer = a.integer && b.integer
        return Value(operation(a.number, b.number, if (integer) MathContext.UNLIMITED else precision), integer)
    }

    private fun space() { while (source.getOrNull(offset)?.isWhitespace() == true) offset++ }
    private fun take(char: Char): Boolean {
        space()
        if (source.getOrNull(offset) != char) return false
        offset++
        return true
    }

    private companion object {
        val token = Regex("""0[xX][0-9A-Fa-f]{1,16}|(?:[0-9]{1,32}(?:\.[0-9]{0,32})?|\.[0-9]{1,32})(?:[Ee][+-]?[0-9]{1,2})?|[A-Za-z_][A-Za-z0-9_]{0,80}""")
        val precedence = mapOf("&" to 0, "==" to 0, "!=" to 0, "+" to 1, "-" to 1, "*" to 2, "/" to 2,
            "#" to 3, "<=" to 4, ">=" to 5, "<" to 6, ">" to 7, "||" to 8, "&&" to 9)
        val operators = precedence.keys.sortedByDescending(String::length)
    }
}
