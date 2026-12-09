package br.redlogger

import kotlinx.serialization.json.*
import java.io.File
import java.security.MessageDigest

internal data class DdtEntry(
    val name: String,
    val summary: String,
    val ecu: String? = null,
    val protocol: String? = null,
    val tx: String? = null,
    val rx: String? = null,
    val address: String? = null,
    val screens: List<String> = emptyList(),
    val storageKey: String? = null
)

internal fun inspectDdt(filename: String, content: String): DdtEntry {
    val root = Json.parseToJsonElement(content).jsonObject
    fun count(key: String) = when (val value = root[key]) {
        is JsonObject -> value.size
        is JsonArray -> value.size
        else -> 0
    }
    val screens = root["screens"] as? JsonObject
    if (screens != null) {
        return DdtEntry(filename, "${screens.size} telas � ${count("categories")} categorias",
            screens = screens.keys.sorted())
    }
    val name = (root["ecuname"] as? JsonPrimitive)?.contentOrNull
    val obd = root["obd"] as? JsonObject
    require(!name.isNullOrBlank() && obd != null &&
        (root["requests"] is JsonArray || root["requests"] is JsonObject)) {
        "Estrutura DDT n�o reconhecida"
    }
    fun field(key: String) = (obd[key] as? JsonPrimitive)?.contentOrNull
    return DdtEntry(filename, "${count("autoidents")} identifica��es � ${count("data")} par�metros � " +
        "${count("requests")} requisi��es � ${count("devices")} dispositivos",
        name, field("protocol"), field("send_id"), field("recv_id"), field("funcaddr"))
}

internal class DdtLibrary(private val directory: File) {
    fun list(): List<DdtEntry> = directory.listFiles().orEmpty()
        .filter { it.extension == "json" && it.isFile }
        .mapNotNull { file -> runCatching {
            val record = Json.parseToJsonElement(file.readText()).jsonObject
            inspectDdt(record.getValue("name").jsonPrimitive.content,
                record.getValue("definition").jsonPrimitive.content).copy(storageKey = file.nameWithoutExtension)
        }.getOrNull() }
        .sortedBy { it.name }

    fun reader(key: String): DdtReader = DdtReader(load(key))

    fun workspace(layoutKey: String, definitionKey: String?): DdtWorkspace =
        DdtWorkspace(parseDdtLayout(load(layoutKey)), definitionKey?.let(::reader))

    private fun load(key: String): JsonObject {
        require(key.matches(Regex("[0-9A-F]{64}"))) { "Identificador DDT inv�lido" }
        val stored = Json.parseToJsonElement(File(directory, "$key.json").readText()).jsonObject
        return Json.parseToJsonElement(stored.getValue("definition").jsonPrimitive.content).jsonObject
    }

    fun save(name: String, content: String) {
        inspectDdt(name, content)
        check(directory.isDirectory || directory.mkdirs()) { "Pasta DDT indispon�vel" }
        val hash = MessageDigest.getInstance("SHA-256").digest(content.toByteArray()).joinToString("") {
            hex(it.toInt() and 0xff)
        }
        val destination = File(directory, "$hash.json")
        if (destination.isFile) return
        val staging = File.createTempFile("import-", ".tmp", directory)
        try {
            staging.writeText(buildJsonObject {
                put("name", name)
                put("definition", content)
            }.toString())
            java.nio.file.Files.move(staging.toPath(), destination.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } finally {
            staging.delete()
        }
    }
}
