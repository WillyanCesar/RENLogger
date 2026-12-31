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
    val engineEnabled:Boolean=false,
    val engineMode:Int=0,
    val engineCustom:Set<String> = emptySet(),
    val engineData:Map<String,List<EnginePoint>> = emptyMap(),
    val counters:Map<String,CounterTrack> = emptyMap(),
    val engineEvents:List<String> = emptyList(),
    val canCapture: CanCapture? = null,
    val status: String = "Desconectado",
    val loadingLocal: Boolean = true,
    val running: Boolean = false,
    val source: String = "",
    val samples: List<Sample> = emptyList(),
    val faults: String = "",
    val definitions: List<DdtEntry> = emptyList(),
    val message: String = "",
    val exportId: String? = null, val exportStatus: String = "", val exporting: Boolean = false,
    val recording: Boolean = false,
    val sessions: List<SavedSession> = emptyList(),
    val review: SessionReview? = null,
    val reviewing: String? = null,
    val freeze: FreezeFrame? = null,
    val freezeStatus: String = "",
    val oxygenStatus: String = "",
    val oxygenHz: Double? = null,
    val renaultCompatible: Boolean = false,
    val protocol: ElmProtocol = ElmProtocol.CAN_11_500,
    val linkStats: ElmSessionStats = ElmSessionStats(),
    val vin: String = "",
    val vinReading: Boolean = false,
    val recordingStartedAt: Long? = null,
    val phase: String = "",
    val scans: List<EcuScanResult> = emptyList(),
    val watches: List<Watch> = emptyList(),
    val live: Map<String, LiveValue> = emptyMap(),
    val markerQueued: Boolean = false
)

