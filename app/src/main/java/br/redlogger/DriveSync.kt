package br.redlogger

import android.app.job.*
import android.content.*
import android.net.*
import android.security.keystore.*
import java.io.*
import java.net.*
import java.security.*
import java.time.*
import java.util.Base64
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*
import org.json.JSONObject

private const val JOB = 801
private const val KEY = "ren-drive-v1"
private val gate = Mutex()
internal val invitePattern = Regex("https://script[.]google[.]com/macros/s/[A-Za-z0-9_-]{20,200}/exec#[a-zA-Z0-9_-]{32,128}")

private fun key(): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    return store.getKey(KEY,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
        generateKey()
    }
}

internal class DriveStore(val context: Context) {
    val prefs = context.getSharedPreferences("drive-sync",0)
    val scheduler = context.getSystemService(JobScheduler::class.java)
    val configured get() = prefs.contains("invite")
    val options get() = prefs.getString("options","").orEmpty()
    val wifi get() = prefs.getBoolean("wifi",true)
    fun automatic() = if (configured && prefs.getBoolean("auto",false)) options else null
    fun connect(value: String) {
        require(invitePattern.matches(value))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val encrypted = cipher.iv + cipher.doFinal(value.toByteArray())
        prefs.edit().putString("invite",Base64.getEncoder().encodeToString(encrypted)).apply()
    }
    fun invite(): String {
        val data = Base64.getDecoder().decode(prefs.getString("invite","")!!)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data,0,12))
        return String(cipher.doFinal(data,12,data.size-12))
    }
    fun disconnect() {
        prefs.edit().clear().apply()
        scheduler.cancel(JOB)
        File(context.noBackupFilesDir,"outbox").listFiles()?.forEach { it.delete() }
    }
    fun pending() = prefs.all.keys.filter { it.startsWith("q:") }.map { it.drop(2) }
    fun status(id: String) = prefs.getString("s:$id",null) ?: "Somente local"
    fun enqueue(id: String, flags: String = options) {
        if (!configured || prefs.contains("q:$id")) return
        prefs.edit().remove("notice").putString("q:$id", "$flags:${java.util.UUID.randomUUID()}")
            .putString("s:$id","Na fila").apply()
        schedule()
    }
    fun schedule(force: Boolean = false) {
        try { scheduleJob(force) } catch (e: Exception) {
            prefs.edit().putString("notice","Fila pausada • " + transferReason(e)).apply()
        }
    }
    private fun scheduleJob(force: Boolean) {
        if (!configured || pending().isEmpty() || (!force && scheduler.getPendingJob(JOB) != null)) return
        val network = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (wifi) network.addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        val job = JobInfo.Builder(JOB,ComponentName(context,DriveJob::class.java))
            .setRequiredNetwork(network.build()).setPersisted(true)
            .setBackoffCriteria(30000,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build()
        if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS)
            prefs.edit().putString("notice","Fila pausada. Toque em sincronizar.").apply()
    }
}

private class TransferFailure(val reason: String): IOException(reason)
internal fun transferReason(e: Throwable): String = when(e) {
    is TransferFailure -> e.reason
    is SocketTimeoutException -> "Tempo esgotado aguardando resposta"
    is UnknownHostException, is ConnectException -> "Servidor inacessível. Confira a internet"
    is GeneralSecurityException -> "Convite indisponível. Reconecte a central"
    is SecurityException -> "Acesso recusado. Confira as permissões"
    is FileNotFoundException, is NoSuchElementException -> "Arquivo ou destino indisponível"
    is org.json.JSONException -> "Resposta ou metadados inválidos"
    is IOException -> if(e.message?.contains("ENOSPC")==true) "Espaço insuficiente" else "Erro de leitura ou gravação • "+e.javaClass.simpleName
    is IllegalArgumentException -> e.message?.takeIf { it.startsWith("Registro CSV") || it.startsWith("Campo CSV") || it.startsWith("Formato CSV") } ?: "Dados inválidos"
    else -> "Falha • "+e.javaClass.simpleName
}

internal fun receiverReason(code:String) = when(code) {
    "denied" -> "Convite recusado pela central"
    "busy" -> "Central ocupada"
    "invalid" -> "Central recusou o formato ou tamanho do pacote"
    "restart" -> "Envio expirou"
    "integrity" -> "A soma de verificação do ZIP divergiu"
    "retry" -> "Falha na central. Confira a pasta e as permissões do Drive"
    else -> "Erro na central"
}

private fun post(network: Network, invite: String, request: JSONObject): JSONObject {
    require(invitePattern.matches(invite))
    val body = request.put("token",invite.substringAfter('#')).toString().toByteArray()
    fun open(url: URL) = (network.openConnection(url) as HttpURLConnection).apply {
        connectTimeout = 20000
        readTimeout = 60000
        instanceFollowRedirects = false
    }
    var conn = open(URL(invite.substringBefore('#')))
    try {
        conn.doOutput = true
        conn.setRequestProperty("Content-Type","application/json")
        conn.outputStream.use { it.write(body) }
        if (conn.responseCode in listOf(302,303)) {
            val next = URL(conn.getHeaderField("Location"))
            check(next.protocol == "https" && next.host == "script.googleusercontent.com")
            conn.disconnect()
            conn = open(next)
        }
        if(conn.responseCode != 200) throw TransferFailure("Servidor HTTP "+conn.responseCode)
        val reply = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        if (reply.has("error")) throw TransferFailure(receiverReason(reply.optString("error")))
        return reply
    } finally { conn.disconnect() }
}

