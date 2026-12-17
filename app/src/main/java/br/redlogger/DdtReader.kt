package br.redlogger

import kotlinx.serialization.json.*
import java.math.BigInteger
import java.util.Locale

internal data class DdtReading(val name: String, val value: String?, val unit: String)
internal data class DdtRead(val name: String, val requestHex: String, val prefix: List<Int>,
    val minimum: Int, val fields: JsonObject)

internal class DdtReader(private val root: JsonObject) {
    private val requests = root["requests"]
    private val definitions = root["data"] as? JsonObject

    fun displayConfigurations(body: Boolean = false): List<DdtConfiguration> {
        val fields = definitions ?: return emptyList()
        return procedureRequests.values.mapNotNull { it.singleOrNull() }.flatMap {
            parseDisplayConfigurations(it, reads, fields, root.string("endian").orEmpty(), body)
        }.groupBy(DdtConfiguration::field).values.mapNotNull { it.singleOrNull() }
    }

    private val procedureRequests by lazy {
        when (requests) {
            is JsonArray -> requests.mapNotNull { (it as? JsonObject)?.let { node -> node.string("name")?.let { name -> name to node } } }
            is JsonObject -> requests.mapNotNull { (key, value) ->
                (value as? JsonObject)?.let { (it.string("name") ?: key) to it }
            }
            else -> emptyList()
        }.groupBy({ it.first }, { it.second })
    }

    fun uniqueRequest(name: String) = procedureRequests[name]?.singleOrNull()

    fun family(read: DdtRead, field: String): String {
        val data = definitions?.get(field) as? JsonObject
        val code = data?.identText("codeMR")?.uppercase(Locale.ROOT)
        if (code != null && code.matches(Regex("(PR|ET|ID)[0-9]{2,6}"))) return code
        if (read.requestHex == "2180" || read.requestHex.startsWith("22F1") ||
            data?.identText("bytesascii") == "true" && read.name.contains("ident", true)) return "ID"
        if (data?.get("lists") is JsonObject || data?.identText("bitscount") == "1") return "ET"
        return "PR"
    }

    fun quickWriteFields(): Set<String> = procedureRequests.values.flatten().flatMap { request ->
        val command = request.identText("sentbytes").orEmpty()
        if (command.startsWith("2E", true) || command.startsWith("3B", true))
            (request["sendbyte_dataitems"] as? JsonObject)?.keys.orEmpty() else emptySet()
    }.toSet()

    fun workshopRequiresAuthentication(name: String): Boolean {
        val command = procedureRequests[name]?.singleOrNull()?.string("sentbytes").orEmpty()
        return parseHex(command)?.firstOrNull() in setOf(0x27, 0x29)
    }

    fun workshopFields(name: String): List<String> {
        val request = requireNotNull(procedureRequests[name]?.singleOrNull()) { "Requisição ausente ou ambígua ($name)" }
        require(parseHex(request.string("sentbytes").orEmpty()) != null) { "Requisição inválida ($name)" }
        val fields = request["sendbyte_dataitems"] ?: return emptyList()
        require(fields is JsonObject && fields.values.all { it is JsonObject }) { "Campos inválidos ($name)" }
        return fields.keys.toList()
    }

    val reads: List<DdtRead> = when (requests) {
        is JsonArray -> requests.mapNotNull { parseRead(it as? JsonObject) }
        is JsonObject -> requests.mapNotNull { (name, request) -> parseRead(request as? JsonObject, name) }
        else -> emptyList()
    }.sortedBy { it.name.lowercase(Locale.ROOT) }

    fun decode(request: DdtRead, input: String, decimalRaw: Boolean = false): List<DdtReading> {
        val value = parseHex(input) ?: error("Informe somente os bytes hexadecimais da resposta, sem cabeçalho CAN")
        require(value.take(request.prefix.size) == request.prefix) { "A resposta pertence a outra requisição ou é negativa" }
        require(value.size >= request.minimum) { "Resposta menor que o tamanho indicado na definição" }
        return request.fields.map { (name, item) ->
            val definition = definitions?.get(name) as? JsonObject
            DdtReading(name, decodeField(value, item as? JsonObject, definition, decimalRaw), definition?.string("unit").orEmpty())
        }
    }

    fun fieldUnit(name: String): String = (definitions?.get(name) as? JsonObject)?.string("unit")?.trim().orEmpty()

    fun customization(request: String): DdtCustomization? {
        val node = procedureRequests[request]?.singleOrNull() ?: return null
        val template = parseHex(node.string("sentbytes").orEmpty()) ?: return null
        val headerBytes = when (template.first()) { 0x2E -> 3; 0x3B -> 2; else -> return null }
        val fields = node["sendbyte_dataitems"] as? JsonObject ?: return null
        val items = fields.mapNotNull { (name, raw) ->
            val definition = definitions?.get(name) as? JsonObject ?: return@mapNotNull null
            val item = raw as? JsonObject ?: return@mapNotNull null
            val packing = ddtPackedField(item, definition, root.string("endian").orEmpty()) ?: return@mapNotNull null
            if (packing.start < headerBytes || packing.extract(template) == null) return@mapNotNull null
            val decimal = ddtDecimalField(definition)
            if (definition.string("scaled") == "true" && decimal == null) return@mapNotNull null
            DdtCustomizationField(name, packing, ddtOptions(definition), decimal, definition.string("bytesascii") == "true")
        }
        return items.takeIf(List<DdtCustomizationField>::isNotEmpty)?.let { DdtCustomization(request, template, it) }
    }

