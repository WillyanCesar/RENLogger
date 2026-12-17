package br.redlogger

import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import kotlinx.serialization.json.*

internal data class ModuleBackupIdentity(
    val vehicleId: String,
    val definition: String,
    val sha256: String,
    val target: DdtCanTarget,
    val ecu: RenaultIdentity
)

internal data class ModuleBackup(
    val identity: ModuleBackupIdentity,
    val created: Instant,
    val requested: Int,
    val responses: Map<String, String>,
    val vin: String? = null
)

internal fun definitionDigest(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { hex(it.toInt() and 0xFF) }

internal fun InputStream.readBackupText(): String {
    val data = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        require(data.size() + count <= 2 * 1024 * 1024) { "Arquivo acima do limite de 2 MB" }
        data.write(buffer, 0, count)
    }
    return data.toByteArray().toString(Charsets.UTF_8)
}

internal fun validBackupVin(value: String) = value.matches(Regex("[A-HJ-NPR-Z0-9]{17}"))

private fun ModuleBackup.document(version: Int) = buildJsonObject {
    put("format", "renlogger-ddt-backup")
    put("version", version)
    if (version >= 2 && vin != null) put("vin", vin)
    put("created", created.toString())
    put("requested", requested)
    put("vehicle", identity.vehicleId)
    put("definition", identity.definition)
    put("sha256", identity.sha256)
    put("tx", identity.target.tx)
    put("rx", identity.target.rx)
    put("ecu", buildJsonObject {
        put("diagnostic", identity.ecu.diagnosticVersion)
        put("supplier", identity.ecu.supplier)
        put("software", identity.ecu.software)
        put("version", identity.ecu.version)
    })
    put("responses", JsonObject(responses.toSortedMap().mapValues { JsonPrimitive(it.value) }))
}

internal fun ModuleBackup.encode(): String {
    val document = document(2)
    return JsonObject(document + ("integrity" to JsonPrimitive(definitionDigest(document.toString())))).toString()
}

internal fun parseModuleBackup(input: String): ModuleBackup {
    val json = Json.parseToJsonElement(input).jsonObject
    val version = json["version"]?.jsonPrimitive?.intOrNull
    require(json.identText("format") == "renlogger-ddt-backup" && version in 1..2) {
        "Formato de backup incompatível"
    }
    fun JsonObject.required(key: String) = requireNotNull(identText(key)) { "Campo ausente no backup ($key)" }
    val raw = json.getValue("responses").jsonObject
    val requested = json.getValue("requested").jsonPrimitive.int
    require(raw.isNotEmpty() && requested in raw.size..100) { "Contagem de respostas inválida" }
    val responses = raw.mapValues { (_, value) -> value.jsonPrimitive.content }
    require(responses.all { (command, response) ->
        parseDdtDump("$command:$response") == mapOf(command to response)
    }) { "O backup contém comandos ou respostas inválidos" }
    val ecu = json.getValue("ecu").jsonObject
    val sha = json.required("sha256")
    require(sha.matches(Regex("[0-9A-F]{64}"))) { "Identificação da definição inválida" }
    val backup = ModuleBackup(
        ModuleBackupIdentity(json.required("vehicle"), json.required("definition"), sha,
            DdtCanTarget(json.required("tx"), json.required("rx")),
            RenaultIdentity(ecu.getValue("diagnostic").jsonPrimitive.int, ecu.required("supplier"),
                ecu.required("software"), ecu.required("version"))),
        Instant.parse(json.required("created")), requested, responses, json.identText("vin")
    )
    if (version == 2) {
        require(backup.vin == null || validBackupVin(backup.vin)) { "VIN inválido no backup" }
        require(json.identText("integrity") == definitionDigest(backup.document(2).toString())) {
            "A verificação de integridade do backup falhou"
        }
    }
    return backup
}

internal data class BackupReadingChange(val label: String, val before: String?, val after: String?)

internal fun reviewBackups(reader: DdtReader, base: ModuleBackup, next: ModuleBackup? = null): List<BackupReadingChange> {
    require(next == null || base.identity == next.identity) { "Os backups pertencem a veículos ou ECUs diferentes" }
    val commands = (base.responses.keys + next?.responses?.keys.orEmpty()).sorted()
    val byCommand = reader.reads.groupBy(DdtRead::requestHex)
    return commands.flatMap { command ->
        val before = base.responses[command]
        val after = next?.responses?.get(command)
        if (next != null && before == after) return@flatMap emptyList()
        val changes = byCommand[command].orEmpty().flatMap { read ->
            fun decode(raw: String?) = raw?.takeIf { it.length >= read.minimum * 2 }
                ?.let { reader.decode(read, it).associateBy(DdtReading::name) }.orEmpty()
            val first = decode(before)
            val second = decode(after)
            (first.keys + second.keys).mapNotNull { name ->
                fun value(fields: Map<String, DdtReading>) = fields[name]?.let { reading ->
                    reading.value?.let { "$it ${reading.unit}".trimEnd() }
                }
                val old = value(first)
                val new = value(second)
                if ((old == null && new == null) || (next != null && old == new)) null
                else BackupReadingChange("$command · $name", old, new)
            }
        }.distinct()
        changes.ifEmpty { listOf(BackupReadingChange("$command · Resposta bruta", before, after)) }
    }
}

internal class AutomaticModuleBackups(private val directory: java.io.File) {
    private fun moduleKey(vehicleId: String, definition: String, digest: String) =
        definitionDigest(JsonArray(listOf(vehicleId, definition, digest).map(::JsonPrimitive)).toString())

    fun save(backup: ModuleBackup) {
        val identity = backup.identity
        val folder = directory.resolve(moduleKey(identity.vehicleId, identity.definition, identity.sha256))
        check(folder.isDirectory || folder.mkdirs()) { "Não foi possível criar a pasta de backups" }
        val filename = "${backup.created.toEpochMilli()}-${java.util.UUID.randomUUID()}.json"
        val destination = android.util.AtomicFile(folder.resolve(filename))
        val output = destination.startWrite()
        try {
            output.write(backup.encode().toByteArray(Charsets.UTF_8))
            destination.finishWrite(output)
        } catch (failure: Exception) {
            destination.failWrite(output)
            throw failure
        }
    }

    fun latest(vehicleId: String, definition: String, digest: String): ModuleBackup? {
        val folder = directory.resolve(moduleKey(vehicleId, definition, digest))
        val file = folder.listFiles()?.filter { it.isFile && it.extension == "json" }
            ?.maxByOrNull { it.name } ?: return null
        return parseModuleBackup(file.inputStream().use { it.readBackupText() }).also {
            require(it.identity.vehicleId == vehicleId && it.identity.definition == definition &&
                it.identity.sha256 == digest) { "O backup automático pertence a outro módulo" }
        }
    }
}