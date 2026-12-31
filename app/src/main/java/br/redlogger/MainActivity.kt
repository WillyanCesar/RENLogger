package br.redlogger

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.filled.List
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class Destination(val label: String, val icon: ImageVector, val inNav: Boolean = true) {
    Home("Início", Icons.Default.Home), Ecus("ECUs", Icons.AutoMirrored.Filled.List),
    Diagnostics("Diagnóstico", Icons.Default.Info), Logs("Logs", Icons.Default.DateRange),
    Manuals("Manuais", Icons.Default.Menu),
    More("Mais", Icons.Default.MoreVert),
    Bluetooth("Scanner", Icons.Default.Settings, false), Vehicles("Veículos", Icons.Default.Home, false)
}

class MainActivity : ComponentActivity() {
    private var devices by mutableStateOf<List<BluetoothDevice>>(emptyList())
    private var bluetoothMessage by mutableStateOf("")
    private var hasBluetoothPermission by mutableStateOf(false)
    private var bluetoothEnabled by mutableStateOf<Boolean?>(null)
    private lateinit var vehicleProfiles: VehicleProfiles
    private lateinit var model: LoggerModel
    private var pendingCsv: SavedSession? = null
    private var pendingZip: SavedSession? = null
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        findDevices(requestPermission = false)
        if (!it) bluetoothMessage = "Permissão Bluetooth recusada."
    }
    private val importDocuments = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        model.importDefinitions(it)
    }
    private val exportCsv = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        pendingCsv?.let { session -> if(uri==null) model.exportNotice(session.id,"Exportação cancelada") else model.export(uri, session, false) }
        pendingCsv = null
    }
    private val exportZip = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        pendingZip?.let { session -> if(uri==null) model.exportNotice(session.id,"Exportação cancelada") else model.export(uri, session, true) }
        pendingZip = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = (application as LoggerApplication).logger
        vehicleProfiles = VehicleProfiles(getSharedPreferences("ren-vehicle-profiles", MODE_PRIVATE))
        pendingCsv = restoreExport(savedInstanceState, "csv")
        pendingZip = restoreExport(savedInstanceState, "zip")
        val prefs = getSharedPreferences("red-logger", MODE_PRIVATE)
        setContent {
            var mode by remember { mutableStateOf(
                ThemeMode.entries.firstOrNull { it.name == prefs.getString("theme", null) } ?: ThemeMode.Dark
            ) }
            LoggerTheme(mode) {
                val state by model.state.collectAsState()
                if (state.loadingLocal) {
                    Surface(color = MaterialTheme.colorScheme.background) { LoggerStartup() }
                } else UpdateFlow { installedVersion, checking, checkNow ->
                    LoggerScreen(state, mode, installedVersion, checking, checkNow) { newMode ->
                        mode = newMode
                        prefs.edit().putString("theme", mode.name).apply()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        findDevices(requestPermission = false)
    }

    override fun onDestroy() {
        if (isFinishing && (!model.state.value.recording || model.state.value.source == "Simulação")) {
            model.disconnect()
        }
        super.onDestroy()
    }

    private fun chooseExport(session: SavedSession, zip: Boolean, name: String) {
        if (pendingZip!=null || pendingCsv!=null) return
        try {
            if (zip) { pendingZip=session; exportZip.launch(name) }
            else { pendingCsv=session; exportCsv.launch(name) }
        } catch (e: Exception) {
            pendingZip=null
            pendingCsv=null
            model.exportNotice(session.id, "Não foi possível abrir o seletor de arquivos • "+e.javaClass.simpleName)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("csv", pendingCsv?.id)
        outState.putString("zip", pendingZip?.id)
        super.onSaveInstanceState(outState)
    }

    private fun restoreExport(savedState: Bundle?, key: String): SavedSession? =
        savedState?.getString(key)?.let(model::findSavedSession)

    @SuppressLint("MissingPermission")
    private fun findDevices(requestPermission: Boolean) {
        hasBluetoothPermission = Build.VERSION.SDK_INT < 31 ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (!hasBluetoothPermission) {
            devices = emptyList()
            bluetoothEnabled = null
            if (requestPermission) permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        bluetoothEnabled = adapter?.isEnabled == true
        devices = if (bluetoothEnabled == true) adapter?.bondedDevices.orEmpty().sortedBy(::scannerName) else emptyList()
        bluetoothMessage = when {
            adapter == null -> "Este aparelho não tem Bluetooth."
            bluetoothEnabled != true -> "Ative o Bluetooth nas configurações do Android."
            devices.isEmpty() -> "Pareie o scanner nas configurações Bluetooth do Android."
            else -> ""
        }
    }

    @SuppressLint("MissingPermission")
    private fun scannerName(device: BluetoothDevice) =
        runCatching { device.name }.getOrNull()?.takeIf(String::isNotBlank) ?: "Scanner ${device.address}"

    private fun openBluetoothSettings() {
        try {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: android.content.ActivityNotFoundException) {
            bluetoothMessage = "Abra as configurações do Android para gerenciar o Bluetooth."
        }
    }

    @Composable
    private fun LoggerScreen(
        state: LoggerState, mode: ThemeMode, installedVersion: String, checking: Boolean,
        checkNow: () -> Unit, setMode: (ThemeMode) -> Unit
    ) {
        var destination by rememberSaveable { mutableStateOf(Destination.Home) }
        var profiles by remember { mutableStateOf(vehicleProfiles.load()) }
        var selectedId by remember { mutableStateOf(vehicleProfiles.selected(profiles).id) }
        val selectedVehicle = profiles.firstOrNull { it.id == selectedId } ?: profiles.first()
        fun selectVehicle(profile: VehicleProfile) {
            selectedId = profile.id
            vehicleProfiles.select(profile)
        }
        BackHandler(enabled = !destination.inNav) { destination = Destination.Home }
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val wide = maxWidth >= 720.dp
            Scaffold(
                topBar = { GlobalStatus(state) },
                bottomBar = {
                    if (!wide) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        Destination.entries.filter { it.inNav }.forEach { page ->
                            NavigationBarItem((destination == page || (!destination.inNav && page == Destination.Home)), { destination = page },
                                icon = { Icon(page.icon, null, Modifier.size(21.dp)) }, label = { Text(page.label) },
                                colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedIconColor = MaterialTheme.colorScheme.primary, selectedTextColor = MaterialTheme.colorScheme.primary))
                        }
                    }
                }
            ) { inner ->
                Row(Modifier.padding(inner).fillMaxSize()) {
                    if (wide) NavigationRail {
                        Destination.entries.filter { it.inNav }.forEach { page ->
                            NavigationRailItem((destination == page || (!destination.inNav && page == Destination.Home)), { destination = page },
                                icon = { Icon(page.icon, null) }, label = { Text(page.label) })
                        }
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                        androidx.compose.runtime.saveable.rememberSaveableStateHolder().SaveableStateProvider(destination.name) {
                            when (destination) {
                                Destination.Home -> Dashboard(state, selectedVehicle,
                                    vehicles = { destination = Destination.Vehicles },
                                    bluetooth = { destination = Destination.Bluetooth },
                                    modules = { destination = Destination.Ecus },
                                    diagnostics = { destination = Destination.Diagnostics },
                                    logs = { destination = Destination.Logs })
                                Destination.Vehicles -> VehiclesScreen(profiles, selectedVehicle,
                                    select = ::selectVehicle,
                                    save = { profile ->
                                        profiles = if (profiles.any { it.id == profile.id }) {
                                            profiles.map { if (it.id == profile.id) profile else it }
                                        } else profiles + profile
                                        vehicleProfiles.save(profiles)
                                        selectVehicle(profile)
                                    },
                                    back = { destination = Destination.Home })
                                Destination.Bluetooth -> ScannerScreen(state,
                                    devices.map { PairedScanner(it.address, scannerName(it)) },
                                    hasBluetoothPermission, bluetoothEnabled, bluetoothMessage,
                                    refresh = { findDevices(requestPermission = true) },
                                    openSettings = ::openBluetoothSettings,
                                    connect = { address, protocol -> devices.firstOrNull { it.address == address }?.let { model.start(it, protocol) } },
                                    connectWifi = model::startWifi,
                                    monitorBluetooth = { address, protocol, filter ->
                                        devices.firstOrNull { it.address == address }?.let { model.monitorBluetooth(it, protocol, filter) }
                                    },
                                    monitorWifi = model::monitorWifi,
                                    disconnect = model::disconnect,
                                    simulate = { model.start(null); destination = Destination.Diagnostics },
                                    back = { destination = Destination.Home })
                                Destination.Ecus -> Ecus(state)
                                Destination.Diagnostics -> Diagnostics(state, selectedVehicle)
                                Destination.Logs -> Logs(state, selectedVehicle)
                                Destination.Manuals -> ManualsScreen()
                                Destination.More -> More(state, mode, installedVersion, checking, checkNow, setMode,
                                    vehicles = { destination = Destination.Vehicles },
                                    scanner = { destination = Destination.Bluetooth })
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Ecus(state: LoggerState) {
        EcuCatalogScreen(
            canScan = state.status.startsWith("Monitorando") && state.renaultCompatible && !state.recording,
            readIdentity = model::readDdt, model = model, state = state
        )
    }

    @Composable
    private fun Diagnostics(state: LoggerState, vehicle: VehicleProfile) {
        val latest = state.samples.associateBy { it.signal }
        val monitoring = state.status.startsWith("Monitorando")
        var tab by rememberSaveable { mutableIntStateOf(0) }
        Page("Diagnóstico", vehicle.name) {
            item { LoggerTabs(listOf("Ao vivo", "Falhas"), tab) { tab = it } }
            if (tab == 0) {
                if(state.engineEnabled) item { EnginePanel(state,model::chooseEngine) }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                        DashboardMetric("Rotação", latest.entries.firstOrNull { it.key.pid == 0x0C }?.value?.value,
                            "rpm", Modifier.weight(1f))
                        DashboardMetric("Motor", latest.entries.firstOrNull { it.key.pid == 0x05 }?.value?.value,
                            "°C", Modifier.weight(1f))
                    }
                }
                item {
                    Panel("Tensão das sondas") {
                        OxygenChart(state.samples)
                        if (state.oxygenStatus.isNotBlank()) Text(state.oxygenStatus, style = MaterialTheme.typography.bodySmall)
                        state.oxygenHz?.let { Text("%.1f Hz".format(it), style = MaterialTheme.typography.labelMedium) }
                    }
                }
                items(signals.filter { it.isOxygenVoltage() }, key = { it.pid }) { signal ->
                    val reading = latest[signal]
                    val title = if (signal.pid == 0x14) "Sonda pré-catalisador" else "Sonda pós-catalisador"
                    val source = if (state.source == "Simulação") "Simulação" else "Injeção · Renault DDT"
                    LoggerRow(title, source, reading?.value?.let { displayValue(it, signal) } ?: "Indisponível")
                }
                item {
                    Text("Parâmetros Renault", style = MaterialTheme.typography.titleMedium)
                    if (state.watches.isEmpty()) Text("Em ECUs, selecione os parâmetros que deseja acompanhar.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(state.watches, key = { it.id }) { watch ->
                    val reading = state.live[watch.id]
                    val label = explainDdtItem(watch.field, DdtItemRole.Parameter).translation ?: watch.field
                    LoggerCard(Modifier.fillMaxWidth()) {
                        ListItem(headlineContent = { Text(label) }, supportingContent = {
                            Text(reading?.value?.let { formatMeasurement(it, reading.unit,
                                watch.oxygenMeasurement() == "Tensão da sonda") } ?: reading?.quality ?: "Aguardando leitura")
                        }, trailingContent = if (state.recording) null else {{
                            TextButton(onClick = { model.toggleWatch(watch) }) { Text("Remover") }
                        }}, colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer))
                    }
                }
                item {
                    Panel("Parâmetros OBD2") {
                        signals.filter { state.source == "Simulação" || it.pid !in 0x14..0x15 }.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LoggerSpace.medium)) {
                                pair.forEach { signal ->
                                    val sample = latest[signal]
                                    Column(Modifier.weight(1f)) {
                                        Text(signal.name, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        TechnicalText(sample?.value?.let { displayValue(it, signal) }
                                            ?: if (sample == null) "Indisponível" else "Sem resposta válida")
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                item {
                    Panel("Falhas e quadro congelado") {
                        OutlinedButton(onClick = model::requestVehicleVin, enabled = monitoring &&
                            state.source != "Simulação" && !state.recording && !state.vinReading) {
                            Text(if (state.vinReading) "Consultando VIN" else "Ler VIN")
                        }
                        if (state.vin.isNotBlank()) TechnicalText(state.vin)
                        OutlinedButton(onClick = model::readFaults, enabled = monitoring) { Text("Ler DTCs confirmados") }
                        if (state.faults.isNotBlank()) TechnicalText(state.faults)
                        OutlinedButton(onClick = model::requestFreezeFrame, enabled = monitoring &&
                            state.freezeStatus != "Consultando quadro congelado") { Text("Ler freeze frame") }
                        if (state.freezeStatus.isNotEmpty()) Text(state.freezeStatus)
                        state.freeze?.let { snapshot ->
                            Text(snapshot.code?.let { "DTC associado · $it" } ?: "Nenhum quadro congelado registrado")
                            snapshot.readings.forEach { reading ->
                                Text("${reading.signal.name} · " +
                                    (reading.value?.let { displayValue(it, reading.signal) } ?: "Sem resposta válida"))
                            }
                            TechnicalText(snapshot.triggerRaw.trim())
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Logs(state: LoggerState, vehicle: VehicleProfile) {
        var legacy by rememberSaveable { mutableStateOf(false) }
        var playback by remember { mutableStateOf<Pair<SavedSession, Long>?>(null) }
        var detailId by rememberSaveable { mutableStateOf<String?>(null) }
        val sessions = state.sessions.filter { it.vehicleId == if (legacy) null else vehicle.id }
        val drive = rememberDrive()
        var baseline by remember(vehicle.id) { mutableStateOf<Pair<SavedSession, SessionReview>?>(null) }
        Page("Logs", "Gravações de ${vehicle.name}") {
            item {
                LoggerTabs(listOf("Este veículo", "Sem veículo"), if (legacy) 1 else 0) {
                    legacy = it == 1
                    baseline = null
                }
            }
            item {
                Panel("Gravação") {
                    if (state.recording) {
                        Button(onClick = model::finishRecording, modifier = Modifier.fillMaxWidth()) { Text("Encerrar gravação") }
                        Text(state.phase.ifBlank { "Marque a fase atual do ensaio" })
                        for (phase in listOf("Partida a frio", "Aquecimento", "Marcha lenta",
                            "Rotação estabilizada", "Condução", "Desaceleração")) {
                            TextButton(onClick = { model.markPhase(phase) }, enabled = !state.markerQueued) { Text(phase) }
                        }
                    } else {
                        if (state.watches.isNotEmpty()) {
                            Text("${state.watches.size} parâmetros DDT em ${state.watches.map { it.ecu.target }.distinct().size} módulos junto com OBD-II")
                        }
                        Button(onClick = { model.startRecording(vehicle) }, modifier = Modifier.fillMaxWidth(),
                            enabled = state.status.startsWith("Monitorando")) {
                            Text("Gravar sessão")
                        }
                        if (!state.running) Text("Inicie uma aquisição para gravar.")
                    }
                }
            }
            item { DrivePanel(drive, sessions) }
            item {
                Text("Sessões recentes", style = MaterialTheme.typography.titleMedium)
            }
            if (sessions.isEmpty()) item { Text("Nenhuma sessão gravada.") }
            items(sessions, key = { it.id }) { session ->
                LoggerRow(sessionDate.format(session.updatedAt), (if (legacy) "Sem veículo associado" else vehicle.name) + " · " + drive.status(session.id)) {
                    detailId = session.id
                    model.review(session)
                }
            }
        }
        sessions.firstOrNull { it.id == detailId }?.let { session ->
            LoggerDialog("Detalhe da sessão", sessionDate.format(session.updatedAt), "Logs", { detailId = null }) {
                if(state.exportId==session.id) {
                    Text(state.exportStatus)
                    if(state.exporting) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                val review = state.review.takeIf { state.reviewing == session.id }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    item { DriveSession(drive, session) }
                    item {
                        Panel("Salvar em Downloads/RENLogger") {
                            Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                                Button({ model.export(null,session,false) }, Modifier.weight(1f), enabled=!state.exporting) { Text("Salvar CSV") }
                                Button({ model.export(null,session,true) }, Modifier.weight(1f), enabled=!state.exporting) { Text("Salvar ZIP") }
                            }
                        }
                    }
                    if (review == null) item {
                        if (state.reviewing == session.id) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LoggerNotice("Sessão indisponível", state.message.ifBlank { "Abra a gravação novamente." })
                    }
                    else {
                        item {
                            Panel("Sondas e falhas por cilindro") {
                                Text("Exporte o ZIP e abra resumo.html. A linha do tempo completa fica em sondas_e_falhas.csv.")
                                review.engineCounters.forEach { (key,c) ->
                                    Text("${engineByKey.getValue(key).label} · ${c.first} → ${c.last} · novas ${if(c.count>1) c.increases else "—"} · quedas ${c.resets}")
                                }
                                if(review.engineCounters.isEmpty()) Text("Sem contadores válidos nesta sessão.")
                                OutlinedButton(enabled=!state.exporting, onClick={
                                    chooseExport(session,true,"RENLogger-analise-${session.updatedAt.epochSecond}.zip")
                                }) { Text("Exportar relatório completo") }
                            }
                        }
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                                DashboardMetric("Duração", review.durationMs / 1000.0, "s", Modifier.weight(1f))
                                DashboardMetric("Amostras", review.count.toDouble(), "", Modifier.weight(1f))
                            }
                        }
                        item { Panel("Tensão das sondas") { OxygenChart(review.tail) } }
                        item {
                            Button(onClick = { playback = session to review.durationMs }, modifier = Modifier.fillMaxWidth()) {
                                Text("Reproduzir sessão")
                            }
                        }
                        items(review.ddtCounts.entries.toList()) { (name, count) -> LoggerRow(name, "$count amostras") }
                        items(review.markers) { LoggerRow(it) }
                        item {
                            Panel("Resumo") {
                                SessionStatistics(review, baseline?.takeUnless { it.first.id == session.id })
                                Row {
                                    TextButton(onClick = { baseline = session to review }) { Text("Usar como referência") }
                                    if (baseline != null) TextButton(onClick = { baseline = null }) { Text("Limpar") }
                                }
                            }
                        }
                    }
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                            OutlinedButton(enabled=!state.exporting, modifier = Modifier.weight(1f), onClick = {
                                chooseExport(session,false,"red-logger-${session.updatedAt.epochSecond}.csv")
                            }) { Text("Exportar CSV") }
                            OutlinedButton(enabled=!state.exporting, modifier = Modifier.weight(1f), onClick = {
                                chooseExport(session,true,"red-logger-${session.updatedAt.epochSecond}.zip")
                            }) { Text("Exportar ZIP") }
                        }
                    }
                }
            }
        }
        playback?.let { (session, duration) ->
            SessionPlayer(duration, { model.playback(session, it) }, { playback = null })
        }
    }

    @Composable
    private fun More(
        state: LoggerState, mode: ThemeMode, installedVersion: String, checking: Boolean,
        checkNow: () -> Unit, setMode: (ThemeMode) -> Unit, vehicles: () -> Unit, scanner: () -> Unit
    ) {
        var showUpdates by rememberSaveable { mutableStateOf(false) }
        var showTheme by rememberSaveable { mutableStateOf(false) }
        var technical by rememberSaveable { mutableStateOf(false) }
        Page("Mais", "Configurações e ferramentas do RENLogger") {
            item {
                Text("Preferências", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(LoggerSpace.small))
                LoggerRow("Aparência", "Tema ${mode.label.lowercase()}", open = { showTheme = true })
                Spacer(Modifier.height(LoggerSpace.small))
                LoggerRow("Veículos", "Gerenciar perfis", open = vehicles)
            }
            item {
                DrivePanel(rememberDrive(), emptyList())
            }
            item {
                Text("Ferramentas", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(LoggerSpace.small))
                LoggerRow("Importar definições DDT", "Arquivos JSON e layouts",
                    open = { importDocuments.launch(arrayOf("*/*")) })
                Spacer(Modifier.height(LoggerSpace.small))
                LoggerRow("Scanner e monitor CAN", "Conexão e captura passiva", open = scanner)
            }
            item {
                Text("Aplicativo", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(LoggerSpace.small))
                LoggerRow("Atualizações", "Versão instalada $installedVersion", open = { showUpdates = true })
                TextButton(onClick = { technical = !technical }) {
                    Text(if (technical) "Ocultar ferramentas técnicas" else "Ferramentas técnicas")
                }
                if (technical) ClipCatalogButton(model, state)
            }
            items(state.definitions) { entry ->
                Panel(entry.ecu ?: entry.name) {
                    Text(entry.summary)
                    if (entry.tx != null || entry.rx != null) {
                        TechnicalText("${entry.protocol.orEmpty()} · ${entry.tx ?: "—"} › ${entry.rx ?: "—"}")
                    }
                    val key = entry.storageKey
                    if (key != null && entry.ecu != null) {
                        DdtExplorer(key, model::openDdt)
                    }
                    if (key != null && entry.screens.isNotEmpty()) {
                        val definition = matchingDefinition(entry.name, state.definitions)
                        for (section in listOf(null) + DdtSection.entries) {
                            androidx.compose.runtime.key(section) {
                                DdtLayoutExplorer(key, definition, model::openDdtLayout,
                                    state.status.startsWith("Monitorando") && state.source != "Simulação" && !state.recording,
                                    model::readDdt, section)
                            }
                        }
                    }
                }
            }
        }
        if (showTheme) LoggerDialog("Aparência", "Tema do aplicativo", "Mais", { showTheme = false }) {
            LoggerTabs(ThemeMode.entries.map { it.label }, mode.ordinal) { setMode(ThemeMode.entries[it]) }
        }
        if (showUpdates) LoggerDialog("Atualizações", "RENLogger", "Mais", { showUpdates = false }) {
            LoggerRow("Versão instalada", installedVersion)
            Spacer(Modifier.height(LoggerSpace.medium))
            Button(onClick = checkNow, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
                Text(if (checking) "Verificando…" else "Verificar atualização")
            }
        }
    }
}

@Composable
private fun Page(title: String, subtitle: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyColumn(Modifier.widthIn(max = 900.dp).fillMaxWidth(),
        contentPadding = PaddingValues(LoggerSpace.medium),
        verticalArrangement = Arrangement.spacedBy(LoggerSpace.medium)) {
        item {
            ScreenHeading(title, subtitle)
        }
        content()
    }
}

@Composable
internal fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(LoggerSpace.round), color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(LoggerSpace.medium), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun GlobalStatus(state: LoggerState) {
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.recordingStartedAt) {
        val start = state.recordingStartedAt ?: return@LaunchedEffect
        while (true) {
            elapsed = (SystemClock.elapsedRealtime() - start).coerceAtLeast(0L) / 1000
            delay(500)
        }
    }
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = LoggerSpace.medium, vertical = LoggerSpace.small)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.red_logger_mark), null, Modifier.size(32.dp))
                Spacer(Modifier.width(LoggerSpace.small))
                Text("RENLogger", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                val connected = state.status.startsWith("Monitorando") && state.source != "Simulação"
                if (state.recording) Text(String.format(Locale.ROOT, "REC  %02d:%02d:%02d",
                    elapsed / 3600, elapsed / 60 % 60, elapsed % 60), color = LoggerSpace.recording,
                    fontFamily = FontFamily.Monospace)
                else LoggerStatus(when {
                    connected -> "Conectado"
                    state.source == "Simulação" && state.running -> "Simulação"
                    state.running -> state.status
                    else -> "Offline"
                }, connected)
            }
            if (state.message.isNotBlank()) Text(state.message, style = MaterialTheme.typography.bodySmall)
        }
    }
}

internal val sessionDate = DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm:ss").withZone(ZoneId.systemDefault())

private fun displayValue(value: Double, signal: Signal) =
    if (signal.isOxygenVoltage()) formatMeasurement(value.toString(), signal.definition.unit, oxygen = true)
    else String.format(Locale.getDefault(), "%.2f %s", value, signal.definition.unit)

@Composable
private fun OxygenChart(samples: List<Sample>) {
    val end = samples.lastOrNull()?.elapsedMs ?: 0
    val begin = (end - 15_000).coerceAtLeast(0)
    val visible = samples.filter { it.elapsedMs >= begin && it.signal.pid in 0x14..0x15 }
    if (visible.none { it.value != null }) {
        Text("Sem amostras de tensão disponíveis.")
        return
    }
    val pre = MaterialTheme.colorScheme.primary
    val post = MaterialTheme.colorScheme.secondary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val minimum = minOf(0.0, visible.mapNotNull { it.value }.minOrNull() ?: 0.0)
    val maximum = maxOf(1.28, visible.mapNotNull { it.value }.maxOrNull() ?: 1.28)
    Text("Últimos 15 s · ${formatMillivolts(minimum * 1000)} a ${formatMillivolts(maximum * 1000)} mV",
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.medium)) {
        Text("━ Pré-catalisador", color = pre)
        Text("┄ Pós-catalisador", color = post)
    }
    Canvas(Modifier.fillMaxWidth().height(LoggerSpace.chart).semantics {
        contentDescription = "Gráfico das tensões pré e pós-catalisador em milivolts nos últimos quinze segundos"
    }) {
        for (line in 0..4) {
            val y = size.height * line / 4
            drawLine(grid, Offset(0f, y), Offset(size.width, y))
        }
        val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
        for ((pid, color) in listOf(0x14 to pre, 0x15 to post)) {
            var previous: Offset? = null
            var time = Long.MIN_VALUE
            for (sample in visible.filter { it.signal.pid == pid }) {
                val point = sample.value?.let {
                    Offset(size.width * (sample.elapsedMs - begin) / 15_000,
                        size.height * (1f - ((it - minimum) / (maximum - minimum)).toFloat().coerceIn(0f, 1f)))
                }
                if (point != null) {
                    if (time != Long.MIN_VALUE && sample.elapsedMs - time <= 3000) {
                        previous?.let { drawLine(color, it, point, 2.dp.toPx(), pathEffect = if (pid == 0x15) dash else null) }
                    }
                    drawCircle(color, 2.dp.toPx(), point)
                }
                previous = point
                time = sample.elapsedMs
            }
        }
    }
}
