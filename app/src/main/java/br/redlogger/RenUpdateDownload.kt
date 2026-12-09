package br.redlogger

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

class RenUpdateFileProvider : FileProvider()

private const val MAX_APK_BYTES = 100L * 1024 * 1024

internal fun allowedRenAssetRedirect(url: URI): Boolean =
    url.scheme.equals("https", true) && url.userInfo == null && url.port == -1 &&
        url.host?.lowercase() in setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com")

internal suspend fun downloadRenApk(
    context: Context,
    release: RenRelease,
    progress: (Int?) -> Unit
): File = withContext(Dispatchers.IO) {
    val firstUrl = release.apkUrl ?: throw IOException("Esta versão ainda não possui APK.")
    val folder = File(context.cacheDir, "ren-updates")
    check(folder.isDirectory || folder.mkdirs()) { "Não foi possível preparar o download." }
    val target = File(folder, "RENLogger-${release.version}.apk")
    if (target.isFile) {
        val digestValid = release.apkSha256?.let { apkDigest(target) == it } ?: true
        if (digestValid && runCatching { validateUpdate(context, release, target) }.isSuccess) {
            return@withContext target
        }
        target.delete()
    }

    val partial = File.createTempFile("ren-update-", ".tmp", context.cacheDir)
    try {
        val connection = connectRenAsset(URI(firstUrl))
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val length = connection.contentLengthLong
            if (length == 0L || length > MAX_APK_BYTES) throw IOException("Tamanho do APK inválido.")
            var received = 0L
            var lastPercent: Int? = null
            connection.inputStream.use { input ->
                partial.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val size = input.read(buffer)
                        if (size == -1) break
                        received += size
                        if (received > MAX_APK_BYTES || (length >= 0 && received > length)) {
                            throw IOException("Tamanho do APK inválido.")
                        }
                        output.write(buffer, 0, size)
                        digest.update(buffer, 0, size)
                        val percent = if (length > 0) (received * 100 / length).toInt() else null
                        if (percent != lastPercent) {
                            lastPercent = percent
                            withContext(Dispatchers.Main) { progress(percent) }
                        }
                    }
                }
            }
            if (received == 0L || (length >= 0 && received != length)) throw IOException("Download incompleto.")
        } finally {
            connection.disconnect()
        }
        release.apkSha256?.let { expected ->
            require(digest.digest().asHex() == expected) { "A integridade do APK não foi confirmada." }
        }
        // PackageManager accepts an archive file with an APK suffix.
        val inspection = File(context.cacheDir, partial.nameWithoutExtension + ".apk")
        Files.move(partial.toPath(), inspection.toPath())
        try {
            validateUpdate(context, release, inspection)
            coroutineContext.ensureActive()
            Files.move(inspection.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
            target
        } finally {
            inspection.delete()
        }
    } finally {
        partial.delete()
    }
}

private fun connectRenAsset(firstUrl: URI): HttpURLConnection {
    var url = firstUrl
    repeat(5) {
        val connection = url.toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.instanceFollowRedirects = false
        try {
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> return connection
                301, 302, 303, 307, 308 -> {
                    val next = connection.getHeaderField("Location")?.let(url::resolve)
                        ?: throw IOException("Redirecionamento sem destino.")
                    if (!allowedRenAssetRedirect(next)) throw IOException("Servidor de download não autorizado.")
                    url = next
                }
                else -> throw IOException("Falha no download (HTTP $code).")
            }
        } catch (failure: Exception) {
            connection.disconnect()
            throw failure
        }
        connection.disconnect()
    }
    throw IOException("Redirecionamentos demais no download.")
}

@Suppress("DEPRECATION")
private fun validateUpdate(context: Context, release: RenRelease, file: File) {
    val packages = context.packageManager
    val flags = PackageManager.GET_SIGNING_CERTIFICATES
    val installed = packages.getPackageInfo(context.packageName, flags)
    val incoming = packages.getPackageArchiveInfo(file.absolutePath, flags)
        ?: error("O arquivo recebido não é um APK válido.")
    require(incoming.packageName == installed.packageName &&
        incoming.longVersionCode > installed.longVersionCode &&
        incoming.versionName == release.version) { "O APK recebido não corresponde à atualização esperada." }
    val installedSigners = installed.signingInfo?.apkContentsSigners?.toSet().orEmpty()
    val incomingSigners = incoming.signingInfo?.apkContentsSigners?.toSet().orEmpty()
    require(installedSigners.isNotEmpty() && incomingSigners == installedSigners) {
        "A assinatura do APK é diferente da assinatura do app instalado."
    }
}

private fun ByteArray.asHex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }

private fun apkDigest(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val size = input.read(buffer)
            if (size == -1) break
            digest.update(buffer, 0, size)
        }
    }
    return digest.digest().asHex()
}

internal fun openRenInstaller(context: Context, file: File): Boolean {
    if (!context.packageManager.canRequestPackageInstalls()) {
        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")))
        return false
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
    val installer = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(installer)
    return true
}
