package br.redlogger

import kotlinx.serialization.json.*
import java.util.Locale

internal data class RenaultIdentity(
    val diagnosticVersion: Int,
    val supplier: String,
    val software: String,
    val version: String
)

internal val injectionCanTarget = DdtCanTarget("7E0", "7E8")
internal val renaultR2Read = DdtRead("Identificação Renault R2", "2180", listOf(0x61, 0x80), 26, JsonObject(emptyMap()))

internal fun parseRenaultR2(response: String): RenaultIdentity? {
    val frame = payload(response, renaultR2Read.prefix) ?: return null
    val bytes = renaultR2Read.prefix + frame
    if (bytes.size < renaultR2Read.minimum) return null
    val supplierBytes = bytes.subList(8, 12)
    if (supplierBytes.any { it != 0 && it !in 32..126 }) return null
    val supplier = supplierBytes.map(Int::toChar).joinToString("").trim(' ', '\u0000')
    if (supplier.isEmpty() || '\u0000' in supplier) return null
    fun hexadecimal(start: Int) = bytes.subList(start, start + 2).joinToString("") { hex(it) }
    return RenaultIdentity(bytes[7], supplier.uppercase(Locale.ROOT), hexadecimal(16), hexadecimal(18))
}

internal fun matchInjectionDefinitions(index: JsonObject, identity: RenaultIdentity): List<String> =
    index.mapNotNull { (filename, node) ->
        val row = node as? JsonObject ?: return@mapNotNull null
        if (!row.identText("address").equals("7A", true) || !row.identText("protocol").equals("CAN", true)) {
            return@mapNotNull null
        }
        val identifiers = row["autoidents"] as? JsonArray ?: return@mapNotNull null
        val match = identifiers.any {
            val entry = it as? JsonObject ?: return@any false
            entry.identText("diagnostic_version")?.toIntOrNull() == identity.diagnosticVersion &&
                entry.identText("supplier_code").equals(identity.supplier, true) &&
                entry.identText("soft_version").equals(identity.software, true) &&
                entry.identText("version").equals(identity.version, true)
        }
        filename.takeIf { match }
    }.sorted()

private fun JsonObject.identText(key: String) =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()
