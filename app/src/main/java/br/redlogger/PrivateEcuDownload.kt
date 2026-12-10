package br.redlogger

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*
import java.io.OutputStream
import java.net.URI
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.net.ssl.HttpsURLConnection

internal const val privateEcuRepository = "WillyanCesar/RENLogger-ECU-Private"
private const val api = "https://api.github.com/repos/$privateEcuRepository/releases"
private const val archiveName = "ecu_catalogo_organizado.zip"

internal fun validCatalogPassword(password: String, clock: Clock = Clock.systemUTC()): Boolean =
    password == "@" + LocalDate.now(clock.withZone(ZoneId.of("America/Sao_Paulo")))
        .format(DateTimeFormatter.BASIC_ISO_DATE)

internal suspend fun downloadPrivateEcu(token: String, password: String, output: OutputStream) {
    require(validCatalogPassword(password)) { "Senha diária inválida" }
    require(token.startsWith("github_pat_") && token.none(Char::isWhitespace)) { "Informe um token GitHub de acesso refinado" }
    fun connection(uri: URI, bearer: String?, mime: String): HttpsURLConnection =
        (uri.toURL().openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Accept", mime)
            bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
        }
    val metadata = connection(URI("$api/tags/catalogo-v1"), token, "application/vnd.github+json")
    val asset = try {
        check(metadata.responseCode == 200) { "Catálogo privado indisponível. Confira o token e a permissão Contents de leitura no repositório." }
        val release = metadata.inputStream.bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
        release["assets"]?.jsonArray?.map { it.jsonObject }?.singleOrNull { it["name"]?.jsonPrimitive?.content == archiveName }
            ?: error("Arquivo do catálogo ausente na release privada")
    } finally { metadata.disconnect() }
    val assetId = asset["id"]?.jsonPrimitive?.longOrNull ?: error("Identificador de arquivo inválido")
    val size = asset["size"]?.jsonPrimitive?.longOrNull ?: error("Tamanho do catálogo ausente")
    require(size in 1..1_073_741_824L) { "Tamanho do catálogo inválido" }
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    val context = currentCoroutineContext()
    var download = connection(URI("$api/assets/$assetId"), token, "application/octet-stream")
    try {
        if (download.responseCode == 302) {
            val redirect = URI(download.getHeaderField("Location") ?: error("Destino de download ausente"))
            require(redirect.scheme == "https" && redirect.host == "release-assets.githubusercontent.com" && redirect.userInfo == null) {
                "Destino de download inesperado"
            }
            download.disconnect()
            download = connection(redirect, null, "application/octet-stream")
        }
        check(download.responseCode == 200) { "Falha no download da base privada" }
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        download.inputStream.use { input ->
            while (true) {
                context.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                check(total <= size) { "O arquivo excede o tamanho anunciado" }
                digest.update(buffer, 0, count)
                output.write(buffer, 0, count)
            }
        }
        check(total == size) { "Download incompleto" }
        val expected = asset["digest"]?.jsonPrimitive?.contentOrNull
        val actual = "sha256:" + digest.digest().joinToString("") { "%02x".format(it) }
        check(expected == null || expected.equals(actual, ignoreCase = true)) { "A integridade do catálogo falhou" }
    } finally { download.disconnect() }
}
