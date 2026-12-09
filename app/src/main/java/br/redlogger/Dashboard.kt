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
            Text("REN LOGGER", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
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
        monitoring -> "Bluetooth conectado"
        state.running -> "Conectando"
        else -> "Desconectado"
    }
    LazyColumn(
        Modifier.widthIn(max = 900.dp).fillMaxWidth(),
        contentPadding = PaddingValues(LoggerSpace.medium),
        verticalArrangement = Arrangement.spacedBy(LoggerSpace.medium)
    ) {
        item {
            ScreenHeading("Painel", "Diagnóstico Renault")
        }
        item {
            OutlinedCard(onClick = vehicles, modifier = Modifier.fillMaxWidth(), colors = dashboardCardColors()) {
                Row(Modifier.padding(LoggerSpace.medium), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LoggerSpace.medium)) {
                    DashboardIcon(Icons.Default.Home)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Veículo selecionado", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary)
                        Text(vehicle.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text(vehicle.description.ifBlank { "Perfil de diagnóstico" },
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                }
            }
        }
        item {
            OutlinedCard(onClick = bluetooth, modifier = Modifier.fillMaxWidth(), colors = dashboardCardColors()) {
                Row(Modifier.padding(LoggerSpace.medium), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LoggerSpace.medium)) {
                    DashboardIcon(Icons.Default.Settings)
                    Column(Modifier.weight(1f)) {
                        Text("Scanner OBD-II", style = MaterialTheme.typography.titleMedium)
                        Text(channel, color = if (monitoring && !simulated) MaterialTheme.colorScheme.tertiary
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                }
            }
        }
        item {
            Text("Dados do veículo", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(LoggerSpace.small))
            val latest = state.samples.associateBy { it.signal.pid }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                DashboardMetric("Rotação", latest[0x0C]?.value.takeIf { monitoring }, "rpm", Modifier.weight(1f))
                DashboardMetric("Velocidade", latest[0x0D]?.value.takeIf { monitoring }, "km/h", Modifier.weight(1f))
                DashboardMetric("Temperatura", latest[0x05]?.value.takeIf { monitoring }, "°C", Modifier.weight(1f))
            }
        }
        item {
            Text("Acesso rápido", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(LoggerSpace.small))
            Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                DashboardLink("Módulos eletrônicos", "Catálogo e identificação CAN", Icons.AutoMirrored.Filled.List, modules)
                DashboardLink("Diagnóstico", "Sondas, parâmetros e códigos de falha", Icons.Default.Build, diagnostics)
                DashboardLink("Gravações", if (state.recording) "Gravação em andamento" else "Registrar e consultar sessões",
                    Icons.Default.DateRange, logs)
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
    connect: (String) -> Unit,
    disconnect: () -> Unit,
    simulate: () -> Unit,
    back: () -> Unit
) {
    val connecting = state.running && !state.status.startsWith("Monitorando")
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
        item { ScreenHeading("Conexão Bluetooth", "Selecione um scanner OBD-II pareado", back) }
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
                        connecting -> "Conectando"
                        else -> "Desconectado"
                    }, connected)
                    if (state.running) {
                        HorizontalDivider()
                        Text(state.status, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!simulated) {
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
                }
            }
        }
        item {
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
        items(paired, key = { it.id }) { scanner ->
            OutlinedCard(modifier = Modifier.fillMaxWidth(), colors = dashboardCardColors()) {
                Row(Modifier.padding(LoggerSpace.medium), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    DashboardIcon(Icons.Default.Settings)
                    Column(Modifier.weight(1f)) {
                        Text(scanner.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("Bluetooth Classic", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(onClick = { connect(scanner.id) }, enabled = !state.running) { Text("Conectar") }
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
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LoggerSpace.tight)) {
        if (back != null) IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
        Column {
            Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DashboardMetric(label: String, value: Double?, unit: String, modifier: Modifier) {
    OutlinedCard(modifier = modifier, colors = dashboardCardColors()) {
        Column(Modifier.padding(horizontal = LoggerSpace.small, vertical = LoggerSpace.medium),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value?.takeIf(Double::isFinite)?.let { String.format(Locale.getDefault(), "%.0f", it) } ?: "—",
                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
            Text(unit, style = MaterialTheme.typography.labelSmall)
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
