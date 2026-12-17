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
internal val renaultR2Read = DdtRead("Identificação Renault R2", "2180", listOf(0x61, 0x80), 15, JsonObject(emptyMap()))

internal fun parseRenaultR2(response: String): RenaultIdentity? {
    val frame = payload(response, renaultR2Read.prefix) ?: return null
    val bytes = renaultR2Read.prefix + frame
    val compact = bytes.size < 20
    if (bytes.size < 15) return null
    val diagnostic = if (compact) 2 else 7
    val supplierStart = diagnostic + 1
    val supplierBytes = bytes.subList(supplierStart, supplierStart + 4)
    if (supplierBytes.any { it != 0 && it !in 32..126 }) return null
    val supplier = supplierBytes.map(Int::toChar).joinToString("").trim(' ', '\u0000')
    if (supplier.isEmpty() || '\u0000' in supplier) return null
    fun hexadecimal(start: Int, end: Int) = bytes.subList(start, end).joinToString("") { hex(it) }
    return RenaultIdentity(bytes[diagnostic], supplier.uppercase(Locale.ROOT),
        if (compact) hexadecimal(7, 11) else hexadecimal(16, 18),
        if (compact) hexadecimal(11, 15) else hexadecimal(18, 20))
}

internal data class EcuScanTarget(val target: DdtCanTarget, val modules: List<CatalogModule>)
internal data class EcuScanResult(
    val target: EcuScanTarget,
    val message: String,
    val identity: RenaultIdentity? = null,
    val matches: List<CatalogModule> = emptyList()
)

private fun identificationRead(did: Int) = DdtRead(
    "Identificação UDS", "22F1${hex(did)}", listOf(0x62, 0xF1, did), 4, JsonObject(emptyMap())
)

internal val scanSessionCommands = setOf("1003", "1001", "10C0", "1081")

internal suspend fun scanEcuWithSessions(
    target: EcuScanTarget,
    read: suspend (DdtCanTarget, DdtRead) -> String
): EcuScanResult {
    val initial = scanEcu(target, read = read)
    if (initial.matches.isNotEmpty()) return initial

    suspend fun sessionCommand(command: String): Boolean {
        val mode = command.takeLast(2).toInt(16)
        val request = DdtRead("Sessão de identificação", command, listOf(0x50, mode), 2, JsonObject(emptyMap()))
        return try {
            read(target.target, request)
            true
        } catch (_: DdtNoResponse) {
            false
        } catch (_: DdtResponseMismatch) {
            false
        }
    }

    var best = initial
    for ((open, close) in listOf("1003" to "1001", "10C0" to "1081")) {
        if (!sessionCommand(open)) continue
        var transportLost = false
        val result = try {
            scanEcu(target, udsOnly = open == "1003", legacyOnly = open == "10C0", read = read)
        } catch (failure: Exception) {
            transportLost = failure is kotlinx.coroutines.CancellationException || isElmConnectionFailure(failure)
            throw failure
        } finally {
            if (!transportLost) sessionCommand(close)
        }
        if (result.matches.isNotEmpty()) return result
        if (best.identity == null && result.identity != null) best = result
    }
    return best
}

internal suspend fun scanEcu(
    target: EcuScanTarget,
    udsOnly: Boolean = false,
    legacyOnly: Boolean = false,
    read: suspend (DdtCanTarget, DdtRead) -> String
): EcuScanResult {
    var incompatibleReply = false
    suspend fun readIdentification(request: DdtRead): String? = try {
        read(target.target, request)
    } catch (_: DdtNoResponse) {
        null
    } catch (_: DdtResponseMismatch) {
        incompatibleReply = true
        null
    }
    fun finish(identity: RenaultIdentity): EcuScanResult {
        val matches = target.modules.filter { identity in it.identities }
        val message = when (matches.size) {
            0 -> "Identificação lida • sem correspondência no catálogo"
            1 -> "Correspondência exata"
            else -> "${matches.size} definições coincidentes"
        }
        return EcuScanResult(target, message, identity, matches)
    }
    val legacy = if (udsOnly) null else readIdentification(renaultR2Read)
    val legacyResult = legacy?.let(::parseRenaultR2)?.let(::finish)
    if (legacyResult != null && (legacyResult.matches.isNotEmpty() || target.modules.isEmpty())) return legacyResult
    suspend fun uds(did: Int): List<Int>? {
        val request = identificationRead(did)
        return readIdentification(request)?.let { payload(it, request.prefix) }?.takeIf(List<Int>::isNotEmpty)
    }
    val diag = if (legacyOnly) null else uds(0xA0)
    if (diag == null) {
        return legacyResult ?: EcuScanResult(target,
            if (legacy != null || incompatibleReply) "Identificação inconclusiva" else "Sem resposta")
    }
    fun ascii(bytes: List<Int>?): String? {
        val trimmed = bytes?.dropLastWhile { it == 0 || it == 255 || it == 32 } ?: return null
        if (trimmed.isEmpty() || trimmed.any { it !in 32..126 }) return null
        return trimmed.map(Int::toChar).joinToString("").trim().uppercase(Locale.ROOT).takeIf(String::isNotBlank)
    }
    val supplier = ascii(uds(0x8A))
    val software = ascii(uds(0x94))
    val version = ascii(uds(0x95))
    return if (diag.size == 1 && supplier != null && software != null && version != null) {
        val result = finish(RenaultIdentity(diag.single(), supplier, software, version))
        if (result.matches.isEmpty()) legacyResult ?: result else result
    } else legacyResult ?: EcuScanResult(target, "Respondeu • identificação UDS incompleta")
}

internal fun JsonObject.ecuIdentities(): Set<RenaultIdentity> =
    (this["autoidents"] as? JsonArray).orEmpty().mapNotNull { node ->
        val entry = node as? JsonObject ?: return@mapNotNull null
        val diagnostic = entry.identText("diagnostic_version")?.toIntOrNull() ?: return@mapNotNull null
        val supplier = entry.identText("supplier_code")?.uppercase(Locale.ROOT) ?: return@mapNotNull null
        val software = entry.identText("soft_version")?.uppercase(Locale.ROOT) ?: return@mapNotNull null
        val version = entry.identText("version")?.uppercase(Locale.ROOT) ?: return@mapNotNull null
        RenaultIdentity(diagnostic, supplier, software, version)
    }.toSet()

internal fun matchInjectionDefinitions(index: JsonObject, identity: RenaultIdentity): List<String> =
    index.mapNotNull { (filename, node) ->
        val row = node as? JsonObject ?: return@mapNotNull null
        if (row.identText("address").equals("7A", true) &&
            row.identText("protocol").equals("CAN", true) && identity in row.ecuIdentities()) filename else null
    }.sorted()

internal fun JsonObject.identText(key: String) =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
