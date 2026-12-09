package br.redlogger

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

internal const val REN_RELEASES = "https://github.com/WillyanCesar/RENLogger/releases"
private const val RELEASE_API = "https://api.github.com/repos/WillyanCesar/RENLogger/releases/latest"

internal data class RenRelease(
    val version: String,
    val changelog: String,
    val pageUrl: String,
    val apkUrl: String?,
    val apkSha256: String? = null
)

private val versionPattern = Regex("[vV]?([0-9]+)\\.([0-9]+)\\.([0-9]+)(?:\\+[0-9A-Za-z.-]+)?")

private fun versionParts(value: String): List<Int>? {
    val match = versionPattern.matchEntire(value.trim()) ?: return null
    return match.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
}

internal fun parseRenRelease(payload: String, installedVersion: String): RenRelease? {
    val release = Json.parseToJsonElement(payload).jsonObject
    fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    if (release.string("draft") == "true" || release.string("prerelease") == "true") return null
    val tag = release.string("tag_name") ?: throw IOException("Versão ausente na resposta do GitHub")
    val available = versionParts(tag) ?: return null
    val installed = versionParts(installedVersion) ?: throw IOException("Versão instalada inválida")
    val firstDifference = installed.indices.firstOrNull { available[it] != installed[it] } ?: return null
    if (available[firstDifference] < installed[firstDifference]) return null

    fun downloadUrl(value: String?): String? {
        val uri = value?.let { runCatching { URI(it) }.getOrNull() } ?: return null
        val path = uri.rawPath ?: return null
        return value.takeIf {
            uri.scheme == "https" && uri.host.equals("github.com", true) &&
                uri.userInfo == null && uri.port == -1 && uri.rawQuery == null && uri.rawFragment == null &&
                path.startsWith("/WillyanCesar/RENLogger/releases/download/$tag/") &&
                path.substringAfterLast('/').endsWith(".apk", ignoreCase = true)
        }
    }

    val apk = (release["assets"] as? JsonArray).orEmpty().firstNotNullOfOrNull { element ->
        val asset = element as? JsonObject ?: return@firstNotNullOfOrNull null
        if (asset.string("state") != "uploaded") return@firstNotNullOfOrNull null
        val url = downloadUrl(asset.string("browser_download_url")) ?: return@firstNotNullOfOrNull null
        val digest = asset.string("digest")?.lowercase()?.takeIf { it.matches(Regex("sha256:[0-9a-f]{64}")) }
        url to digest?.removePrefix("sha256:")
    }
    return RenRelease(available.joinToString("."), release.string("body").orEmpty().trim(),
        "$REN_RELEASES/tag/$tag", apk?.first, apk?.second)
}

internal suspend fun findRenUpdate(installedVersion: String): RenRelease? = withContext(Dispatchers.IO) {
    val connection = URL(RELEASE_API).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        when (connection.responseCode) {
            HttpURLConnection.HTTP_NOT_FOUND -> null
            HttpURLConnection.HTTP_OK -> {
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val result = StringBuilder()
                    val buffer = CharArray(8192)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        if (result.length + count > 1_000_000) throw IOException("Resposta do GitHub acima do limite")
                        result.append(buffer, 0, count)
                    }
                    result.toString()
                }
                parseRenRelease(body, installedVersion)
            }
            else -> throw IOException("GitHub respondeu com HTTP ${connection.responseCode}")
        }
    } finally {
        connection.disconnect()
    }
}
