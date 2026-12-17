package br.redlogger

import java.math.BigInteger
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal data class DdtConfiguration(
    val field: String,
    val label: String,
    val read: DdtRead,
    val byteCount: Int,
    val littleEndian: Boolean,
    val options: List<DdtValueOption>,
    val decimal: DdtDecimalField?,
    val packing: DdtPackedField? = null,
    val writeRequest: String? = null
) {
    val did get() = read.requestHex.drop(2)
    val toggle get() = ddtToggle(options)

    fun payload(input: String): String {
        val bytes = (packing?.width ?: byteCount) * 2
        val hex = if (options.isNotEmpty()) {
            val number = input.toBigIntegerOrNull()
            require(options.any { it.code == number }) { "Escolha um valor oferecido pela definição" }
            checkNotNull(number).toString(16).uppercase(Locale.ROOT).padStart(bytes, '0')
        } else {
            requireNotNull(decimal).preview(input).removePrefix("0x")
        }
        require(hex.length == bytes) { "Valor incompatível com o tamanho do campo" }
        if (packing != null) return hex
        return if (littleEndian) hex.chunked(2).asReversed().joinToString("") else hex
    }

    fun withValue(current: String, input: String): String {
        val encoded = payload(input)
        val position = packing ?: return encoded
        require(current.length == byteCount * 2) { "Registro atual incompleto" }
        val prefix = read.prefix
        val merged = position.encode(prefix + current.chunked(2).map { it.toInt(16) }, encoded.toBigInteger(16))
        return merged.drop(prefix.size).joinToString("", transform = ::hex)
    }

    fun rawValue(current: String): BigInteger {
        val position = packing
        if (position != null) return requireNotNull(position.extract(read.prefix + current.chunked(2).map { it.toInt(16) }))
        val hex = if (littleEndian) current.chunked(2).asReversed().joinToString("") else current
        return hex.toBigInteger(16)
    }

    fun currentPayload(response: String): String {
        val bytes = requireNotNull(payload(response, read.prefix)) { "Resposta de configuração incompatível" }
        require(bytes.size == byteCount && bytes.size + read.prefix.size >= read.minimum) {
            "A leitura não devolveu exatamente os bytes do campo"
        }
        return bytes.joinToString("", transform = ::hex)
    }
}

internal data class DdtToggle(val on: BigInteger, val off: BigInteger)

internal fun ddtToggle(options: List<DdtValueOption>): DdtToggle? {
    if (options.size != 2 || options.map { it.code }.toSet() != setOf(BigInteger.ZERO, BigInteger.ONE)) return null
    val onLabels = setOf("on", "true", "enabled", "active", "ligado", "ativo", "sim", "present",
        "displayable", "not inhibited", "ativado")
    val offLabels = setOf("off", "false", "disabled", "inactive", "desligado", "inativo", "nao",
        "absent", "not displayable", "inhibited", "desativado")
    val on = options.singleOrNull { diagnosticText(it.label) in onLabels } ?: return null
    val off = options.singleOrNull { diagnosticText(it.label) in offLabels } ?: return null
    return DdtToggle(on.code, off.code)
}

private val displayConfigurationFields = mapOf(
    "Language_CF" to "Idioma do painel",
    "Config General_DayLuminosityDefaultValue" to "Luminosidade diurna do HUD",
    "Config General_NightLuminosityDefaultValue" to "Luminosidade noturna do HUD",
    "User_1 setting(Brightness)" to "Luminosidade do HUD · perfil 1",
    "WelcomeSequenceInhibition_CF" to "Sequência de boas-vindas do painel"
)
private val bodyConfigurationFields = mapOf(
    "AUTO_LOCK_WITH_SPEED_OR_PRANGE_CF" to "Travamento automático por velocidade ou posição P",
    "SINGLE_DOOR_OPENING_CF" to "Destravamento seletivo da porta",
    "AUTO_RELOCK_BY_TIMEOUT_CF" to "Retravamento automático por tempo",
    "REAR_WIPER_CF" to "Presença do limpador traseiro",
    "REAR_WIPER_WITH_REVERSE_CF" to "Limpador traseiro ao engatar a ré",
    "REAR_DROP_WIPE_CF" to "Varredura adicional após a lavagem traseira",
    "FOLLOW_ME_HOME_CF" to "Follow Me Home",
    "MOTORWAY_FLASH_NB_CF" to "Seta de conforto · número de piscadas",
    "AUTO_FOLDING_ACTIVATION_CF" to "Rebatimento automático dos retrovisores",
    "WELCOME_CF" to "Boas-vindas",
    "WELCOME_WITH_PUDDLE_CF_S" to "Luzes de cortesia nas boas-vindas",
    "AMBIENT_LIGHT_FORCED_BY_DAY_CF" to "Iluminação ambiente durante o dia"
)

