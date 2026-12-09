package br.redlogger

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun UpdateFlow(
    content: @Composable (installedVersion: String, checking: Boolean, checkNow: () -> Unit) -> Unit
) {
    val context = LocalContext.current
    val installedVersion = remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<RenRelease?>(null) }
    var checkedAutomatically by rememberSaveable { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var showPopup by remember { mutableStateOf(false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }

    fun check(manual: Boolean) {
        if (checking) return
        checking = true
        scope.launch {
            try {
                release = findRenUpdate(installedVersion)
                if (release != null) {
                    if (manual) showDetails = true else if (!showDetails) showPopup = true
                } else if (manual) {
                    notice = "Nenhuma versão mais recente foi publicada."
                }
                checkedAutomatically = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (manual) notice = "Não foi possível verificar agora. Confira sua conexão e tente novamente."
                checkedAutomatically = true
            } finally {
                checking = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!checkedAutomatically || showDetails) check(manual = false)
    }
    content(installedVersion, checking) { check(manual = true) }

    val available = release
    if (showPopup && available != null) {
        AlertDialog(
            onDismissRequest = { showPopup = false },
            title = { Text("Nova versão disponível") },
            text = { Text("O REN LOGGER ${available.version} já está disponível.") },
            confirmButton = {
                Button(onClick = { showPopup = false; showDetails = true }) { Text("Ver novidades") }
            },
            dismissButton = { TextButton(onClick = { showPopup = false }) { Text("Agora não") } }
        )
    }
    if (showDetails && available != null) {
        UpdateDetails(available, installedVersion, close = { showDetails = false }) { url ->
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: ActivityNotFoundException) {
                notice = "Abra a página de versões do REN LOGGER em um navegador."
            }
        }
    }
    notice?.let { message ->
        AlertDialog(
            onDismissRequest = { notice = null },
            title = { Text("Atualizações") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { notice = null }) { Text("OK") } }
        )
    }
}

@Composable
private fun UpdateDetails(
    release: RenRelease,
    installedVersion: String,
    close: () -> Unit,
    open: (String) -> Unit
) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.widthIn(max = 900.dp).fillMaxSize()
                    .padding(LoggerSpace.medium),
                verticalArrangement = Arrangement.spacedBy(LoggerSpace.medium)
            ) {
                TextButton(onClick = close) { Text("Voltar") }
                Text("REN LOGGER ${release.version}", style = MaterialTheme.typography.headlineLarge)
                Text("Versão instalada $installedVersion", color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider()
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)
                ) {
                    Text("O que mudou", style = MaterialTheme.typography.titleLarge)
                    Text(release.changelog.ifBlank { "Esta versão foi publicada sem notas." })
                }
                val apk = release.apkUrl
                Button(
                    onClick = { open(apk ?: release.pageUrl) },
                    modifier = Modifier.align(Alignment.End)
                ) { Text(if (apk == null) "Ver no GitHub" else "Baixar APK") }
            }
        }
    }
}
