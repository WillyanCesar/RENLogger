package br.redlogger

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
internal fun LoggerStartup() {
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 340.dp).padding(LoggerSpace.large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(LoggerSpace.medium)) {
            Image(painterResource(R.drawable.red_logger_mark), null, Modifier.size(86.dp))
            Text("RENLogger", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("Carregando dados locais", color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun Dashboard(
    state: LoggerState,
    vehicle: VehicleProfile,
    vehicles: () -> Unit,
    bluetooth: () -> Unit,
    modules: () -> Unit,
    diagnostics: () -> Unit,
    logs: () -> Unit
) {
    val simulated = state.running && state.source == "Simulação"
    val monitoring = state.running && state.status.startsWith("Monitorando")
    val channel = when {
        simulated -> "Simulação"
        monitoring -> state.source.ifBlank { "Conectado" }
        state.running -> "Conectando"
        else -> "Desconectado"
    }
    val latest = state.samples.associateBy { it.signal.pid }
    val battery = if (monitoring && !simulated) state.watches.firstNotNullOfOrNull { watch ->
        val reading = state.live[watch.id] ?: return@firstNotNullOfOrNull null
        val name = diagnosticText(watch.field)
        if (Regex("battery voltage|voltage battery|tension.*batterie|tensao.*bateria").containsMatchIn(name)) {
            reading.oxygenVolts()
        } else null
    } else null
    LazyColumn(
        Modifier.widthIn(max = 900.dp).fillMaxWidth(),
        contentPadding = PaddingValues(LoggerSpace.medium),
        verticalArrangement = Arrangement.spacedBy(LoggerSpace.medium)
    ) {
        item {
            ScreenHeading("Visão do veículo", listOf(vehicle.name, vehicle.description)
                .filter(String::isNotBlank).joinToString(" · "))
        }
        item {
            LoggerRow("Scanner OBD-II", channel, open = bluetooth)
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                DashboardMetric("Bateria", battery, "V", Modifier.weight(1f), digits = 1)
                DashboardMetric("Motor", latest[0x0C]?.value.takeIf { monitoring }, "rpm", Modifier.weight(1f))
            }
        }
        item {
            Text("Dados em tempo real", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(LoggerSpace.small))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                DashboardMetric("Velocidade", latest[0x0D]?.value.takeIf { monitoring }, "km/h", Modifier.weight(1f))
                DashboardMetric("Motor", latest[0x05]?.value.takeIf { monitoring }, "°C", Modifier.weight(1f))
                DashboardMetric("Avanço", (state.engineData["222807"]?.lastOrNull()?.value ?: latest[14]?.value).takeIf { monitoring }, "°", Modifier.weight(1f), digits=1)
            }
        }
        if(monitoring && state.engineEnabled) item {
            val alcohol=state.engineData["22287B"]?.lastOrNull()?.value
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(LoggerSpace.small)) {
                DashboardMetric(if(alcohol!=null) "Etanol DDT" else "Etanol OBD",alcohol ?: latest[82]?.value,"%",Modifier.weight(1f),digits=2)
                DashboardMetric("Lambda",state.engineData["2228C5"]?.lastOrNull()?.value,"λ",Modifier.weight(1f),digits=3)
            }
            LoggerRow("Combustão e sondas",engineModes[state.engineMode],open=diagnostics)
        }
        if (monitoring && state.watches.isNotEmpty()) item {
            Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                Text("Parâmetros Renault selecionados", style = MaterialTheme.typography.titleLarge)
                state.watches.groupBy { it.ecu.module to it.ecu.target }.forEach { (module, watches) ->
                    HorizontalDivider()
                    Text("${module.first.name} · CAN ${module.second.tx}/${module.second.rx}",
                        style = MaterialTheme.typography.titleMedium)
                    watches.forEach { watch ->
                        val reading = state.live[watch.id]
                        Text(watch.field)
                        Text(listOfNotNull(watch.oxygenMeasurement(), watch.read.requestHex).joinToString(" · "),
                            style = MaterialTheme.typography.labelMedium)
                        TechnicalText(reading?.value?.let { formatMeasurement(it, reading.unit,
                            watch.oxygenMeasurement() == "Tensão da sonda") }
                            ?: reading?.quality ?: "Aguardando leitura")
                    }
                }
            }
        }
        item {
            Text("Acesso rápido", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(LoggerSpace.small))
            Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                LoggerRow("Módulos eletrônicos", "Catálogo e identificação CAN", open = modules)
                LoggerRow("Diagnóstico", "Sondas, parâmetros e códigos de falha", open = diagnostics)
                LoggerRow("Sessões", if (state.recording) "Gravação em andamento" else "Registrar e consultar sessões", open = logs)
                LoggerRow("Veículos", "Selecionar ou editar perfil", open = vehicles)
            }
        }
    }
}

