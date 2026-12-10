package br.redlogger

import android.app.Application
import android.bluetooth.BluetoothDevice
import android.net.Uri
import android.os.SystemClock
import android.content.Intent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import java.io.File

internal data class LoggerState(
    val status: String = "Desconectado",
    val loadingLocal: Boolean = true,
    val running: Boolean = false,
    val source: String = "",
    val samples: List<Sample> = emptyList(),
    val faults: String = "",
    val definitions: List<DdtEntry> = emptyList(),
    val message: String = "",
    val recording: Boolean = false,
    val sessions: List<SavedSession> = emptyList(),
    val review: SessionReview? = null,
    val reviewing: String? = null,
    val freeze: FreezeFrame? = null,
    val freezeStatus: String = "",
    val recordingStartedAt: Long? = null,
    val phase: String = "",
    val scans: List<EcuScanResult> = emptyList(),
    val watches: List<Watch> = emptyList(),
    val live: Map<String, LiveValue> = emptyMap(),
    val markerQueued: Boolean = false
)

internal class LoggerModel(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(LoggerState())
    val state = mutable.asStateFlow()
    private val archive = SessionArchive(File(app.filesDir, "sessoes"), File(app.filesDir, "ultima-sessao.csv"))
    private val catalog = DdtLibrary(File(app.filesDir, "ddt"))
    private val catalogLock = kotlinx.coroutines.sync.Mutex()
    private var freezeRequested = false
    private data class DdtJob(val target: DdtCanTarget, val request: DdtRead, val result: CompletableDeferred<String>)
    private var ddtJob: DdtJob? = null
    private val staging = File(app.filesDir, "sessao-em-andamento.csv")
    private var job: Job? = null
    private var faultsRequested = false
    private var marker: String? = null
    private var rows = 0

    init {
        scope.launch {
            try {
                val sessions = withContext(Dispatchers.IO) { archive.list() }
                mutable.update { it.copy(sessions = sessions) }
                publishCatalog()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                report(failure)
            } finally {
                mutable.update { it.copy(loadingLocal = false) }
            }
        }
    }

    fun start(device: BluetoothDevice?) {
        if (job != null) return
        val source = if (device == null) "Simulação" else "Bluetooth SPP · CAN 11 bits / 500 kbit/s"
        faultsRequested = false
        freezeRequested = false
        marker = null
        mutable.update {
            it.copy(status = "Conectando", running = true, source = source, samples = emptyList(),
                faults = "", freeze = null, freezeStatus = "", message = "", phase = "", markerQueued = false)
        }
        job = scope.launch(start = CoroutineStart.LAZY) {
            var status = "Desconectado"
            try {
                val link = if (device == null) Simulator() else ClassicLink(device)
                link.use {
                    if (it is ClassicLink) it.connect()
                    mutable.update { current -> current.copy(status = "Inicializando scanner") }
                    val obd = Obd(it)
                    val adapter = obd.setup()
                    mutable.update { current -> current.copy(status = "Verificando comunicação") }
                    val supported = obd.discover()
                    val profile = signals.filter { signal -> signal.pid in supported }
                    check(profile.isNotEmpty()) { "O módulo não anunciou PIDs deste perfil" }
                    val start = SystemClock.elapsedRealtime()
                    mutable.update { current -> current.copy(status = "Monitorando · $adapter") }
                    var cursor = 0
                    while (isActive) {
                        for (signal in profile) {
                            val sample = obd.sample(signal) { SystemClock.elapsedRealtime() - start }
                            mutable.update { current ->
                                current.copy(samples = (current.samples + sample).takeLast(540))
                            }
                            val event = marker
                            marker = null
                            if (event != null) mutable.update { current -> current.copy(markerQueued = false) }
                            append(sample, source, event)
                            if (faultsRequested) {
                                faultsRequested = false
                                val result = runCatching { obd.faults() }
                                val error = result.exceptionOrNull()
                                if (error is CancellationException) throw error
                                mutable.update { current ->
                                    current.copy(faults = result.fold(
                                        { (codes, raw) ->
                                            (codes.joinToString().ifBlank { "Nenhum DTC confirmado" }) + "\n" + raw.trim()
                                        }, { it.message ?: "Falha de leitura" }))
                                }
                            }
                            if (freezeRequested) {
                                freezeRequested = false
                                val result = runCatching { readFreezeFrame(it) }
                                val error = result.exceptionOrNull()
                                if (error is CancellationException) throw error
                                mutable.update { current -> current.copy(
                                    freeze = result.getOrNull(),
                                    freezeStatus = error?.message.orEmpty()
                                ) }
                            }
                            if (ddtJob != null) runDdtJob(it)
                            else {
                                val groups = watchGroups(state.value.watches)
                                if (groups.isNotEmpty()) {
                                    cursor %= groups.size
                                    val group = groups[cursor++]
                                    val recordingAt = state.value.recordingStartedAt
                                    val values = pollGroup(group) { address, request -> readDdtResponse(it, address, request) }
                                    val elapsed = SystemClock.elapsedRealtime() - start
                                    val current = state.value
                                    val active = group.filter { watch -> current.watches.any { w -> w === watch } }
                                    mutable.update { old -> old.copy(live = old.live + active.associate { watch ->
                                        watch.id to values.getValue(watch.id)
                                    }) }
                                    if (recordingAt != null && recordingAt == current.recordingStartedAt && active.isNotEmpty()) {
                                        writeRows(active.map { watch -> values.getValue(watch.id).csv(watch, elapsed, current.phase) })
                                    }
                                }
                            }
                            delay(40)
                        }
                    }
                }
            } catch (timeout: TimeoutCancellationException) {
                status = "Tempo limite do adaptador"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.message ?: "Falha na sessão"
            } finally {
                ddtJob?.result?.completeExceptionally(IllegalStateException("Sessão encerrada"))
                ddtJob = null
                finishRecording()
                clearRenault()
                job = null
                mutable.update { it.copy(status = status, running = false, markerQueued = false, freezeStatus = "") }
            }
        }
        job?.start()
    }

    suspend fun readDdt(target: DdtCanTarget, request: DdtRead): String = withContext(Dispatchers.Main.immediate) {
        val current = state.value
        check(current.status.startsWith("Monitorando") && current.source != "Simulação") {
            "Conecte o adaptador Bluetooth para consultar a ECU"
        }
        check(ddtJob == null && !current.recording) { "Encerre a gravação ou aguarde a consulta em andamento" }
        val query = DdtJob(target, request, CompletableDeferred())
        ddtJob = query
        try {
            query.result.await()
        } finally {
            query.result.cancel()
        }
    }

    private suspend fun runDdtJob(link: ElmLink) {
        val query = ddtJob ?: return
        if (!query.result.isActive) {
            ddtJob = null
            return
        }
        val response = try {
            readDdtResponse(link, query.target, query.request)
        } catch (failure: Exception) {
            ddtJob = null
            if (failure is CancellationException || failure is DdtTransportFailure || failure is java.io.IOException) {
                throw failure.also { query.result.completeExceptionally(it) }
            }
            query.result.completeExceptionally(failure)
            return
        }
        ddtJob = null
        query.result.complete(response)
    }


    fun clearRenault() {
        mutable.update { it.copy(scans = emptyList(), watches = emptyList(), live = emptyMap()) }
    }

    fun acceptScan(result: EcuScanResult) {
        mutable.update { old ->
            val target = result.target.target
            val retained = old.watches.filter { it.ecu.target != target || it.ecu.module in result.matches }
            old.copy(scans = old.scans.filterNot { it.target.target == target } + result,
                watches = retained, live = old.live.filterKeys { id -> retained.any { it.id == id } })
        }
    }

    fun toggleWatch(watch: Watch) {
        val old = state.value
        if (old.recording || old.scans.none { it.target.target == watch.ecu.target && watch.ecu.module in it.matches }) return
        val next = if (old.watches.any { it.id == watch.id }) old.watches.filterNot { it.id == watch.id }
            else old.watches + watch
        mutable.update { it.copy(watches = next, live = it.live - watch.id) }
    }

    fun disconnect() { job?.cancel() }
    fun readFaults() { faultsRequested = true }

    fun requestFreezeFrame() {
        if (!state.value.running) return
        freezeRequested = true
        mutable.update { it.copy(freezeStatus = "Consultando quadro congelado", freeze = null) }
    }

    fun markPhase(phase: String) {
        if (!state.value.recording || marker != null) return
        marker = phase
        mutable.update { it.copy(phase = phase, markerQueued = true) }
    }

    private var recordingVehicle: VehicleProfile? = null

    fun startRecording(vehicle: VehicleProfile) {
        if (!state.value.status.startsWith("Monitorando") || state.value.recording || ddtJob != null) return
        runCatching {
            staging.writeText("utc,elapsed_ms,source,pid,value,unit,quality,phase,event,raw\r\n")
            rows = 0
            recordingVehicle = vehicle
            mutable.update { it.copy(recording = true, recordingStartedAt = SystemClock.elapsedRealtime(), phase = "", message = "") }
            if (state.value.source != "Simulação") {
                app.startForegroundService(Intent(app, RecordingService::class.java))
            }
        }.onFailure { recordingServiceFailed(it) }
    }

    fun recordingServiceFailed(error: Throwable) {
        finishRecording()
        report(error)
    }

    fun finishRecording() {
        if (!state.value.recording) return
        marker = null
        runCatching {
            if (rows > 0) archive.commit(staging, checkNotNull(recordingVehicle).id) else staging.delete()
        }.onFailure { report(it) }
        recordingVehicle = null
        mutable.update { it.copy(recording = false, markerQueued = false, recordingStartedAt = null, sessions = archive.list()) }
        if (state.value.source != "Simulação") app.stopService(Intent(app, RecordingService::class.java))
    }

    private suspend fun append(sample: Sample, source: String, event: String?) {
        if (!state.value.recording) return
        val row = listOf(sample.utc.toString(), sample.elapsedMs.toString(), source, hex(sample.signal.pid),
            sample.value?.toString().orEmpty(), sample.signal.definition.unit, sample.quality,
            state.value.phase, event.orEmpty(), sample.raw).joinToString(",") { csvField(it) }
        // Serialização com as ações de iniciar/finalizar, sem manter descritor aberto.
        writeRows(listOf(row))
    }

    private fun writeRows(batch: List<String>) {
        runCatching { staging.appendText(batch.joinToString("") { it + "\r\n" }); rows += batch.size }.onFailure {
            finishRecording()
            report(it)
        }
    }

    suspend fun openDdt(key: String): DdtReader =
        catalogLock.withLock { withContext(Dispatchers.IO) { catalog.reader(key) } }

    suspend fun playback(session: SavedSession, position: Long): PlaybackWindow =
        withContext(Dispatchers.IO) { archive.playback(session.id, position) }

    suspend fun openDdtLayout(layoutKey: String, definitionKey: String?): DdtWorkspace =
        catalogLock.withLock { withContext(Dispatchers.IO) { catalog.workspace(layoutKey, definitionKey) } }

    fun findSavedSession(id: String): SavedSession? =
        state.value.sessions.firstOrNull { it.id == id } ?: archive.list().firstOrNull { it.id == id }

    fun review(session: SavedSession) {
        mutable.update { it.copy(reviewing = session.id, review = null, message = "") }
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { archive.review(session.id) } }
                .onSuccess { reading ->
                    mutable.update { if (it.reviewing == session.id) it.copy(review = reading) else it }
                }
                .onFailure { if (it is CancellationException) throw it else {
                    mutable.update { current -> if (current.reviewing == session.id) {
                        current.copy(reviewing = null, message = it.message ?: "Falha ao ler sessão")
                    } else current }
                } }
        }
    }

    fun export(uri: Uri, session: SavedSession, zipped: Boolean) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    requireNotNull(app.contentResolver.openOutputStream(uri, "wt"))
                        .use { archive.write(session.id, it, zipped) }
                }
                mutable.update { it.copy(message = "Sessão exportada") }
            }.onFailure { if (it is CancellationException) throw it else report(it) }
        }
    }

    fun importDefinitions(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val results = catalogLock.withLock { withContext(Dispatchers.IO) {
                val resolver = app.contentResolver
                uris.map { uri ->
                    val name = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                        null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Definição"
                    runCatching {
                        val bytes = requireNotNull(resolver.openInputStream(uri)).use { stream ->
                            val output = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            while (true) {
                                val read = stream.read(buffer)
                                if (read < 0) break
                                require(output.size() + read <= 16 * 1024 * 1024) { "Limite de 16 MiB excedido" }
                                output.write(buffer, 0, read)
                            }
                            output.toByteArray().decodeToString(throwOnInvalidSequence = true)
                        }
                        catalog.save(name, bytes.removePrefix("\uFEFF"))
                        null
                    }.getOrElse { DdtEntry(name, "Falha de importação · ${it.message}") }
                }
            }
            }
            publishCatalog(results.filterNotNull())
        }
    }

    private suspend fun publishCatalog(errors: List<DdtEntry> = emptyList()) {
        val entries = catalogLock.withLock { withContext(Dispatchers.IO) { catalog.list() } }
        mutable.update { it.copy(definitions = entries + errors) }
    }

    private fun report(error: Throwable) {
        mutable.update { it.copy(message = error.message ?: "Falha de armazenamento") }
    }
}