internal fun parseDisplayConfigurations(node: JsonObject, reads: List<DdtRead>, definitions: JsonObject,
    endian: String, body: Boolean = false): List<DdtConfiguration> {
    val fields = node["sendbyte_dataitems"] as? JsonObject ?: return emptyList()
    return fields.keys.mapNotNull { field ->
        val label = if (body) bodyConfigurationFields[field] else displayConfigurationFields[field]
            ?: Regex("DisplayableLanguage_P[123]_CF\\.([A-Za-z._]+)").matchEntire(field)?.groupValues?.get(1)
                ?.let { "Idioma no menu · ${it.replace('.', ' ').replace('_', ' ')}" }
        if (label == null) return@mapNotNull null
        parseDisplayConfiguration(node, reads, definitions, endian, fields, field, label, body)
    }
}

private fun parseDisplayConfiguration(node: JsonObject, reads: List<DdtRead>, definitions: JsonObject,
    endian: String, fields: JsonObject, field: String, label: String, body: Boolean): DdtConfiguration? {
    val command = node.identText("sentbytes")?.filterNot(Char::isWhitespace)?.uppercase(Locale.ROOT) ?: return null
    if (!command.matches(Regex("2E[0-9A-F]{4}([0-9A-F]{2}){1,5}"))) return null
    val did = command.substring(2, 6)
    if (node.identText("replybytes")?.filterNot(Char::isWhitespace)?.uppercase(Locale.ROOT) != "6E$did") return null
    if (node["deny_sds"]?.let { it !is JsonArray || it.isNotEmpty() } == true) return null
    val writeItem = fields[field] as? JsonObject ?: return null
    val read = reads.filter { it.requestHex == "22$did" }.singleOrNull() ?: return null
    if (read.fields.keys != fields.keys) return null
    val readItem = read.fields[field] as? JsonObject ?: return null
    val definition = definitions[field] as? JsonObject ?: return null
    val byteCount = (command.length - 6) / 2
    if (definition.identText("bytesascii") == "true") return null
    val packing = ddtPackedField(writeItem, definition, endian) ?: return null
    if (packing != ddtPackedField(readItem, definition, endian) || packing.start < 3 ||
        packing.extract(List(3 + byteCount) { 0 }) == null) return null
    val fullWidth = packing.start == 3 && packing.offset == 0 && packing.bits == byteCount * 8
    if (!fullWidth && packing.little && packing.bits + packing.offset > 8) return null
    if (fields.size > 1) {
        val mask = packing.wireMask()
        for (other in fields.keys - field) {
            val data = definitions[other] as? JsonObject ?: return null
            val write = fields[other] as? JsonObject ?: return null
            val receive = read.fields[other] as? JsonObject ?: return null
            val adjacent = ddtPackedField(write, data, endian) ?: return null
            if (adjacent != ddtPackedField(receive, data, endian) || adjacent.start < 3 ||
                adjacent.extract(List(3 + byteCount) { 0 }) == null ||
                (adjacent.little && adjacent.bits + adjacent.offset > 8) ||
                adjacent.wireMask().any { (byte, bits) -> ((mask[byte] ?: 0) and bits) != 0 }) return null
        }
    }
    val bits = packing.bits
    val options = ddtOptions(definition).filter {
        it.code.signum() >= 0 && it.code.bitLength() <= bits &&
            it.label.lowercase(Locale.ROOT) !in setOf("not used", "predisposal", "reserved", "unused")
    }
    val decimal = ddtDecimalField(definition)
    if (options.isEmpty() && decimal == null) return null
    if (options.isNotEmpty() && (definition.identText("signed") == "true" || definition.identText("scaled") == "true")) return null
    if (!fullWidth && field != "User_1 setting(Brightness)" && (field == "Language_CF" || ddtToggle(options) == null)) return null
    val listedMode = field in setOf("MOTORWAY_FLASH_NB_CF", "AUTO_FOLDING_ACTIVATION_CF")
    if (listedMode && (!fullWidth || options.size < 2 || options.any { it.label !in quickModeLabels.values })) return null
    if (((body && !listedMode) || field.startsWith("DisplayableLanguage_") || field == "WelcomeSequenceInhibition_CF") &&
        ddtToggle(options) == null) return null
    return DdtConfiguration(field, label, read, byteCount, packing.little, options, decimal,
        packing.takeUnless { fullWidth }, node.identText("name"))
}

