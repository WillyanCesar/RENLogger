package br.redlogger

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile

internal data class CatalogModule(
    val filename: String, val name: String, val group: String,
    val protocol: String, val address: String
)

internal class EcuArchive(private val file: File) {
    fun modules(): List<CatalogModule> = ZipFile(file).use { zip ->
        val index = Json.parseToJsonElement(zip.readEntry("db.json")).jsonObject
        index.mapNotNull { (name, value) ->
            if (!name.endsWith(".json") || zip.getEntry(name) == null) return@mapNotNull null
            val row = value as? JsonObject ?: return@mapNotNull null
            fun field(key: String) = (row[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
            CatalogModule(name, field("ecuname").ifBlank { name.removeSuffix(".json") },
                field("group").ifBlank { "Outros" }, field("protocol"), field("address"))
        }.sortedBy { it.name.lowercase() }.also { require(it.isNotEmpty()) { "Catálogo vazio" } }
    }

    fun entry(name: String): String = ZipFile(file).use { it.readEntry(name) }

    private fun ZipFile.readEntry(name: String): String {
        val entry = getEntry(name) ?: error("Arquivo ausente no pacote: $name")
        val limit = 32 * 1024 * 1024
        require(entry.size in 0..limit.toLong()) { "Arquivo DDT acima do limite de tamanho" }
        return getInputStream(entry).use {
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val size = it.read(buffer)
                if (size < 0) break
                require(output.size() + size <= limit) { "Arquivo DDT acima do limite de tamanho" }
                output.write(buffer, 0, size)
            }
            output.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF")
        }
    }
}

private fun importArchive(context: Context, uri: Uri, destination: File): List<CatalogModule> {
    val staging = File.createTempFile("ecu-", ".zip", context.filesDir)
    try {
        val input = context.contentResolver.openInputStream(uri) ?: error("ZIP indisponível")
        input.use { source -> staging.outputStream().use { source.copyTo(it) } }
        val validated = EcuArchive(staging).modules()
        Files.move(staging.toPath(), destination.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        return validated
    } finally {
        staging.delete()
    }
}

@Composable
internal fun EcuCatalogScreen() {
    val context = LocalContext.current
    val archiveFile = remember(context) { File(context.filesDir, "ecu-catalog.zip") }
    val archive = remember(archiveFile) { EcuArchive(archiveFile) }
    val scope = rememberCoroutineScope()
    var modules by remember { mutableStateOf(emptyList<CatalogModule>()) }
    var selected by remember { mutableStateOf<CatalogModule?>(null) }
    var busy by remember { mutableStateOf(archiveFile.isFile) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var group by remember { mutableStateOf<String?>(null) }
    var groupMenu by remember { mutableStateOf(false) }
    val groups = remember(modules) { modules.map { it.group }.distinct().sorted() }
    val visible = remember(modules, query, group) {
        modules.filter { entry ->
            (group == null || entry.group == group) &&
                listOf(entry.name, entry.filename, entry.group, entry.address, entry.protocol)
                    .any { it.contains(query.trim(), ignoreCase = true) }
        }
    }
    LaunchedEffect(archiveFile) {
        if (!archiveFile.isFile) return@LaunchedEffect
        try {
            modules = withContext(Dispatchers.IO) { archive.modules() }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            error = failure.message
        } finally {
            busy = false
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) {
            busy = true
            error = null
            scope.launch {
                try {
                    modules = withContext(Dispatchers.IO) { importArchive(context, uri, archiveFile) }
                    selected = null
                    group = null
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    error = failure.message ?: "Falha ao importar o catálogo"
                } finally {
                    busy = false
                }
            }
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(LoggerSpace.medium),
        verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)
    ) {
        item {
            Text("Módulos eletrônicos", style = MaterialTheme.typography.headlineSmall)
            Text("Seleção manual • ${modules.size} definições", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream")) },
                enabled = !busy) {
                Text(if (archiveFile.isFile) "Substituir ECU.zip" else "Importar ECU.zip")
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (modules.isNotEmpty()) {
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                    label = { Text("Nome, endereço ou protocolo") }, singleLine = true)
                Box {
                    TextButton(onClick = { groupMenu = true }) { Text(group ?: "Todas as categorias") }
                    DropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                        (listOf(null) + groups).forEach { category ->
                            DropdownMenuItem(text = { Text(category ?: "Todas as categorias") },
                                onClick = { group = category; groupMenu = false })
                        }
                    }
                }
                if (visible.isEmpty()) Text("Nenhum módulo corresponde aos filtros.")
            }
            items(visible, key = { it.filename }) { entry ->
                OutlinedCard(onClick = { selected = entry }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(LoggerSpace.medium)) {
                        Text(entry.group, color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium)
                        Text(entry.name, style = MaterialTheme.typography.titleMedium)
                        TechnicalText(listOf(entry.protocol, entry.address).filter { it.isNotBlank() }.joinToString(" • "))
                    }
                }
            }
        }
    }

    selected?.let { entry ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(entry.name) },
            text = {
                Column {
                    Text("Selecionado manualmente • presença ainda não verificada")
                    for (section in listOf(null, DdtSection.Tests, DdtSection.Resets)) {
                        key(section) {
                            DdtLayoutExplorer(
                                key = entry.filename + ".layout",
                                definition = DdtEntry(entry.filename, entry.group, ecu = entry.name),
                                open = { layout, _ ->
                                    withContext(Dispatchers.IO) {
                                        val definition = Json.parseToJsonElement(archive.entry(entry.filename)).jsonObject
                                        val screens = Json.parseToJsonElement(archive.entry(layout)).jsonObject
                                        DdtWorkspace(parseDdtLayout(screens), DdtReader(definition))
                                    }
                                },
                                connected = false,
                                readLive = { _, _ -> error("Catálogo em modo offline") },
                                section = section
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Fechar") } }
        )
    }
}
