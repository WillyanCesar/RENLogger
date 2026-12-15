package br.redlogger

internal data class DdtRestoreValue(val field: DdtConfiguration, val input: String)

internal fun ddtRestoreValues(backup: ModuleBackup, expected: ModuleBackupIdentity,
    fields: List<DdtConfiguration>): List<DdtRestoreValue> {
    require(backup.identity == expected) { "O backup não corresponde ao veículo, à ECU ou à definição DDT atual" }
    return fields.mapNotNull { field ->
        val response = backup.responses[field.read.requestHex] ?: return@mapNotNull null
        runCatching {
            val raw = field.currentPayload(response)
            val unsigned = field.rawValue(raw)
            val input = if (field.options.isNotEmpty()) unsigned.toString() else {
                val scale = requireNotNull(field.decimal)
                val signed = if (scale.signed && unsigned.testBit(scale.bits - 1))
                    unsigned.subtract(java.math.BigInteger.ONE.shiftLeft(scale.bits)) else unsigned
                (signed.toBigDecimal() * scale.step + scale.offset).divide(scale.divisor).stripTrailingZeros().toPlainString()
            }
            require(field.withValue(raw, input) == raw) { "Valor do backup incompatível com o campo" }
            DdtRestoreValue(field, input)
        }.getOrNull()
    }
}