internal data class DdtConfigurationChange(val field: DdtConfiguration, val input: String)

internal fun approvedDdtDraft(configurations: List<DdtConfiguration>, request: DdtCustomization,
    changes: Map<DdtCustomizationField, String>): List<DdtConfigurationChange>? {
    val draft = changes.map { (field, input) ->
        if (field !in request.fields) return null
        val config = configurations.singleOrNull { it.field == field.name && it.writeRequest == request.name } ?: return null
        DdtConfigurationChange(config, input)
    }
    return runCatching { validateDdtChanges(draft); draft }.getOrNull()
}

internal fun validateDdtChanges(changes: List<DdtConfigurationChange>): DdtConfiguration {
    require(changes.isNotEmpty()) { "Selecione ao menos um campo" }
    val first = changes.first().field
    require(changes.map { it.field.field }.distinct().size == changes.size) { "Campo repetido" }
    val touched = mutableMapOf<Int, Int>()
    for ((field, input) in changes) {
        require(field.read == first.read && field.byteCount == first.byteCount &&
            field.writeRequest == first.writeRequest) { "Os campos devem pertencer à mesma requisição" }
        field.payload(input)
        if (changes.size > 1) {
            val position = requireNotNull(field.packing) { "O campo ocupa o registro inteiro" }
            for ((byte, mask) in position.wireMask()) {
                val occupied = touched[byte] ?: 0
                require((occupied and mask) == 0) { "Campos sobrepostos" }
                touched[byte] = occupied or mask
            }
        }
    }
    return first
}

internal data class DdtConfigurationResult(val before: String, val after: String, val changed: Boolean)

internal suspend fun executeDdtConfiguration(ecu: RenaultModule, expected: RenaultIdentity, config: DdtConfiguration,
    input: String, read: suspend (DdtCanTarget, DdtRead) -> String, audit: (String) -> Unit,
    write: suspend (String) -> Unit): DdtConfigurationResult =
    executeDdtChanges(ecu, expected, listOf(DdtConfigurationChange(config, input)), read, audit, write = write)

internal suspend fun executeDdtChanges(ecu: RenaultModule, expected: RenaultIdentity,
    changes: List<DdtConfigurationChange>, read: suspend (DdtCanTarget, DdtRead) -> String, audit: (String) -> Unit,
    saveOriginal: suspend (String) -> Unit = {}, write: suspend (String) -> Unit): DdtConfigurationResult {
    val config = validateDdtChanges(changes)
    require(changes.all { it.field in ecu.configurations }) { "Campo de configuração incompatível" }
    val identity = scanEcuWithSessions(EcuScanTarget(ecu.target, listOf(ecu.module)), read)
    check(identity.identity == expected && identity.matches.singleOrNull() == ecu.module) {
        "A identificação atual da ECU não corresponde ao módulo confirmado"
    }
    val original = read(ecu.target, config.read)
    val before = config.currentPayload(original)
    val desired = changes.fold(before) { current, change -> change.field.withValue(current, change.input) }
    val labels = changes.joinToString(", ") { it.field.label }
    audit("$labels · registro anterior 0x$before · registro solicitado 0x$desired")
    if (before == desired) return DdtConfigurationResult(before, before, false)
    saveOriginal(original)
    write(desired)
    audit("$labels · ECU confirmou a escrita · verificando por leitura")
    val after = config.currentPayload(read(ecu.target, config.read))
    audit("$labels · registro lido após gravação 0x$after")
    check(after == desired) { "A nova leitura retornou 0x$after. O valor solicitado era 0x$desired." }
    return DdtConfigurationResult(before, after, true)
}