    fun torquePid(read: DdtRead, field: String): TorquePid? {
        val definition = definitions?.get(field) as? JsonObject ?: return null
        val item = read.fields[field] as? JsonObject ?: return null
        return torquePid(read, field, definition, item, root.string("endian").orEmpty())
    }

    fun fieldComment(name: String): String? =
        (definitions?.get(name) as? JsonObject)?.string("comment")?.trim()?.takeIf {
            it.isNotBlank() && !it.equals(name, ignoreCase = true)
        }

    fun decimalInput(input: DdtDisplay): DdtDecimalField? = inputDefinition(input)?.let(::ddtDecimalField)

    fun inputOptions(input: DdtDisplay): List<DdtValueOption> =
        inputDefinition(input)?.let(::ddtOptions).orEmpty()

    private fun inputDefinition(input: DdtDisplay): JsonObject? {
        val request = when (requests) {
            is JsonArray -> requests.asSequence().mapNotNull { it as? JsonObject }
                .filter { it.string("name") == input.request }.take(2).toList().singleOrNull()
            is JsonObject -> (requests[input.request] as? JsonObject)
                ?: requests.values.asSequence().mapNotNull { it as? JsonObject }
                    .filter { it.string("name") == input.request }.take(2).toList().singleOrNull()
            else -> null
        } ?: return null
        val fields = request["sendbyte_dataitems"] as? JsonObject ?: return null
        if (fields[input.name] !is JsonObject) return null
        return definitions?.get(input.name) as? JsonObject
    }

    private fun decodeField(response: List<Int>, item: JsonObject?, definition: JsonObject?, decimalRaw: Boolean): String? {
        if (item == null || definition == null) return null
        val packing = ddtPackedField(item, definition, root.string("endian").orEmpty()) ?: return null
        val raw = packing.extract(response) ?: return null
        val bits = packing.bits
        val bytes = packing.width
        val rawHex = raw.toString(16).uppercase(Locale.ROOT).padStart(bytes * 2, '0')
        if (definition.string("bytesascii") == "true") {
            if (packing.offset != 0 || bits % 8 != 0) return null
            return rawHex.chunked(2).map { it.toInt(16) }
                .takeWhile { it != 0 }.joinToString("") { if (it in 32..126) it.toChar().toString() else "�" }
        }
        val signed = definition.string("signed") == "true"
        if (signed && bytes !in 1..2) return null
        val value = if (signed && raw.testBit(bytes * 8 - 1)) raw.subtract(BigInteger.ONE.shiftLeft(bytes * 8)) else raw
        if (definition.string("scaled") != "true") {
            val options = ddtOptions(definition)
            val label = options.firstOrNull { it.code == value }?.label
            if (label != null) return label
            val hasOptions = (definition["lists"] as? JsonObject)?.isNotEmpty() == true
            val numeric = definition.string("unit").orEmpty().isNotBlank()
            return if (!hasOptions && bits <= 64 && (numeric || decimalRaw)) value.toString() else "0x$rawHex"
        }
        val step = definition.number("step", 1.0) ?: return null
        val offsetValue = definition.number("offset", 0.0) ?: return null
        val divisor = definition.number("divideby", 1.0) ?: return null
        if (divisor == 0.0) return null
        return ((value.toDouble() * step + offsetValue) / divisor).takeIf(Double::isFinite)?.toString()
    }
}

private fun parseRead(item: JsonObject?, fallback: String? = null): DdtRead? {
    item ?: return null
    val name = item.string("name") ?: fallback ?: return null
    val request = parseHex(item.string("sentbytes").orEmpty()) ?: return null
    if (item["sendbyte_dataitems"] != null && (item["sendbyte_dataitems"] as? JsonObject)?.isEmpty() != true) return null
    val prefix = when {
        request.size == 3 && request[0] == 0x22 -> listOf(0x62, request[1], request[2])
        request.size == 2 && request[0] == 0x21 -> listOf(0x61, request[1])
        else -> return null
    }
    val fields = item["receivebyte_dataitems"] as? JsonObject ?: return null
    if (fields.isEmpty()) return null
    return DdtRead(name, request.joinToString("") { hex(it) }, prefix,
        (item.string("minbytes")?.toIntOrNull() ?: 0).coerceAtLeast(prefix.size), fields)
}

private fun parseHex(value: String): List<Int>? {
    val cleaned = value.filterNot(Char::isWhitespace)
    if (cleaned.isEmpty() || cleaned.length > 8192 || cleaned.length % 2 != 0 ||
        cleaned.any { it !in "0123456789abcdefABCDEF" }) return null
    return cleaned.chunked(2).map { it.toInt(16) }
}

private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.number(key: String, default: Double): Double? =
    if (!containsKey(key)) default else string(key)?.toDoubleOrNull()?.takeIf(Double::isFinite)