internal data class PairedScanner(val id: String, val name: String)

@Composable
internal fun ScannerScreen(
    state: LoggerState,
    paired: List<PairedScanner>,
    hasPermission: Boolean,
    bluetoothEnabled: Boolean?,
    message: String,
    refresh: () -> Unit,
    openSettings: () -> Unit,
    connect: (String, ElmProtocol) -> Unit,
    connectWifi: (String, Int, ElmProtocol) -> Unit,
    monitorBluetooth: (String, ElmProtocol, String) -> Unit,
    monitorWifi: (String, Int, ElmProtocol, String) -> Unit,
    disconnect: () -> Unit,
    simulate: () -> Unit,
    back: () -> Unit
) {
    var protocolName by rememberSaveable { mutableStateOf(ElmProtocol.CAN_11_500.name) }
    val protocol = ElmProtocol.valueOf(protocolName)
    var showProtocols by rememberSaveable { mutableStateOf(false) }
    var host by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("") }
    var monitorMode by rememberSaveable { mutableStateOf(false) }
    var monitorFilter by rememberSaveable { mutableStateOf("") }
    var showCapture by rememberSaveable { mutableStateOf(false) }
    var transport by rememberSaveable { mutableStateOf(0) }
    val canId = monitorFilter.trim().uppercase(Locale.ROOT)
    val canStart = !monitorMode || (protocol.canIdLength > 0 &&
        (canId.isEmpty() || validCanMonitorId(canId, protocol.canIdLength)))
    if (showCapture) CanCaptureDialog(state.canCapture,
        state.running && state.source.startsWith("Monitor CAN"), disconnect) { showCapture = false }
    val connecting = state.running && !state.status.startsWith("Monitorando")
    val reconnecting = state.running && state.status.startsWith("Reconectando")
    val simulated = state.running && state.source == "Simulação"
    val connected = state.running && !connecting && !simulated
    val phase = when {
        connected -> 3
        state.status.startsWith("Verificando") -> 2
        state.status.startsWith("Inicializando") -> 1
        connecting -> 0
        else -> -1
    }
    LazyColumn(Modifier.widthIn(max = 900.dp).fillMaxWidth(),
        contentPadding = PaddingValues(LoggerSpace.medium),
        verticalArrangement = Arrangement.spacedBy(LoggerSpace.medium)) {
        item {
            ScreenHeading("Scanner", "Conexão e protocolo do adaptador", back)
            Spacer(Modifier.height(LoggerSpace.medium))
            LoggerTabs(listOf("Bluetooth", "Wi-Fi"), transport) { transport = it }
        }
        item {
            FilterChip(selected = monitorMode, onClick = { monitorMode = !monitorMode },
                enabled = !state.running, label = { Text("Monitor CAN passivo") })
            if (monitorMode) {
                Text("A captura dura até 20 s e exige um adaptador com modo silencioso.")
                OutlinedTextField(monitorFilter, { monitorFilter = it.take(8) }, singleLine = true,
                    enabled = !state.running, label = { Text("ID CAN opcional") })
                if (!canStart) Text("Selecione um protocolo CAN explícito e confira o tamanho do identificador.")
            }
            TextButton(onClick = { showCapture = true }) { Text("Ver captura CAN") }
        }
        item {
            Text("Protocolo", style = MaterialTheme.typography.titleLarge)
            Box {
                OutlinedButton(onClick = { showProtocols = true }, enabled = !state.running) { Text(protocol.label) }
                DropdownMenu(expanded = showProtocols, onDismissRequest = { showProtocols = false }) {
                    ElmProtocol.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(option.label) }, onClick = {
                            protocolName = option.name
                            showProtocols = false
                        })
                    }
                }
            }
        }
        if (transport == 1) item {
            Text("Adaptador Wi-Fi", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(host, { host = it }, enabled = !state.running, singleLine = true, label = { Text("IP ou nome do adaptador") })
            OutlinedTextField(port, { port = it }, enabled = !state.running, singleLine = true, label = { Text("Porta TCP") })
            val validPort = port.toIntOrNull()?.takeIf { it in 1..65535 }
            Button(onClick = { validPort?.let { port ->
                if (monitorMode) {
                    monitorWifi(host.trim(), port, protocol, canId)
                    showCapture = true
                } else connectWifi(host.trim(), port, protocol)
            } }, enabled = !state.running && host.isNotBlank() && validPort != null && canStart) {
                Text(if (monitorMode) "Capturar via Wi-Fi" else "Conectar via Wi-Fi")
            }
        }
        item {
            OutlinedCard(modifier = Modifier.fillMaxWidth(), colors = dashboardCardColors()) {
                Column(Modifier.padding(LoggerSpace.medium), verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    ConnectionLine("Bluetooth", when (bluetoothEnabled) {
                        true -> "Ativo"
                        false -> "Desativado"
                        null -> "Aguardando permissão"
                    }, bluetoothEnabled == true)
                    ConnectionLine("Permissão do app", if (hasPermission) "Concedida" else "Pendente", hasPermission)
                    ConnectionLine("Scanner", when {
                        simulated -> "Simulação ativa"
                        connected -> "Conectado"
                        reconnecting -> "Reconectando"
                        connecting -> "Conectando"
                        else -> "Desconectado"
                    }, connected)
                    if (state.running) {
                        HorizontalDivider()
                        Text(state.status, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!simulated && !reconnecting) {
                            val stages = listOf("Conectando", "Inicializando scanner", "Verificando comunicação")
                            stages.forEachIndexed { index, label ->
                                val stage = when {
                                    phase > index -> "Concluído"
                                    phase == index -> "Em andamento"
                                    else -> "Pendente"
                                }
                                ConnectionLine(label, stage, phase > index)
                            }
                        }
                        if (connecting) LinearProgressIndicator(Modifier.fillMaxWidth())
                        OutlinedButton(onClick = disconnect) { Text("Desconectar") }
                    } else if (state.status != "Desconectado") {
                        Text(state.status, color = MaterialTheme.colorScheme.error)
                    }
                    val stats = state.linkStats
                    if (stats.requests > 0 && state.source != "Simulação") {
                        Text("${stats.requests} consultas · ${stats.averageMs} ms em média")
                        Text("${stats.noResponse} sem resposta · ${stats.transportErrors} erros de transporte")
                    }
                }
            }
        }
        if (transport == 0) item {
            Text("Dispositivos pareados", style = MaterialTheme.typography.titleLarge)
            if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!state.running) {
                if (!hasPermission) Button(onClick = refresh) { Text("Conceder permissão Bluetooth") }
                else {
                    OutlinedButton(onClick = refresh) { Text("Atualizar lista") }
                    if (bluetoothEnabled != true || paired.isEmpty()) {
                        TextButton(onClick = openSettings) { Text("Abrir configurações Bluetooth") }
                    }
                }
            }
        }
        if (transport == 0) items(paired, key = { it.id }) { scanner ->
            OutlinedCard(modifier = Modifier.fillMaxWidth(), colors = dashboardCardColors()) {
                Row(Modifier.padding(LoggerSpace.medium), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    DashboardIcon(Icons.Default.Settings)
                    Column(Modifier.weight(1f)) {
                        Text(scanner.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("Bluetooth Classic", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(onClick = {
                        if (monitorMode) {
                            monitorBluetooth(scanner.id, protocol, canId)
                            showCapture = true
                        } else connect(scanner.id, protocol)
                    }, enabled = !state.running && canStart) { Text(if (monitorMode) "Capturar" else "Conectar") }
                }
            }
        }
        if (!state.running) item {
            DashboardLink("Iniciar simulação", "Explore o diagnóstico sem um scanner", Icons.Default.PlayArrow, simulate)
        }
    }
}

@Composable
private fun ConnectionLine(label: String, status: String, positive: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(if (positive) Icons.Default.CheckCircle else Icons.Default.Info, null,
            tint = if (positive) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp))
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(status, color = if (positive) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun ScreenHeading(title: String, subtitle: String, back: (() -> Unit)? = null) {
    Column {
        if (back != null) TextButton(onClick = back, contentPadding = PaddingValues(end = 8.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
            Spacer(Modifier.width(8.dp))
            Text("Voltar")
        }
        Text(title, style = MaterialTheme.typography.headlineLarge)
        if (subtitle.isNotBlank()) Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun DashboardMetric(label: String, value: Double?, unit: String, modifier: Modifier, digits: Int = 0) {
    OutlinedCard(modifier = modifier, colors = dashboardCardColors()) {
        Column(Modifier.padding(horizontal = LoggerSpace.small, vertical = LoggerSpace.medium),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value?.takeIf(Double::isFinite)?.let { String.format(Locale.getDefault(), "%.${digits}f", it) } ?: "—",
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (unit.isNotBlank()) Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
        }
    }
}

@Composable
internal fun DashboardLink(title: String, subtitle: String, icon: ImageVector, open: () -> Unit) {
    OutlinedCard(onClick = open, modifier = Modifier.fillMaxWidth(), colors = dashboardCardColors()) {
        ListItem(
            headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
            supportingContent = { Text(subtitle) },
            leadingContent = { DashboardIcon(icon) },
            trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
        )
    }
}

@Composable
internal fun dashboardCardColors() = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)

@Composable
internal fun DashboardIcon(icon: ImageVector) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) {
        Icon(icon, null, Modifier.padding(LoggerSpace.small).size(24.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}
