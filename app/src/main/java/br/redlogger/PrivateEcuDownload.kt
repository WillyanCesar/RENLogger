package br.redlogger

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.OutputStream
import java.net.URI
import java.net.URLEncoder
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.net.ssl.HttpsURLConnection

internal fun validCatalogPassword(password: String, clock: Clock = Clock.systemUTC()): Boolean =
    password == "@" + LocalDate.now(clock.withZone(ZoneId.of("America/Sao_Paulo")))
        .format(DateTimeFormatter.BASIC_ISO_DATE)

private const val driveCatalogUrl = "https://drive.usercontent.google.com/download?id=1er_WNt8Yhc6NXd2WoNvERyv3Jpyo7QJF&export=download&confirm=t"
private const val driveCatalogSize = 390985381L
private const val driveCatalogSha256 = "6b1ef86751ace0e7231f5c1b77279e12aa8bc93a27fdcd6c69a85699aa7a4c91"

internal suspend fun downloadEcuCatalog(password: String, output: OutputStream) {
    require(validCatalogPassword(password)) { "Senha inválida" }
    fun connect(url: String, cookie: String? = null) = (URI(url).toURL().openConnection() as HttpsURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        cookie?.let { setRequestProperty("Cookie", it) }
    }
    var connection = connect(driveCatalogUrl)
    val context = currentCoroutineContext()
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    try {
        if (connection.responseCode == 200 && connection.contentType?.startsWith("text/html", true) == true) {
            val cookie = connection.headerFields.entries.firstOrNull { it.key.equals("Set-Cookie", true) }
                ?.value?.joinToString("; ") { it.substringBefore(';') }
            val page = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val chars = CharArray(256 * 1024)
                var total = 0
                while (total < chars.size) {
                    val count = reader.read(chars, total, chars.size - total)
                    if (count < 0) break
                    total += count
                }
                String(chars, 0, total)
            }
            val confirmation = driveConfirmationUrl(page) ?: error("O Google Drive não disponibilizou o ZIP. Verifique o compartilhamento ou importe o arquivo manualmente.")
            connection.disconnect()
            connection = connect(confirmation, cookie)
        }
        check(connection.responseCode == 200 && connection.contentType?.startsWith("text/html", true) != true) {
            "O Google Drive não disponibilizou o ZIP para download. Tente novamente ou importe o arquivo manualmente."
        }
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        connection.inputStream.use { input ->
            while (true) {
                context.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                check(total <= driveCatalogSize) { "Tamanho da base divergente" }
                digest.update(buffer, 0, count)
                output.write(buffer, 0, count)
            }
        }
        check(total == driveCatalogSize) { "Download incompleto ou tamanho da base divergente" }
        check(digest.digest().joinToString("") { "%02x".format(it) } == driveCatalogSha256) {
            "A integridade da base baixada falhou"
        }
    } finally { connection.disconnect() }
}

internal fun driveConfirmationUrl(page: String, expectedId: String = "1er_WNt8Yhc6NXd2WoNvERyv3Jpyo7QJF"): String? {
    val form = Regex("<form\\b[^>]*action=['\"]https://drive\\.usercontent\\.google\\.com/download['\"][^>]*>(.*?)</form>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(page) ?: return null
    val attributes = Regex("([a-z]+)\\s*=\\s*(['\"])(.*?)\\2", RegexOption.IGNORE_CASE)
    val fields = Regex("<input\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(form.groupValues[1]).mapNotNull { input ->
        val attrs = attributes.findAll(input.value).associate { it.groupValues[1].lowercase() to it.groupValues[3] }
        val name = attrs["name"] ?: return@mapNotNull null
        val value = attrs["value"] ?: return@mapNotNull null
        if (!attrs["type"].equals("hidden", true) || name !in setOf("id", "export", "confirm", "uuid", "at")) null
        else name to value.replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"")
    }.toMap()
    if (fields["id"] != expectedId || fields["confirm"].isNullOrBlank()) return null
    return "https://drive.usercontent.google.com/download?" + fields.entries.joinToString("&") {
        "${it.key}=${URLEncoder.encode(it.value, Charsets.UTF_8.name())}"
    }
}