internal suspend fun verifyDrive(context: Context, invite: String) = withContext(Dispatchers.IO) {
    val net = checkNotNull(context.getSystemService(ConnectivityManager::class.java).activeNetwork)
    check(post(net,invite,JSONObject().put("ping",true)).getString("receiver") == "RENLogger-1")
}

internal fun File.sha256sum(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { stream ->
        val b = ByteArray(65536)
        while (true) {
            val n = stream.read(b)
            if (n < 0) break
            digest.update(b,0,n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

class DriveJob : JobService() {
    private var task: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val store = DriveStore(this)
        task = CoroutineScope(Dispatchers.Main).launch {
            val retry = withContext(Dispatchers.IO) {
                gate.withLock {
                    for (id in store.pending()) {
                        ensureActive()
                        val item = store.prefs.getString("q:$id",null) ?: continue
                        try {
                            store.prefs.edit().putString("s:$id","Preparando ZIP").apply()
                            upload(store,id,item,params.network ?: throw TransferFailure("Rede indisponível"))
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) {
                            if (store.prefs.getString("q:$id",null) != item) continue
                            val status = "Falha • " + transferReason(e) + " • nova tentativa automática"
                            store.prefs.edit().putString("s:$id",status).apply()
                        }
                    }
                    store.pending().isNotEmpty()
                }
            }
            jobFinished(params,retry || store.pending().isNotEmpty())
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        val store = DriveStore(this)
        store.pending().filter { store.status(it).startsWith("Enviando") || store.status(it) == "Preparando ZIP" }.forEach {
            store.prefs.edit().putString("s:$it","Aguardando rede").apply()
        }
        return true
    }
    private suspend fun upload(store: DriveStore, id: String, item: String, network: Network) {
        val prefs = store.prefs
        val invite = store.invite()
        fun active() = prefs.getString("q:$id",null) == item
        val dir = File(filesDir,"sessoes")
        val legacy = File(filesDir,"ultima-sessao.csv")
        val session = SessionArchive(dir,legacy).list().first { it.id == id }
        val csv = if (id == legacy.name) legacy else File(dir,id)
        val out = File(noBackupFilesDir,"outbox").apply { mkdirs() }
        val file = File(out,item.substringAfter(':')+".zip")
        if (!file.isFile) {
            val tmp = File(out,file.name+".part")
            createBundle(csv,tmp,item.substringBefore(':'),session.vehicleId,
                getSharedPreferences("ren-module-fault-history",0).all,File(filesDir,"ddt-backups"))
            if (!active()) { tmp.delete(); return }
            check(tmp.renameTo(file))
        }
        if(file.length() !in 1L..536870912L) throw TransferFailure("ZIP vazio ou maior que 512 MiB")
        val hash = file.sha256sum()
        val size = file.length()
        val date = session.updatedAt.atZone(ZoneId.of("America/Sao_Paulo")).toLocalDate().toString()
        val name = File(csv.path+".json").takeIf { it.exists() }?.let { runCatching { JSONObject(it.readText()).optString("veiculo") }.getOrNull() }
        val vehicle = (name ?: "Veiculo").replace(Regex("[^A-Za-z0-9 _-]"),"_").take(48) + "-" + (session.vehicleId?.take(8) ?: "antigo")
        val request = JSONObject().put("hash",hash).put("size",size).put("date",date)
            .put("vehicle",vehicle).put("session",id.removeSuffix(".csv").takeLast(36))
        var offset = 0L
        RandomAccessFile(file,"r").use { reader ->
            while (active()) {
                currentCoroutineContext().ensureActive()
                prefs.edit().putString("s:$id","Enviando ${offset*100/size}%").apply()
                reader.seek(offset)
                val bytes = ByteArray(minOf(1048576L,size-offset).toInt())
                reader.readFully(bytes)
                val reply = post(network,invite,request.put("offset",offset)
                    .put("data",Base64.getEncoder().encodeToString(bytes)))
                currentCoroutineContext().ensureActive()
                if (!active()) return
                if (reply.has("file")) {
                    if(reply.optString("hash") != hash) throw TransferFailure(receiverReason("integrity"))
                    val remote = reply.getString("file")
                    require(remote.matches(Regex("[A-Za-z0-9_-]{10,150}")))
                    check(prefs.edit().remove("q:$id").putString("s:$id","Enviado")
                        .putString("link:$id","https://drive.google.com/file/d/$remote/view")
                        .putLong("last",System.currentTimeMillis()).commit())
                    file.delete()
                    return
                }
                val next = reply.getLong("next")
                if(next !in 1 until size || next <= offset) throw TransferFailure("Central não confirmou o bloco enviado")
                offset = next
            }
        }
    }
}
