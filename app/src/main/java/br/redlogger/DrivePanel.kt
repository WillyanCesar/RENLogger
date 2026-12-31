package br.redlogger

import android.content.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
internal fun rememberDrive(): DriveStore {
    val app = LocalContext.current.applicationContext
    var revision by remember { mutableIntStateOf(0) }
    val store = remember(revision) { DriveStore(app) }
    DisposableEffect(app) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _,_ -> revision++ }
        store.prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { store.prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return store
}

@Composable
private fun Choice(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(value,change)
    }
}

@Composable
internal fun DrivePanel(store: DriveStore, sessions: List<SavedSession>) {
    var open by remember { mutableStateOf(false) }
    var bulk by remember { mutableStateOf(false) }
    val prefs = store.prefs
    val pending = store.pending()
    val unsent = sessions.filter { it.id !in pending && !prefs.contains("link:"+it.id) }
    Panel("Google Drive · Central") {
        if (store.configured) {
            Text("${pending.size} na fila · ${if (store.wifi) "Somente Wi-Fi" else "Qualquer rede"}")
            val states = pending.map { store.status(it) }
            states.firstOrNull { it.startsWith("Enviando") || it == "Preparando ZIP" }?.let { Text(it) }
            states.filter { it.startsWith("Falha") }.groupingBy { it }.eachCount().forEach { (reason,count) ->
                Text("$count × $reason", color=MaterialTheme.colorScheme.error)
            }
            val last = prefs.getLong("last",0)
            if (last > 0) Text("Último envio · " + DateFormat.getDateTimeInstance().format(Date(last)))
            prefs.getString("notice",null)?.let { Text(it) }
            if (pending.isNotEmpty()) TextButton({store.schedule(true)}) { Text("Sincronizar agora") }
            if (unsent.isNotEmpty()) TextButton({bulk=true}) { Text("Enviar sessões desta lista (${unsent.size})") }
        } else Text("Somente neste aparelho. Conecte com o convite do responsável pela análise.")
        OutlinedButton({open=true}) { Text(if (store.configured) "Configurar envios" else "Conectar à central") }
    }
    if (bulk) AlertDialog(onDismissRequest={bulk=false},title={Text("Enviar ${unsent.size} sessões?")},
        text={Text(contentSummary(store.options))}, confirmButton={TextButton({
            unsent.forEach { store.enqueue(it.id) }; bulk=false
        }) { Text("Enviar") }}, dismissButton={TextButton({bulk=false}) { Text("Cancelar") }})
    if (open) {
        var invite by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        var auto by remember { mutableStateOf(store.automatic()!=null) }
        var wifi by remember { mutableStateOf(store.wifi) }
        var flags by remember { mutableStateOf(store.options) }
        AlertDialog(onDismissRequest={open=false},title={Text("Drive centralizado")},
            text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text("O responsável pela central recebe o ZIP com o nome do veículo e suas leituras. A cópia local permanece. Use apenas convites de confiança.")
                if (!store.configured) OutlinedTextField(invite,{invite=it.trim()},label={Text("Convite da central")},
                    singleLine=true,visualTransformation=PasswordVisualTransformation(),enabled=!busy)
                Choice("Enviar novas gravações automaticamente",auto){auto=it}
                Choice("Somente Wi-Fi",wifi){wifi=it}
                extras.forEach { (code,label) ->
                    Choice(label,code in flags){flags=if(it) flags+code else flags.replace(code.toString(),"")}
                }
                Text("Histórico e backups abrangem todo o veículo e podem conter o VIN. As escolhas valem para novos envios. Desconectar cancela a fila.")
                if (store.configured) TextButton({store.disconnect();open=false}){Text("Desconectar e cancelar fila")}
                if (error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
            }},
            confirmButton={TextButton(enabled=!busy && (store.configured || invitePattern.matches(invite)),onClick={
                busy=true
                scope.launch {
                    try {
                        if (!store.configured) {
                            verifyDrive(store.context,invite)
                            store.connect(invite)
                        }
                        prefs.edit().putBoolean("auto",auto).putBoolean("wifi",wifi).putString("options",flags).apply()
                        store.schedule(true)
                        open=false
                    } catch (e: Exception) { error=transferReason(e) }
                    finally { busy=false }
                }
            }) { Text(if(busy) "Verificando…" else "Aceitar e salvar") }},
            dismissButton={TextButton({open=false}){Text("Cancelar")}})
    }
}

private val extras = mapOf('d' to "ECUs e falhas",'o' to "Histórico de módulos e oficina",
    'b' to "Backups de configuração com VIN",'r' to "Respostas brutas dos sensores")
private fun contentSummary(flags:String) = "A central receberá veículo, leituras e estatísticas" +
    extras.filterKeys { it in flags }.values.joinToString("",transform={" · $it"})

@Composable
internal fun DriveSession(store: DriveStore, session: SavedSession) {
    val id = session.id
    var confirm by remember(id) { mutableStateOf(false) }
    val context = LocalContext.current
    Panel("Drive · "+store.status(id)) {
        if (id in store.pending()) {
            Text(store.status(id))
            if (store.status(id).startsWith("Falha")) TextButton({store.schedule(true)}) { Text("Tentar novamente") }
        }
        if (store.configured && id !in store.pending()) TextButton({confirm=true}) {
            Text(if (store.prefs.contains("link:$id")) "Verificar ou reenviar" else "Enviar para análise")
        }
        store.prefs.getString("link:$id",null)?.let { url ->
            Text("Link privado. O destinatário precisa de acesso.")
            TextButton({context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("RENLogger",url))}) { Text("Copiar link") }
            TextButton({context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type="text/plain"; putExtra(Intent.EXTRA_TEXT,url)
            },"Compartilhar link"))}) { Text("Compartilhar link") }
        }
    }
    if (confirm) AlertDialog(onDismissRequest={confirm=false}, title={Text("Enviar para análise?")},
        text={Text(contentSummary(store.options))},confirmButton={TextButton({store.enqueue(id);confirm=false}){Text("Enviar")}},
        dismissButton={TextButton({confirm=false}){Text("Cancelar")}})
}
