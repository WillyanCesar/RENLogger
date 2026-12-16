package br.redlogger

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*
import java.util.UUID

internal data class VehicleProfile(val id: String, val name: String, val description: String)

internal class VehicleProfiles(private val preferences: SharedPreferences) {
    fun load(): List<VehicleProfile> {
        val stored = preferences.getString("profiles", null)
        val profiles = runCatching {
            (stored?.let(Json::parseToJsonElement) as? JsonArray).orEmpty()
                .mapNotNull { element ->
                    val row = element as? JsonObject ?: return@mapNotNull null
                    fun field(key: String) = (row[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val id = field("id")
                    val name = field("name")
                    if (id.isBlank() || name.isBlank()) null else VehicleProfile(id, name, field("description"))
                }.distinctBy(VehicleProfile::id)
        }.getOrDefault(emptyList())
        return profiles.ifEmpty { listOf(VehicleProfile("sandero", "Sandero 2019", "Renault · 1.0 SCe Flex")) }
    }

    fun selected(profiles: List<VehicleProfile>): VehicleProfile =
        profiles.firstOrNull { it.id == preferences.getString("selected", null) } ?: profiles.first()

    fun select(profile: VehicleProfile) {
        preferences.edit().putString("selected", profile.id).apply()
    }

    fun save(profiles: List<VehicleProfile>) {
        val rows = buildJsonArray {
            profiles.forEach { profile ->
                add(buildJsonObject {
                    put("id", profile.id)
                    put("name", profile.name)
                    put("description", profile.description)
                })
            }
        }
        preferences.edit().putString("profiles", rows.toString()).apply()
    }
}

@Composable
internal fun VehiclesScreen(
    profiles: List<VehicleProfile>,
    selected: VehicleProfile,
    select: (VehicleProfile) -> Unit,
    save: (VehicleProfile) -> Unit,
    back: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = profiles.firstOrNull { it.id == editingId }
    val matching = profiles.filter { profile ->
        profile.name.contains(query.trim(), ignoreCase = true) || profile.description.contains(query.trim(), ignoreCase = true)
    }
    LazyColumn(Modifier.widthIn(max = 900.dp).fillMaxWidth(),
        contentPadding = PaddingValues(LoggerSpace.medium),
        verticalArrangement = Arrangement.spacedBy(LoggerSpace.medium)) {
        item { ScreenHeading("Veículos", "Selecione o perfil das próximas sessões", back) }
        item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                label = { Text("Buscar veículo") }, singleLine = true)
            Spacer(Modifier.height(LoggerSpace.small))
            Button(onClick = { editingId = UUID.randomUUID().toString() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(LoggerSpace.tight))
                Text("Adicionar veículo")
            }
        }
        if (matching.isEmpty()) item { Text("Nenhum veículo encontrado.") }
        items(matching, key = { it.id }) { vehicle ->
            val active = vehicle.id == selected.id
            OutlinedCard(onClick = { select(vehicle) }, modifier = Modifier.fillMaxWidth(),
                colors = dashboardCardColors(),
                border = androidx.compose.foundation.BorderStroke(1.dp,
                    if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.padding(LoggerSpace.medium)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                        DashboardIcon(Icons.Default.Home)
                        Column(Modifier.weight(1f)) {
                            Text(vehicle.name, style = MaterialTheme.typography.titleLarge)
                            if (vehicle.description.isNotBlank()) Text(vehicle.description,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (active) Icon(Icons.Default.CheckCircle, "Selecionado", tint = MaterialTheme.colorScheme.primary)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { editingId = vehicle.id }) { Text("Editar") }
                        if (!active) TextButton(onClick = { select(vehicle) }) { Text("Selecionar") }
                    }
                }
            }
        }
    }
    editingId?.let { id ->
        var name by rememberSaveable(id) { mutableStateOf(editing?.name.orEmpty()) }
        var description by rememberSaveable(id) { mutableStateOf(editing?.description.orEmpty()) }
        LoggerDialog(if (editing == null) "Adicionar veículo" else "Editar veículo",
            "Perfil usado no painel e no histórico", "Veículos", { editingId = null }) {
                Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    OutlinedTextField(name, { if (it.length <= 60) name = it }, Modifier.fillMaxWidth(),
                        label = { Text("Nome do veículo") }, singleLine = true)
                    OutlinedTextField(description, { if (it.length <= 90) description = it }, Modifier.fillMaxWidth(),
                        label = { Text("Ano, motor ou observações") }, singleLine = true)
                    Button(enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth(), onClick = {
                        save(VehicleProfile(id, name.trim(), description.trim()))
                        editingId = null
                    }) { Text("Salvar veículo") }
                }
        }
    }
}