internal class LoggerModel(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val enginePrefs=app.getSharedPreferences("engine-acquisition",0)
    private val mutable = MutableStateFlow(LoggerState(
        engineMode=enginePrefs.getInt("mode",0).coerceIn(engineModes.indices),
        engineCustom=enginePrefs.getStringSet("commands",emptySet()).orEmpty().toSet()))
    val state = mutable.asStateFlow()
    private val archive = SessionArchive(File(app.filesDir, "sessoes"), File(app.filesDir, "ultima-sessao.csv"))
    private val automaticBackups = AutomaticModuleBackups(File(app.filesDir, "ddt-backups"))
    private val catalog = DdtLibrary(File(app.filesDir, "ddt"))
    private val catalogLock = kotlinx.coroutines.sync.Mutex()
    private var freezeRequested = false
    private data class DdtJob<T>(val execute: suspend (ElmLink, () -> Unit) -> T, val result: CompletableDeferred<T>)
    private var ddtJob: DdtJob<*>? = null
    private val timing = RequestTiming()
    private val staging = File(app.filesDir, "sessao-em-andamento.csv")
    private var job: Job? = null
    private var connectionIdentity: Any? = null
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

    fun start(device: BluetoothDevice?, protocol: ElmProtocol = ElmProtocol.CAN_11_500) {
        if (device == null) start("Simulação", true, ElmProtocol.CAN_11_500) { Simulator() }
        else start("Bluetooth SPP · ${protocol.label}", false, protocol) { ClassicLink(device) }
    }

    fun startWifi(host: String, port: Int, protocol: ElmProtocol) {
        start("Wi-Fi/TCP · ${protocol.label}", false, protocol) { TcpElmLink(host, port) }
    }

    fun monitorBluetooth(device: BluetoothDevice, protocol: ElmProtocol, filter: String) {
        startCanMonitor(protocol, filter) { ClassicLink(device) }
    }

    fun monitorWifi(host: String, port: Int, protocol: ElmProtocol, filter: String) {
        startCanMonitor(protocol, filter) { TcpElmLink(host, port) }
    }

    private fun startCanMonitor(protocol: ElmProtocol, filter: String, linkFactory: () -> ElmMonitorLink) {
        if (job != null || protocol.canIdLength == 0 ||
            (filter.isNotEmpty() && !validCanMonitorId(filter, protocol.canIdLength))) return
        val started = java.time.Instant.now()
        val frames = mutableListOf<CanFrame>()
        var dropped = 0
        var accepting = true
        var outcome = "Captura interrompida"
        var endReason: String? = null
        fun snapshot(status: String) = synchronized(frames) {
            CanCapture(started, protocol, frames.toList(), dropped, status)
        }
        mutable.update { it.copy(running = true, renaultCompatible = false, status = "Preparando monitor CAN",
            source = "Monitor CAN · ${protocol.label}", linkStats = ElmSessionStats(),
            canCapture = snapshot("Preparando captura")) }
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                linkFactory().use { link ->
                    link.connect()
                    link.exchange("ATZ")
                    val commands = listOf("ATE0", "ATL0", "ATS0", "ATH1", "ATD1", "ATCAF0", "ATCSM1", "ATSP${protocol.mode}")
                    for (command in commands + if (filter.isEmpty()) emptyList() else listOf("ATCRA$filter")) {
                        check(elmReply(command, link.exchange(command)).trim().equals("OK", true)) {
                            "O adaptador recusou $command"
                        }
                    }
                    val start = SystemClock.elapsedRealtime()
                    mutable.update { it.copy(status = "Capturando CAN em modo silencioso", canCapture = snapshot("Capturando")) }
                    val ticker = launch {
                        while (isActive) {
                            delay(250)
                            val current = snapshot("Capturando")
                            mutable.update { it.copy(canCapture = current) }
                        }
                    }
                    try {
                        val completed = withTimeoutOrNull(20_000) {
                            link.monitor { line ->
                                synchronized(frames) {
                                    val signal = line.trim().uppercase(java.util.Locale.ROOT)
                                    when (signal) {
                                        "ATMA" -> true
                                        "BUFFER FULL", "BUFFERFULL" -> {
                                            endReason = "Buffer do adaptador cheio · a captura pode ter perdas"
                                            false
                                        }
                                        "STOPPED", "CAN ERROR", "CANERROR", "BUS ERROR", "BUSERROR", "?" -> {
                                            endReason = "Adaptador encerrou a captura ($signal)"
                                            false
                                        }
                                        else -> {
                                            if (!accepting) return@synchronized false
                                            val frame = parseCanMonitorFrame(line, protocol.canIdLength, SystemClock.elapsedRealtime() - start)
                                            if (frame == null) dropped++
                                            else if (filter.isEmpty() || frame.id == filter) frames.add(frame)
                                            if (frames.size >= 20_000) {
                                                endReason = "Limite de 20.000 quadros atingido"
                                                false
                                            } else true
                                        }
                                    }
                                }
                            }
                            true
                        }
                        outcome = synchronized(frames) {
                            endReason ?: if (completed == true) "Captura encerrada pelo adaptador" else "Captura de 20 s concluída"
                        }
                    } finally {
                        ticker.cancel()
                    }
                }
            } catch (_: TimeoutCancellationException) {
                outcome = "Tempo limite ao iniciar o monitor CAN"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                outcome = failure.message ?: "Falha no monitor CAN"
            } finally {
                val finalCapture = synchronized(frames) {
                    accepting = false
                    snapshot(outcome)
                }
                job = null
                mutable.update { it.copy(running = false, status = "Desconectado", canCapture = finalCapture) }
            }
        }
        job?.start()
    }

    private fun start(source: String, simulated: Boolean, protocol: ElmProtocol, linkFactory: () -> ElmLink) {
        if (job != null) return
        val renaultCompatible = !simulated && protocol.canIdLength > 0
        val autoOxygen = renaultCompatible && protocol == ElmProtocol.CAN_11_500
        val profiles = VehicleProfiles(app.getSharedPreferences("ren-vehicle-profiles", 0))
        val sandero = autoOxygen && profiles.selected(profiles.load()).usesSanderoOxygenProfile()
        faultsRequested = false
        freezeRequested = false
        marker = null
        mutable.update {
            it.copy(status = "Conectando", running = true, source = source, samples = emptyList(),
                faults = "", freeze = null, freezeStatus = "", oxygenHz = null,
                engineEnabled=sandero,engineData=emptyMap(),counters=emptyMap(),engineEvents=emptyList(),
                renaultCompatible = renaultCompatible, protocol = protocol, vin = "", vinReading = false,
                linkStats = ElmSessionStats(),
                oxygenStatus = if (simulated || autoOxygen) "" else "Selecione as sondas compatíveis em Parâmetros e falhas.",
                message = "", phase = "", markerQueued = false)
        }
        job = scope.launch(start = CoroutineStart.LAZY) {
            var status = "Desconectado"
            var measured: MeasuredElmLink? = null
            var resumeScans = emptyList<EcuScanResult>()
            var resumeWatches = emptyList<Watch>()
            val start = SystemClock.elapsedRealtime()
            try {
                withElmRecovery(reconnect = !simulated, onRetry = { attempt, failure ->
                    connectionIdentity = null
                    measured?.publishFinal()
                    measured = null
                    val wasRecording = state.value.recording
                    if (wasRecording) timing.interrupted(attempt)
                    val detail = if (failure is TimeoutCancellationException) "Tempo limite do adaptador"
                        else failure.message ?: "Conexão interrompida"
                    mutable.update { it.copy(status = "Reconectando · tentativa $attempt de 2",
                        oxygenHz = null, vin = "", vinReading = false, freeze = null, freezeStatus = "", faults = "",
                        message = if (wasRecording) "$detail. A gravação foi encerrada." else detail) }
                    ddtJob?.result?.completeExceptionally(IllegalStateException("Conexão interrompida", failure))
                    ddtJob = null
                    faultsRequested = false
                    freezeRequested = false
                    marker = null
                    finishRecording()
                    val snapshot = state.value
                    if (snapshot.watches.isNotEmpty()) {
                        resumeWatches = snapshot.watches
                        resumeScans = snapshot.scans.filter { scan ->
                            snapshot.watches.any { it.ecu.target == scan.target.target } &&
                                scan.identity != null && scan.matches.size == 1
                        }
                    }
                    clearRenault()
                }) {
                    val link = linkFactory()
                    link.use { transport ->
                        if (transport is ClassicLink) transport.connect()
                        if (transport is TcpElmLink) transport.connect()
                        val it = MeasuredElmLink(transport, SystemClock::elapsedRealtime) { stats ->
                            mutable.update { current -> current.copy(linkStats = stats) }
                        }
                        it.observe = timing::sample
                        measured = it
                        connectionIdentity = Any()
                        mutable.update { current -> current.copy(status = "Inicializando scanner") }
                        val obd = Obd(it, protocol)
                        val adapter = obd.setup()
                        mutable.update { current -> current.copy(status = "Verificando comunicação") }
                        val oxygen = when {
                            sandero -> sanderoOxygenWatches().also {
                                mutable.update { state ->
                                    state.copy(oxygenStatus = "Sandero 1.0 SCe · Renault DDT · pré 222449 · pós 22244A")
                                }
                            }
                            autoOxygen -> identifyOxygen(it)
                            else -> emptyMap()
                        }
                        val supported = try {
                            obd.discover()
                        } catch (failure: IllegalStateException) {
                            if (failure is CancellationException || !renaultCompatible) throw failure
                            emptySet()
                        }
                        val profile = signals.filter { signal ->
                            signal.pid in supported && (simulated || signal.pid !in 0x14..0x15)
                        }
                        check(profile.isNotEmpty() || renaultCompatible) { "Nenhum parâmetro compatível encontrado" }
                        val oxygenGroups = watchGroups(oxygen.values.toList())
                        val oxygenSignals = oxygen.entries.associate { (signal, watch) -> watch.id to signal }
                        val oxygenRetry = ElmReadBackoff<String>()
                        val obdRetry = ElmReadBackoff<Int>()
                        val ddtRetry = ElmReadBackoff<String>()
                        var previousOxygenCycle: Long? = null
                        val detected = obd.detectedProtocol()
                        val adapterLabel = buildString {
                            append(adapter)
                            if (detected != null) append(" · $detected")
                            if (profile.isEmpty()) append(" · OBD-II indisponível, use ECUs")
                        }
                        if (resumeWatches.isNotEmpty()) {
                            val confirmed = resumeScans.mapNotNull { previous ->
                                val result = scanEcuWithSessions(previous.target) { address, request ->
                                    readDdtResponse(it, address, request, restore = protocol)
                                }
                                result.takeIf { it.identity == previous.identity && it.matches == previous.matches }
                            }
                            val restored = resumeWatches.filter { watch ->
                                confirmed.any { it.target.target == watch.ecu.target && it.matches.single() == watch.ecu.module }
                            }
                            mutable.update { current -> current.copy(scans = confirmed, watches = restored,
                                message = current.message + " Leituras DDT retomadas: ${restored.size}/${resumeWatches.size}.") }
                            resumeScans = emptyList()
                            resumeWatches = emptyList()
                        }
                        mutable.update { current -> current.copy(status = "Monitorando · $adapterLabel") }
                        var cursor = 0
                        val scheduler = EngineScheduler()
                        var manualDue = 0L
                        while (isActive) {
                            if (ddtJob != null) runDdtJob(it)
                            val selected = if (sandero) engineSelection(state.value.engineMode,state.value.engineCustom)
                                .filterTo(linkedSetOf()) { id -> !id.startsWith("01") || id.drop(2).toInt(16) in supported }
                                else emptySet()
                            if (sandero) scheduler.next(SystemClock.elapsedRealtime(),selected)?.let { id ->
                                pollEngine(it,obd,id,start,scheduler,source)
                            }
                            val dueOxygen = if(sandero) emptyList() else oxygenGroups.filter { group ->
                                oxygenRetry.isDue(group.first().read.requestHex, SystemClock.elapsedRealtime())
                            }
                            if (dueOxygen.isNotEmpty()) {
                                val now = SystemClock.elapsedRealtime()
                                previousOxygenCycle?.let { previous ->
                                    mutable.update { current -> current.copy(oxygenHz = 1000.0 / (now - previous).coerceAtLeast(1)) }
                                }
                                previousOxygenCycle = now
                                for (group in dueOxygen) {
                                    val readings = pollGroup(group) { address, request ->
                                        readDdtResponse(it, address, request, defaultAddressConfigured = true)
                                    }
                                    oxygenRetry.received(group.first().read.requestHex,
                                        readings.values.any { it.oxygenVolts() != null }, SystemClock.elapsedRealtime())
                                    for (watch in group) {
                                        val reading = readings.getValue(watch.id)
                                        val value = reading.oxygenVolts()
                                        saveSample(Sample(oxygenSignals.getValue(watch.id), reading.utc,
                                            SystemClock.elapsedRealtime() - start, value,
                                            if (value == null && reading.quality == "ok") "valor inválido" else reading.quality,
                                            reading.raw), "Renault ${watch.source} ${watch.read.requestHex}")
                                    }
                                }
                            }
                            for (signal in (if(sandero) emptyList() else profile).ifEmpty { listOf(null) }) {
                                if (signal != null && obdRetry.isDue(signal.pid, SystemClock.elapsedRealtime())) {
                                    val sample = obd.sample(signal) { SystemClock.elapsedRealtime() - start }
                                    obdRetry.received(signal.pid, sample.value != null, SystemClock.elapsedRealtime())
                                    saveSample(sample, source)
                                }
                                if (state.value.vinReading) {
                                    val result = obd.vehicleVin() ?: "VIN indisponível nesta resposta"
                                    mutable.update { it.copy(vin = result, vinReading = false) }
                                }
                                if (faultsRequested) {
                                    faultsRequested = false
                                    val result = runCatching { obd.faults() }
                                    val error = result.exceptionOrNull()
                                    error?.rethrowElmConnectionFailure()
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
                                    error?.rethrowElmConnectionFailure()
                                    mutable.update { current -> current.copy(
                                        freeze = result.getOrNull(),
                                        freezeStatus = error?.message.orEmpty()
                                    ) }
                                }
                                if (ddtJob != null) runDdtJob(it)
                                else if (!sandero || SystemClock.elapsedRealtime() >= manualDue) {
                                    val groups = watchGroups(state.value.watches.filter {
                                        !(it.ecu.target == injectionCanTarget && it.read.requestHex in selected) &&
                                            ddtRetry.isDue(it.id, SystemClock.elapsedRealtime())
                                    })
                                    if (groups.isNotEmpty()) {
                                        manualDue = SystemClock.elapsedRealtime()+300
                                        cursor %= groups.size
                                        val group = groups[cursor++]
                                        val recordingAt = state.value.recordingStartedAt
                                        val values = pollGroup(group) { address, request ->
                                            readDdtResponse(it, address, request, restore = protocol)
                                        }
                                        val elapsed = SystemClock.elapsedRealtime() - start
                                        val current = state.value
                                        for (watch in group) {
                                            val value = values.getValue(watch.id)
                                            ddtRetry.received(watch.id, value.quality == "ok", SystemClock.elapsedRealtime())
                                        }
                                        val active = group.filter { watch -> current.watches.any { w -> w === watch } }
                                        mutable.update { old -> old.copy(live = old.live + active.associate { watch ->
                                            watch.id to values.getValue(watch.id)
                                        }) }
                                        if (recordingAt != null && recordingAt == current.recordingStartedAt && active.isNotEmpty()) {
                                            writeRows(active.map { watch -> values.getValue(watch.id).csv(watch, elapsed, current.phase)+"," })
                                        }
                                    }
                                }
                                delay(if(sandero) 5L else 40L)
                            }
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
                connectionIdentity = null
                measured?.publishFinal()
                ddtJob?.result?.completeExceptionally(IllegalStateException("Sessão encerrada"))
                ddtJob = null
                finishRecording()
                clearRenault()
                job = null
                mutable.update { it.copy(status = status, running = false, markerQueued = false, freezeStatus = "", vinReading = false) }
            }
        }
        job?.start()
    }

    suspend fun identifyModule(target: EcuScanTarget) = withContext(Dispatchers.Main.immediate) {
        val current = state.value
        check(current.renaultCompatible && current.status.startsWith("Monitorando")) {
            "Conecte o adaptador em CAN antes de identificar o módulo"
        }
        require(target.target.tx.length == current.protocol.canIdLength)
        val session = connectionIdentity
        val result = submitDdt { link, ensureRequested ->
            scanEcuWithSessions(target) { address, request ->
                readDdtResponse(link, address, request, restore = current.protocol)
            }.also { ensureRequested() }
        }
        check(connectionIdentity != null && connectionIdentity === session) { "A conexão mudou durante a identificação" }
        acceptScan(result)
    }

    suspend fun readDdt(target: DdtCanTarget, request: DdtRead): String = withContext(Dispatchers.Main.immediate) {
        val current = state.value
        check(current.status.startsWith("Monitorando") && current.renaultCompatible) {
            "Conecte o adaptador em um protocolo CAN explícito para consultar a ECU"
        }
        require(target.tx.length == current.protocol.canIdLength) { "Endereço incompatível com o protocolo selecionado" }
        if (faultDetailPrefix(request.requestHex) != null) {
            check(current.scans.any { it.target.target == target && it.matches.isNotEmpty() }) {
                "Identifique o módulo antes de consultar os dados da falha"
            }
        }
        submitDdt { link, _ -> readDdtResponse(link, target, request, restore = current.protocol) }
    }

    suspend fun clearDdtFaults(ecu: RenaultModule, audit: (String) -> Unit): DdtFaultClearResult =
        withContext(Dispatchers.Main.immediate) {
            val current = state.value
            check(current.renaultCompatible && current.status.startsWith("Monitorando")) {
                "Conecte o scanner em CAN antes da limpeza"
            }
            require(ecu.canClearFaults && ecu.target.tx.length == current.protocol.canIdLength) { "Limpeza DDT incompatível" }
            val observed = current.scans.singleOrNull { it.target.target == ecu.target }
            val identity = checkNotNull(observed?.identity?.takeIf { observed.matches.singleOrNull() == ecu.module }) {
                "A limpeza exige uma única definição confirmada na varredura"
            }
            submitDdt { link, ensureRequested ->
                executeDdtFaultClear(ecu, identity,
                    read = { address, request -> readDdtResponse(link, address, request, restore = current.protocol) },
                    beforeClear = { faults, raw ->
                        audit((listOf("Antes da limpeza DTC", checkNotNull(ecu.faults).requestHex) +
                            faults.map(ModuleFaultRecord::label) + raw).joinToString("\n"))
                    },
                    clear = {
                        ensureRequested()
                        check(state.value.scans.any { it === observed }) { "A identificação do módulo mudou durante a consulta" }
                        audit("Envio da limpeza DTC autorizado · 14FFFFFF · confirmação pendente")
                        clearDdtFaultResponse(link, ecu.target, current.protocol)
                    },
                    acknowledged = { audit("A ECU confirmou 54 · verificação por leitura em andamento") }
                )
            }
        }

    suspend fun lastAutomaticBackup(vehicleId: String, definition: String, digest: String): ModuleBackup? =
        withContext(Dispatchers.IO) { automaticBackups.latest(vehicleId, definition, digest) }

    suspend fun configureDdt(ecu: RenaultModule, field: DdtConfiguration, input: String,
        audit: (String) -> Unit, backup: ModuleBackup? = null): DdtConfigurationResult =
        configureDdtChanges(ecu, listOf(DdtConfigurationChange(field, input)), audit, backup)

    suspend fun configureDdtChanges(ecu: RenaultModule, changes: List<DdtConfigurationChange>,
        audit: (String) -> Unit, backup: ModuleBackup? = null): DdtConfigurationResult = withContext(Dispatchers.Main.immediate) {
        val field = validateDdtChanges(changes)
        val current = state.value
        check(current.renaultCompatible && current.status.startsWith("Monitorando")) {
            "Conecte o scanner em CAN antes de gravar a configuração"
        }
        require(changes.all { it.field in ecu.configurations } && ecu.target.tx.length == current.protocol.canIdLength) {
            "A configuração não é compatível com o módulo ou o protocolo selecionado"
        }
        val observed = current.scans.singleOrNull { it.target.target == ecu.target }
        val identity = checkNotNull(observed?.identity?.takeIf { observed.matches.singleOrNull() == ecu.module }) {
            "A gravação exige uma única definição confirmada na varredura"
        }
        val profiles = VehicleProfiles(app.getSharedPreferences("ren-vehicle-profiles", 0))
        val currentVehicle = profiles.selected(profiles.load())
        val backupIdentity = ModuleBackupIdentity(currentVehicle.id, ecu.module.filename,
            checkNotNull(ecu.definitionSha256), ecu.target, identity)
        if (backup != null) {
            require(backup.vin == null || !validBackupVin(current.vin) || backup.vin == current.vin) {
                "O VIN lido não corresponde ao backup"
            }
            val savedValues = ddtRestoreValues(backup, backupIdentity, changes.map { it.field })
                .associate { it.field to it.input }
            require(changes.all { savedValues[it.field] == it.input }) {
                "O backup não contém todos os valores solicitados em formato restaurável"
            }
        }
        val labels = changes.joinToString(", ") { it.field.label }
        submitDdt { link, ensureRequested ->
            var sent = false
            try {
                executeDdtChanges(ecu, identity, changes,
                    read = { address, request -> readDdtResponse(link, address, request, restore = current.protocol) },
                    audit = audit,
                    saveOriginal = { response ->
                        val saved = ModuleBackup(backupIdentity, java.time.Instant.now(), 1,
                            mapOf(field.read.requestHex to response), current.vin.takeIf(::validBackupVin))
                        withContext(Dispatchers.IO) { automaticBackups.save(saved) }
                        audit("$labels · backup anterior salvo")
                    },
                    write = { value ->
                        ensureRequested()
                        check(state.value.scans.any { it === observed }) { "A identificação do módulo mudou durante a consulta" }
                        audit("$labels · envio autorizado · confirmação pendente")
                        sent = true
                        writeDdtConfiguration(link, ecu.target, current.protocol, field, value)
                    })
            } catch (failure: Exception) {
                if (sent && (isElmConnectionFailure(failure) || failure is CancellationException || failure is DdtNoResponse)) {
                    audit("$labels · resultado indeterminado · confira a leitura antes de repetir a gravação")
                }
                throw failure
            }
        }
    }

    suspend fun resetMaintenance(ecu: RenaultModule, layout: DdtLayout, plan: ResetPlan,
        audit: (String) -> Unit): String = withContext(Dispatchers.Main.immediate) {
        val current = state.value
        check(current.renaultCompatible && current.status.startsWith("Monitorando") &&
            current.protocol == ElmProtocol.CAN_11_500 && plan in ecu.maintenancePlans(layout)) {
            "Rotina incompatível com a ECU ou o protocolo"
        }
        val observed = checkNotNull(current.scans.singleOrNull {
            it.target.target == ecu.target && it.matches.singleOrNull() == ecu.module && it.identity != null
        }) { "Confirme a identidade do painel pela varredura" }
        submitDdt { link, requested ->
            val fresh = scanEcuWithSessions(observed.target) { address, read ->
                readDdtResponse(link, address, read, restore = current.protocol)
            }
            check(fresh.identity == observed.identity && fresh.matches == observed.matches) { "Identificação divergente" }
            suspend fun counter(): String {
                val raw = readDdtResponse(link, ecu.target, plan.counter, restore = current.protocol)
                val value = ecu.reader.decode(plan.counter, raw, decimalRaw = true)
                    .single { it.name == plan.operation.counterField }
                return "${checkNotNull(value.value)} ${value.unit}".trim()
            }
            val before = counter()
            val obd = Obd(link, current.protocol)
            for (pid in listOf(0x0D, 0x0C)) {
                val sample = obd.sample(signals.single { it.pid == pid }) { 0L }
                check(sample.value == 0.0) { "Confirme velocidade e rotação iguais a zero" }
            }
            fun validate() {
                requested()
                check(state.value.scans.any { it === observed } && !state.value.recording) { "Sessão alterada" }
            }
            validate()
            audit("${plan.operation.label} · alvo anterior $before")
            val message = runMaintenance(plan, ::validate,
                { command -> exchangeMaintenance(link, ecu.target, current.protocol, plan.operation, command) }, audit)
            val after = try { counter() } catch (failure: Exception) {
                audit("$message · releitura indisponível")
                throw failure
            }
            "$message · alvo anterior $before · atual $after".also(audit)
        }
    }

    suspend fun testDdtDisplay(ecu: RenaultModule, test: DdtDisplayTest, audit: (String) -> Unit) =
        withContext(Dispatchers.Main.immediate) {
            val current = state.value
            check(current.renaultCompatible && current.status.startsWith("Monitorando") &&
                ecu.target.tx.length == current.protocol.canIdLength) { "Conecte o scanner em CAN para testar a tela" }
            val observed = current.scans.singleOrNull { it.target.target == ecu.target }
            val identity = checkNotNull(observed?.identity?.takeIf { observed.matches.singleOrNull() == ecu.module }) {
                "O teste exige uma única definição confirmada na varredura"
            }
            submitDdt { link, ensureRequested ->
                runDdtDisplayTest(ecu, identity, test,
                    read = { address, request -> readDdtResponse(link, address, request, restore = current.protocol) },
                    speed = { Obd(link, current.protocol).sample(Signal(0x0D, "Velocidade")) { 0L }.value },
                    ensureRequested = {
                        ensureRequested()
                        check(state.value.scans.any { it === observed }) { "A identificação do módulo mudou durante a consulta" }
                    },
                    exchange = { start -> exchangeDdtDisplayTest(link, ecu.target, current.protocol, test, start) },
                    audit = audit)
            }
        }

    private suspend fun <T> submitDdt(execute: suspend (ElmLink, () -> Unit) -> T): T {
        val current = state.value
        check(ddtJob == null && !current.recording) { "Encerre a gravação ou aguarde a consulta em andamento" }
        val query = DdtJob(execute, CompletableDeferred())
        ddtJob = query
        try {
            return query.result.await()
        } finally {
            query.result.cancel()
        }
    }

    suspend fun readClip(vehicle: ClipVehicle, module: ClipModule, formula: ClipFormula): Map<String, String> =
        withClipSession(vehicle, module) { route, read -> readClipLive(route, formula, read) }

    suspend fun readClipModuleFaults(vehicle: ClipVehicle, module: ClipModule): String =
        withClipSession(vehicle, module, ::readClipFaults)

    suspend fun readClipModuleFailFlags(vehicle: ClipVehicle, module: ClipModule, rules: List<ClipFailRule>): Map<String, String> =
        withClipSession(vehicle, module) { route, read -> readClipFailFlags(route, rules, read) }

    private suspend fun <T> withClipSession(vehicle: ClipVehicle, module: ClipModule,
        block: suspend (ClipLiveRoute, suspend (DdtCanTarget, DdtRead) -> String) -> T): T =
        withContext(Dispatchers.Main.immediate) {
            val current = state.value
            val session = checkNotNull(connectionIdentity) { "Conecte o scanner antes de consultar a ECU" }
            check(current.renaultCompatible && current.status.startsWith("Monitorando") && !current.recording) {
                "A leitura CLIP exige uma sessão CAN ativa e sem gravação"
            }
            val route = clipLiveRoute(vehicle, module, current.protocol)
            block(route) { target, request ->
                check(connectionIdentity === session) { "A conexão mudou durante a consulta CLIP" }
                readDdt(target, request)
            }.also { check(connectionIdentity === session) { "A conexão mudou durante a consulta CLIP" } }
        }

    private suspend fun runDdtJob(link: ElmLink) {
        val query = ddtJob ?: return
        runDdtJob(link, query)
    }

    private suspend fun <T> runDdtJob(link: ElmLink, query: DdtJob<T>) {
        if (!query.result.isActive) {
            ddtJob = null
            return
        }
        val response = try {
            query.execute(link) {
                check(query.result.isActive) { "Operação cancelada antes do envio" }
            }
        } catch (failure: Exception) {
            ddtJob = null
            if (failure is CancellationException || failure is DdtTransportFailure || failure is java.io.IOException) {
                query.result.completeExceptionally(if (failure is TimeoutCancellationException)
                    IllegalStateException("Tempo limite do adaptador", failure) else failure)
                throw failure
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

    fun replaceModuleWatches(ecu: RenaultModule, selection: List<Watch>) {
        mutable.update { current ->
            if (current.recording || current.scans.none {
                    it.target.target == ecu.target && ecu.module in it.matches
                }) return@update current
            val remaining = current.watches.filterNot { it.ecu.target == ecu.target && it.ecu.module == ecu.module }
            val next = (remaining + selection.filter { it.ecu === ecu }).distinctBy(Watch::id)
            val active = next.map(Watch::id).toSet()
            current.copy(watches = next, live = current.live.filterKeys { it in active })
        }
    }

    fun disconnect() { job?.cancel() }
    fun readFaults() { faultsRequested = true }

    fun requestVehicleVin() {
        mutable.update { current ->
            if (!current.status.startsWith("Monitorando") || current.source == "Simulação" || current.recording) current
            else current.copy(vinReading = true)
        }
    }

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

    fun chooseEngine(mode:Int,custom:Set<String>) {
        if(state.value.recording) return
        enginePrefs.edit().putInt("mode",mode).putStringSet("commands",custom).apply()
        mutable.update { it.copy(engineMode=mode,engineCustom=custom,engineData=emptyMap(),
            counters=emptyMap(),engineEvents=emptyList(),oxygenHz=null) }
    }

    private suspend fun pollEngine(link:ElmLink,obd:Obd,id:String,start:Long,scheduler:EngineScheduler,source:String) {
        val begin=SystemClock.elapsedRealtime()
        val recording=state.value.recordingStartedAt
        val fields=engineCommands.getValue(id)
        val signal=when(id) {
            "222449" -> signals.first { it.pid==0x14 }
            "22244A" -> signals.first { it.pid==0x15 }
            else -> if(id.startsWith("01")) signals.first { it.pid==id.drop(2).toInt(16) } else null
        }
        var quality="ok"
        var raw=""
        val obdSample=if(id.startsWith("01")) obd.sample(checkNotNull(signal)) { SystemClock.elapsedRealtime()-start } else null
        if(obdSample!=null) {
            raw=obdSample.raw
            quality=obdSample.quality
        } else try {
            raw=readDdtResponse(link,injectionCanTarget,engineRequests.getValue(id),defaultAddressConfigured=true)
        } catch(e:DdtNoResponse) { quality="sem resposta" }
        catch(e:DdtResponseMismatch) { quality="resposta incompatível"; raw=e.raw }
        val end=SystemClock.elapsedRealtime()
        val ms=end-start
        val utc=obdSample?.utc ?: java.time.Instant.now()
        val points=fields.associate { f ->
            val v=if(obdSample!=null) obdSample.value else if(quality=="ok") f.decode(raw) else null
            f.key to EnginePoint(ms,v,if(v==null && quality=="ok") "incompleta" else quality,end-begin)
        }
        scheduler.received(id,points.values.any { it.value!=null },begin,end)
        if(recording!=state.value.recordingStartedAt || id !in engineSelection(state.value.engineMode,state.value.engineCustom)) return
        val shared=state.value.watches.filter { it.ecu.target==injectionCanTarget && it.read.requestHex==id }
        val live=if(shared.isEmpty()) emptyMap() else pollGroup(shared) { _,_ ->
            if(quality!="ok") throw DdtNoResponse()
            raw
        }
        mutable.update { old ->
            val data=old.engineData+points.mapValues { (key,p) -> (old.engineData[key].orEmpty()+p).takeLast(180) }
            val n=points[id]?.value?.toInt()
            val prev=old.counters[id]
            val track=if(fields.first().counter && n!=null) prev?.update(n) ?: CounterTrack(n,n) else null
            val change=if(track!=null && prev!=null && track.last!=prev.last)
                "${ms/1000.0}s · ${fields.first().label} · ${prev.last} → ${track.last}" else null
            old.copy(engineData=data,live=old.live+live,
                oxygenHz=engineHz(data["222449"].orEmpty()),
                counters=if(track==null) old.counters else old.counters+(id to track),
                engineEvents=if(change==null) old.engineEvents else (old.engineEvents+change).takeLast(100))
        }
        val point=points.values.first()
        if(signal!=null) {
            saveSample(obdSample ?: Sample(signal,utc,ms,point.value?.div(1000),point.quality,raw),
                if(obdSample!=null) source else "Renault DDT 7E0/7E8 EMS312X $id",end-begin)
        } else if(state.value.recording) {
            val event=marker.orEmpty()
            marker=null
            mutable.update { it.copy(markerQueued=false) }
            writeRows(fields.mapIndexed { index,f ->
                val p=points.getValue(f.key)
                listOf(utc.toString(),ms.toString(),"DDT 7E0/7E8 EMS312X","EMS312X|${f.key}|${f.label}",
                    p.value?.toString().orEmpty(),f.unit,p.quality,state.value.phase,if(index==0) event else "",raw,
                    p.latency.toString()).joinToString(",") { csvField(it) }
            })
        }
    }

    private var recordingVehicle: VehicleProfile? = null

    fun startRecording(vehicle: VehicleProfile) {
        if (!state.value.status.startsWith("Monitorando") || state.value.recording || ddtJob != null) return
        runCatching {
            staging.writeText("utc,elapsed_ms,source,pid,value,unit,quality,phase,event,raw,latency_ms\r\n")
            mutable.update { it.copy(counters=emptyMap(),engineEvents=emptyList(),engineData=emptyMap()) }
            rows = 0
            timing.start()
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
            val times = timing.finish()
            if (rows > 0) {
                val vehicle = checkNotNull(recordingVehicle)
                val file = archive.commit(staging, vehicle.id)
                val snapshot = state.value
                val options = DriveStore(app).automatic()
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        saveSessionContext(app, file, vehicle, snapshot, times)
                        if (options != null) DriveStore(app).enqueue(file.name, options)
                    }.onFailure { error -> withContext(Dispatchers.Main) { report(error) } }
                }
            } else staging.delete()
        }.onFailure { report(it) }
        recordingVehicle = null
        mutable.update { it.copy(recording = false, markerQueued = false, recordingStartedAt = null, sessions = archive.list()) }
        if (state.value.source != "Simulação") app.stopService(Intent(app, RecordingService::class.java))
    }

    private suspend fun identifyOxygen(link: ElmLink): Map<Signal, Watch> {
        val file = File(app.filesDir, "ecu-catalog.zip")
        if (!file.isFile) {
            mutable.update { it.copy(oxygenStatus = "Baixe a base ECU em ECUs e reconecte para ler as sondas Renault.") }
            return emptyMap()
        }
        val archive = EcuArchive(file)
        val candidates = try {
            withContext(Dispatchers.IO) {
                archive.modules().filter { it.hasDefinition && it.address.equals("7A", true) && it.protocol.equals("CAN", true) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            mutable.update { it.copy(oxygenStatus = "Falha ao ler a base ECU: ${failure.message}") }
            return emptyMap()
        }
        val result = scanEcuWithSessions(EcuScanTarget(injectionCanTarget, candidates)) { target, read ->
            readDdtResponse(link, target, read, defaultAddressConfigured = true)
        }
        val module = try {
            withContext(Dispatchers.IO) {
                val entry = result.matches.singleOrNull() ?: return@withContext null
                val root = kotlinx.serialization.json.Json.parseToJsonElement(archive.entry(entry.filename))
                RenaultModule(entry, injectionCanTarget, root as kotlinx.serialization.json.JsonObject)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            mutable.update { it.copy(oxygenStatus = "Falha ao ler a base ECU: ${failure.message}") }
            return emptyMap()
        }
        val watches = module?.oxygenWatches().orEmpty()
        val description = when {
            module == null -> "Injeção · ${result.message}"
            watches.isEmpty() -> "${module.module.name}: tensão das sondas indisponível na definição."
            else -> "${module.module.name} · Renault DDT · " +
                watches.entries.joinToString(" · ") { (signal, watch) -> "${signal.name} ${watch.read.requestHex}" } +
                if (watches.size == 1) " · A outra sonda está indisponível na definição." else ""
        }
        mutable.update { it.copy(oxygenStatus = description) }
        return watches
    }

    private fun saveSample(sample: Sample, source: String, latency:Long?=null) {
        val event = marker
        marker = null
        mutable.update { it.copy(samples = (it.samples + sample).takeLast(540), markerQueued = false) }
        if (!state.value.recording) return
        val row = listOf(sample.utc.toString(), sample.elapsedMs.toString(), source, hex(sample.signal.pid),
            sample.value?.toString().orEmpty(), sample.signal.definition.unit, sample.quality,
            state.value.phase, event.orEmpty(), sample.raw, latency?.toString().orEmpty()).joinToString(",") { csvField(it) }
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

    fun playback(session: SavedSession, positions: kotlinx.coroutines.flow.Flow<Long>) =
        archive.playback(session.id, positions)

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

    fun exportNotice(id: String, text: String) {
        mutable.update { it.copy(exportId=id, exportStatus=text, message=text, exporting=false) }
    }

    fun export(uri: Uri?, session: SavedSession, zipped: Boolean) {
        if (mutable.value.exporting) return
        mutable.update { it.copy(exportId=session.id, exporting=true, exportStatus=if(zipped) "Preparando ZIP…" else "Copiando CSV…") }
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val csv = archive.resolve(session.id)
                    require(csv.isFile && csv.length()>0)
                    val tmp = if(zipped) File.createTempFile("analise-", ".zip", app.cacheDir) else null
                    try {
                        val complete = if(tmp!=null) exportBundle(csv,tmp,session.vehicleId) else true
                        mutable.update { it.copy(exportStatus="Gravando arquivo…") }
                        val source = tmp ?: csv
                        val resolver = app.contentResolver
                        val values = android.content.ContentValues()
                        val target = uri ?: run {
                            val ext = if(zipped) "zip" else "csv"
                            values.put("_display_name","RENLogger-"+session.updatedAt.epochSecond+".$ext")
                            values.put("mime_type",if(zipped) "application/zip" else "text/csv")
                            values.put("relative_path",android.os.Environment.DIRECTORY_DOWNLOADS+"/RENLogger")
                            values.put("is_pending",1)
                            resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values)
                                ?: throw java.io.IOException()
                        }
                        try {
                            val output = resolver.openOutputStream(target,"w") ?: throw java.io.IOException()
                            output.use { dest ->
                                source.inputStream().use { input -> check(input.copyTo(dest)==source.length()) }
                                dest.flush()
                            }
                            if(uri==null) {
                                values.clear()
                                values.put("is_pending",0)
                                check(resolver.update(target,values,null,null)==1)
                            }
                        } catch(e:Exception) {
                            if(uri==null) runCatching { resolver.delete(target,null,null) }
                            throw e
                        }
                        val where = if(uri==null) " em Downloads/RENLogger" else ""
                        if(!complete) "ZIP de recuperação salvo$where com o CSV original. Relatório indisponível."
                        else if(zipped) "ZIP exportado$where" else "CSV exportado$where"
                    } finally { tmp?.delete() }
                }
                exportNotice(session.id,result)
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) { exportNotice(session.id,"Falha na exportação • "+transferReason(e)) }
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


