package br.redlogger

import android.content.Context
import kotlinx.serialization.json.*
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal class RequestTiming {
    private var active = false
    private var reconnect = 0
    @Synchronized fun interrupted(attempt: Int) { reconnect = attempt }
    private val times = mutableMapOf<String, LongArray>()
    @Synchronized fun start() { times.clear(); active = true; reconnect = 0 }
    @Synchronized fun sample(command: String, duration: Long, result: String) {
        if (!active) return
        val key = command.replace(" ", "").uppercase().take(if (command.startsWith("22")) 6 else 4)
        if (!key.matches(Regex("(01|21|22)[0-9A-F]{2,4}"))) return
        val row = times.getOrPut(key) { LongArray(5) }
        row[0]++
        row[1] += duration
        when (result) {
            "timeout" -> row[2]++
            "sem resposta" -> row[3]++
            "erro" -> row[4]++
        }
    }
    @Synchronized fun finish(): JsonObject {
        active = false
        return buildJsonObject {
            if (reconnect > 0) put("tentativa_reconexao_ao_encerrar", reconnect)
            times.forEach { (pid, t) -> putJsonObject(pid) {
                put("leituras", t[0]); put("media_ms", t[1].toDouble()/t[0])
                put("timeouts", t[2]); put("sem_resposta", t[3]); put("erros", t[4])
            } }
        }
    }
}

internal fun saveSessionContext(context: Context, csv: File, vehicle: VehicleProfile, state: LoggerState, times: JsonObject) {
    val data = buildJsonObject {
        put("veiculo", vehicle.name)
        put("protocolo", state.protocol.name)
        put("versao", context.packageManager.getPackageInfo(context.packageName, 0).versionName)
        put("tempos", times)
        if(state.engineEnabled) {
            put("perfil_motor",engineModes[state.engineMode])
            putJsonArray("comandos_motor") { engineSelection(state.engineMode,state.engineCustom).forEach { add(it) } }
        }
        val base = File(context.filesDir,"ecu-catalog.zip")
        if (base.isFile) {
            put("base_ddt_sha256",context.getSharedPreferences("drive-catalog",0).let { prefs ->
                val key = "${base.lastModified()}-${base.length()}"
                prefs.getString(key,null) ?: base.sha256sum().also {
                    prefs.edit().clear().putString(key,it).apply()
                }
            })
        }
        put("falhas", state.faults)
        putJsonArray("ecus") {
            state.scans.forEach { scan -> addJsonObject {
                put("tx", scan.target.target.tx)
                put("rx", scan.target.target.rx)
                put("resultado", scan.message)
                putJsonArray("definicoes") { scan.matches.forEach { add(it.filename) } }
            } }
        }
    }
    File(csv.path + ".json").writeText(data.toString())
}

internal fun createBundle(csv: File, zip: File, options: String, vehicleId: String?,
    history: Map<String, *> = emptyMap<String,String>(), backups: File? = null) {
    val info = File(csv.path + ".json").takeIf { it.isFile }?.let {
        try { Json.parseToJsonElement(it.readText()).jsonObject } catch (_: IllegalArgumentException) { null }
    } ?: JsonObject(emptyMap())
    val review = csv.bufferedReader().use(::readSessionReview)
    val fields = linkedSetOf<List<String>>()
    val counts = mutableMapOf<String,Long>()
    ZipOutputStream(zip.outputStream().buffered()).use { out ->
        fun entry(name: String) = out.putNextEntry(ZipEntry(name).apply { time = 0 })
        fun write(name: String, value: Any) {
            entry(name)
            out.write(value.toString().toByteArray())
            out.closeEntry()
        }
        entry("dados.csv")
        val writer = out.bufferedWriter()
        csv.bufferedReader().use { reader ->
            var header = true
            while (true) {
                val row = readCsvRecord(reader) ?: break
                require(row.size in 10..11)
                if (!header) {
                    fields.add(listOf(row[2], row[3], row[5]))
                    counts[row[6]] = (counts[row[6]] ?: 0L) + 1
                }
                writer.write((if (header || 'r' in options) row else row.take(9) + "" + row.drop(10))
                    .joinToString(",") { csvField(it) } + "\r\n")
                header = false
            }
        }
        writer.flush()
        out.closeEntry()
        if ('r' in options) {
            entry("comunicacao.log")
            csv.bufferedReader().use { reader ->
                readCsvRecord(reader)
                while (true) {
                    val row = readCsvRecord(reader) ?: break
                    writer.write(listOf(row[0],row[2],row[3],row[9]).joinToString("\t")+"\n")
                }
            }
            writer.flush()
            out.closeEntry()
        }
        write("sessao.json", buildJsonObject {
            put("arquivo", csv.name); put("fim_ms", csv.lastModified())
            put("amostras", review.count); put("duracao_ms", review.durationMs)
            listOf("versao","protocolo","tempos","base_ddt_sha256","perfil_motor","comandos_motor").forEach { key -> info[key]?.let { put(key,it) } }
        })
        write("veiculo.json", buildJsonObject {
            put("id", vehicleId); info["veiculo"]?.let { put("nome", it) }
        })
        write("parametros.json", buildJsonArray {
            fields.forEach { (source,pid,unit) -> addJsonObject {
                put("origem",source); put("pid",pid); put("unidade",unit)
            } }
        })
        val stats = buildJsonObject {
            put("qualidade", JsonObject(counts.mapValues { JsonPrimitive(it.value) }))
            put("ddt", JsonObject(review.ddtCounts.mapValues { JsonPrimitive(it.value) }))
            review.statistics.forEach { (pid,s) -> putJsonObject(hex(pid)) {
                put("min",s.minimum); put("max",s.maximum); put("media",s.average)
                put("validas",s.valid); put("invalidas",s.invalid)
                if (review.durationMs > 0) put("hz",1000.0 * (s.valid+s.invalid)/review.durationMs)
            } }
        }
        write("estatisticas.json",stats)
        writeEngineReport(csv, out, review,info,options)
        if ('d' in options) {
            write("ecus.json",info["ecus"] ?: JsonArray(emptyList()))
            write("dtcs.json",info["falhas"] ?: JsonNull)
        }
        if (vehicleId != null && 'o' in options) write("oficina.json", buildJsonObject {
            for ((key, v) in history) {
                val id = runCatching { Json.parseToJsonElement(key).jsonArray.first().jsonPrimitive.content }.getOrNull()
                if (id == vehicleId && v is String) put(key,Json.parseToJsonElement(v))
            }
        })
        if (vehicleId != null && 'b' in options) {
            backups?.walkTopDown()?.filter { it.isFile && it.extension == "json" }?.forEach { file ->
                val raw = file.readText()
                if (runCatching { parseModuleBackup(raw).identity.vehicleId }.getOrNull() == vehicleId)
                    write("backups/${file.name}",raw)
            }
        }
    }
}

internal fun exportBundle(csv: File, zip: File, vehicleId: String?): Boolean {
    try {
        createBundle(csv,zip,"rd",vehicleId)
        return true
    } catch (e: Exception) {
        if (e is java.io.IOException || e is SecurityException) throw e
        ZipOutputStream(zip.outputStream().buffered()).use { out ->
            out.putNextEntry(ZipEntry("dados.csv"))
            csv.inputStream().use { it.copyTo(out) }
            out.closeEntry()
            out.putNextEntry(ZipEntry("aviso.txt"))
            out.write(("Relatório indisponível. CSV original preservado. "+transferReason(e)).toByteArray())
            out.closeEntry()
        }
        return false
    }
}
