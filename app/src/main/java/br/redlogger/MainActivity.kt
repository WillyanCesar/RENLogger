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
import androidx.compose.ui.graphics.luminance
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
        pendingCsv?.let { session -> uri?.let { model.export(it, session, false) } }
        pendingCsv = null
    }
    private val exportZip = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        pendingZip?.let { session -> uri?.let { model.export(it, session, true) } }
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
                    if (!wide) NavigationBar {
                        Destination.entries.filter { it.inNav }.forEach { page ->
                            NavigationBarItem((destination == page || (!destination.inNav && page == Destination.Home)), { destination = page },
                                icon = { Icon(page.icon, null) }, label = { Text(page.label) })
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
                                Destination.Diagnostics -> Diagnostics(state)
                                Destination.Logs -> Logs(state, selectedVehicle)
                                Destination.More -> More(state, mode, installedVersion, checking, checkNow, setMode)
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
    private fun Diagnostics(state: LoggerState) {
        val latest = state.samples.associateBy { it.signal }
        val monitoring = state.status.startsWith("Monitorando")
        Page("Diagnóstico", "Renault e OBD-II") {
            item {
                Panel("Parâmetros Renault") {
                    if (state.watches.isEmpty()) Text("Em ECUs, faça a varredura e selecione parâmetros nos módulos encontrados.")
                    else Text(if (state.recording) "Gravando junto com OBD-II" else "Use Logs para gravar os parâmetros selecionados.")
                    state.watches.forEach { watch ->
                        val value = state.live[watch.id]
                        Text(watch.source, style = MaterialTheme.typography.labelMedium)
                        Text(watch.field)
                        Text(watch.read.requestHex, style = MaterialTheme.typography.labelMedium)
                        TechnicalText(value?.value?.let { "$it ${value.unit}" } ?: value?.quality ?: "Aguardando leitura")
                        if (!state.recording) TextButton(onClick = { model.toggleWatch(watch) }) { Text("Remover") }
                    }
                }
            }
            if (!monitoring && state.samples.isEmpty()) item { Text("Conecte um scanner ou inicie a simulação em Início.") }
            if (monitoring || latest.isNotEmpty()) {
                item {
                    Panel("Sondas de oxigênio") {
                        if (state.oxygenStatus.isNotBlank()) Text(state.oxygenStatus)
                        state.oxygenHz?.let { TechnicalText("%.1f Hz".format(it)) }
                        OxygenChart(state.samples)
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
        playback?.let { (session, duration) ->
            SessionPlayer(duration, { model.playback(session, it) }, { playback = null })
        }
        val sessions = state.sessions.filter { it.vehicleId == if (legacy) null else vehicle.id }
        var baseline by remember(vehicle.id) { mutableStateOf<Pair<SavedSession, SessionReview>?>(null) }
        Page("Logs", "Gravação, histórico e exportação") {
            item {
                Panel("Gravação") {
                    if (state.recording) {
                        Button(onClick = model::finishRecording) { Text("Encerrar gravação") }
                        Text(state.phase.ifBlank { "Marque a fase atual do ensaio" })
                        for (phase in listOf("Partida a frio", "Aquecimento", "Marcha lenta",
                            "Rotação estabilizada", "Condução", "Desaceleração")) {
                            TextButton(onClick = { model.markPhase(phase) }, enabled = !state.markerQueued) { Text(phase) }
                        }
                    } else {
                        if (state.watches.isNotEmpty()) {
                            Text("${state.watches.size} parâmetros DDT em ${state.watches.map { it.ecu.target }.distinct().size} módulos junto com OBD-II")
                        }
                        Button(onClick = { model.startRecording(vehicle) }, enabled = state.status.startsWith("Monitorando")) {
                            Text("Gravar sessão")
                        }
                        if (!state.running) Text("Inicie uma aquisição para gravar.")
                    }
                }
            }
            item {
                Text(if (legacy) "Sem veículo associado" else vehicle.name)
                TextButton(onClick = { legacy = !legacy; baseline = null }) {
                    Text(if (legacy) "Ver histórico do veículo" else "Ver gravações sem veículo")
                }
            }
            if (sessions.isEmpty()) item { Text("Nenhuma sessão gravada.") }
            items(sessions, key = { it.id }) { session ->
                Panel(sessionDate.format(session.updatedAt)) {
                    TextButton(onClick = { model.review(session) }) { Text("Analisar sessão") }
                    if (state.reviewing == session.id) {
                        val review = state.review
                        if (review == null) Text("Lendo sessão…") else {
                            Text("${review.source} · ${review.count} amostras")
                            review.ddtCounts.forEach { (name, count) -> Text("$name · $count amostras") }
                            OutlinedButton(onClick = { playback = session to review.durationMs }) { Text("Reproduzir sessão") }
                            OxygenChart(review.tail)
                            review.markers.forEach { Text(it) }
                            SessionStatistics(review, baseline?.takeUnless { it.first.id == session.id })
                            Row {
                                TextButton(onClick = { baseline = session to review }) { Text("Usar como referência") }
                                if (baseline != null) TextButton(onClick = { baseline = null }) { Text("Limpar") }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                        OutlinedButton(onClick = {
                            pendingCsv = session
                            exportCsv.launch("red-logger-${session.updatedAt.epochSecond}.csv")
                        }) { Text("CSV") }
                        OutlinedButton(onClick = {
                            pendingZip = session
                            exportZip.launch("red-logger-${session.updatedAt.epochSecond}.zip")
                        }) { Text("ZIP") }
                    }
                }
            }
        }
    }

    @Composable
    private fun More(
        state: LoggerState, mode: ThemeMode, installedVersion: String, checking: Boolean,
        checkNow: () -> Unit, setMode: (ThemeMode) -> Unit
    ) {
        Page("Mais", "Configurações e definição de módulos") {
            item {
                Panel("Atualizações") {
                    Text("Versão instalada $installedVersion")
                    OutlinedButton(onClick = checkNow, enabled = !checking) {
                        Text(if (checking) "Verificando…" else "Verificar atualizações")
                    }
                }
            }
            item {
                Panel("Aparência") {
                    Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                        ThemeMode.entries.forEach { option ->
                            FilterChip(selected = mode == option, onClick = { setMode(option) },
                                label = { Text(option.label) })
                        }
                    }
                }
            }
            item {
                Panel("Base Renault CLIP") {
                    ClipCatalogButton(model, state)
                }
            }
            item {
                Panel("Bases DDT") {
                    Button(onClick = { importDocuments.launch(arrayOf("*/*")) }) { Text("Importar JSON e layouts") }
                    if (state.definitions.isEmpty()) Text("Nenhuma definição importada.")
                }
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
                        for (section in listOf(null, DdtSection.Tests, DdtSection.Resets)) {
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
    }
}

@Composable
private fun Page(title: String, subtitle: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyColumn(Modifier.widthIn(max = 900.dp).fillMaxWidth(),
        contentPadding = PaddingValues(LoggerSpace.medium),
        verticalArrangement = Arrangement.spacedBy(LoggerSpace.medium)) {
        item {
            Text(title, style = MaterialTheme.typography.headlineLarge)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        content()
    }
}

@Composable
private fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) {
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
                Column(Modifier.weight(1f)) {
                    Text("REN LOGGER", style = MaterialTheme.typography.titleLarge,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    Text("Advanced Renault Diagnostics", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (state.recording) Text(String.format(Locale.ROOT, "REC  %02d:%02d:%02d",
                    elapsed / 3600, elapsed / 60 % 60, elapsed % 60), color = LoggerSpace.recording,
                    fontFamily = FontFamily.Monospace)
            }
            val connection = if (state.running && state.source == "Simulação") "Simulação · ${state.status}" else state.status
            Text(connection, style = MaterialTheme.typography.bodySmall)
            if (state.message.isNotBlank()) Text(state.message, style = MaterialTheme.typography.bodySmall)
        }
    }
}

internal val sessionDate = DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm:ss").withZone(ZoneId.systemDefault())

private fun displayValue(value: Double, signal: Signal) =
    String.format(Locale.getDefault(), "%.2f %s", value, signal.definition.unit)

@Composable
private fun OxygenChart(samples: List<Sample>) {
    val end = samples.lastOrNull()?.elapsedMs ?: return
    val begin = (end - 15_000).coerceAtLeast(0)
    val visible = samples.filter { it.elapsedMs >= begin && it.signal.pid in 0x14..0x15 }
    if (visible.none { it.value != null }) {
        Text("Sem amostras de tensão disponíveis.")
        return
    }
    val darkChart = MaterialTheme.colorScheme.surface.luminance() < 0.4f
    val pre = if (darkChart) androidx.compose.ui.graphics.Color(0xFF56B4E9) else androidx.compose.ui.graphics.Color(0xFF005A9C)
    val post = if (darkChart) androidx.compose.ui.graphics.Color(0xFFF6AE42) else androidx.compose.ui.graphics.Color(0xFFA64500)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val minimum = minOf(0.0, visible.mapNotNull { it.value }.minOrNull() ?: 0.0)
    val maximum = maxOf(1.28, visible.mapNotNull { it.value }.maxOrNull() ?: 1.28)
    Text("Tensão · últimos 15 s · %.2f a %.2f V".format(minimum, maximum),
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.medium)) {
        Text("━ Pré-catalisador", color = pre)
        Text("┄ Pós-catalisador", color = post)
    }
    Canvas(Modifier.fillMaxWidth().height(LoggerSpace.chart).semantics {
        contentDescription = "Gráfico das tensões pré e pós-catalisador nos últimos quinze segundos"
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
