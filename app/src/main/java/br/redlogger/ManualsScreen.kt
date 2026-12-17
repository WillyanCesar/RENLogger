package br.redlogger

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ManualsScreen() {
    val context = LocalContext.current
    val result = remember(context) {
        runCatching { context.assets.open("sandero-manuals.txt").bufferedReader().useLines(::readSanderoManuals) }
    }
    val manuals = result.getOrDefault(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var savedModel by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(savedModel != null && selectedId == null) { savedModel = null }
    val listState = rememberLazyListState()
    LaunchedEffect(savedModel) { listState.scrollToItem(0) }
    val term = remember(query) { diagnosticText(query.trim()) }
    val visible = remember(manuals, term, savedModel) {
        manuals.filter { manual ->
            (savedModel == null || manual.model == savedModel) &&
                diagnosticText("${manual.subtitle} ${manual.name}").contains(term)
        }
    }
    val groups = remember(visible) { visible.groupBy(SanderoManual::model) }
    LazyColumn(Modifier.widthIn(max = 900.dp).fillMaxWidth(), state = listState,
        contentPadding = PaddingValues(LoggerSpace.medium),
        verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
        item { ScreenHeading("Manuais", "Renault Sandero · ${manuals.size} PDFs por modelo") }
        item {
            OutlinedTextField(query, { query = it }, modifier = Modifier.fillMaxWidth(),
                singleLine = true, label = { Text("Buscar modelo, ano ou assunto") })
        }
        if (result.isFailure) item { Text("Não foi possível abrir o catálogo de manuais.") }
        else if (visible.isEmpty()) item { Text("Nenhum manual encontrado.") }
        if (savedModel == null && term.isBlank()) {
            items(groups.entries.toList(), key = { it.key }) { (model, documents) ->
                LoggerRow(model, "${documents.size} PDFs", open = { savedModel = model })
            }
        } else {
            if (savedModel != null) item {
                TextButton(onClick = { savedModel = null }) { Text("Todos os modelos") }
            }
            for ((model, documents) in groups) {
                item(key = "model:$model") { Text(model, style = MaterialTheme.typography.titleMedium) }
                for ((section, entries) in documents.groupBy(SanderoManual::section)) {
                    if (section.isNotBlank()) item(key = "section:$model:$section") {
                        Text(section, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(entries, key = { it.id }) { manual ->
                        LoggerRow(manual.title, "PDF", open = { selectedId = manual.id })
                    }
                }
            }
        }
    }
    manuals.firstOrNull { it.id == selectedId }?.let { manual ->
        key(manual.id) {
            ManualViewer(manual, File(context.cacheDir, "sandero-manuals")) { selectedId = null }
        }
    }
}

private data class ManualPage(val bitmap: Bitmap, val count: Int)

@Composable
private fun ManualViewer(manual: SanderoManual, directory: File, close: () -> Unit) {
    var file by remember { mutableStateOf<File?>(null) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var zoom by rememberSaveable { mutableIntStateOf(1) }
    var retry by remember { mutableIntStateOf(0) }
    var displayed by remember { mutableStateOf<ManualPage?>(null) }
    var pageCount by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var jump by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        error = null
        file = null
        try {
            file = withContext(Dispatchers.IO) { openSanderoManual(directory, manual.id, reload = retry > 0) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "Falha ao baixar o manual."
        }
    }
    LaunchedEffect(file, page, zoom) {
        displayed = null
        val pdf = file ?: return@LaunchedEffect
        error = null
        try {
            val loaded = withContext(Dispatchers.IO) { renderManualPage(pdf, page, zoom) }
            pageCount = loaded.count
            displayed = loaded
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "O PDF não pôde ser lido. Tente baixar novamente."
        }
    }
    LoggerDialog("Manual", manual.subtitle, "Manuais", close) {
        Text(manual.title, style = MaterialTheme.typography.titleMedium)
        val failure = error
        if (failure != null) {
            Text(failure, color = MaterialTheme.colorScheme.error)
            Button(onClick = { retry++ }) { Text("Tentar novamente") }
        } else {
            if (pageCount > 0 && file != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = page > 0, onClick = { page-- }) { Text("Anterior") }
                    TextButton(onClick = { jump = true }) { Text("${page + 1} / $pageCount") }
                    TextButton(enabled = page + 1 < pageCount, onClick = { page++ }) { Text("Próxima") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    TextButton(enabled = zoom > 1, onClick = { zoom-- }) { Text("Reduzir") }
                    TextButton(enabled = zoom < 3, onClick = { zoom++ }) { Text("Ampliar") }
                }
            }
            val frame = displayed
            if (frame == null) {
                Text(if (file == null) "Baixando PDF do Drive…" else "Abrindo página…")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else key(page, zoom) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(bottom = 8.dp)) {
                    val pageWidth = maxWidth * zoom
                    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                        Image(frame.bitmap.asImageBitmap(), "Página ${page + 1} de $pageCount",
                            Modifier.width(pageWidth).aspectRatio(frame.bitmap.width.toFloat() / frame.bitmap.height))
                    }
                }
            }
        }
    }
    if (jump) {
        var target by remember { mutableStateOf((page + 1).toString()) }
        val valid = target.toIntOrNull()?.takeIf { it in 1..pageCount }
        AlertDialog(onDismissRequest = { jump = false }, title = { Text("Ir para página") },
            text = {
                OutlinedTextField(target, { target = it.take(7) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text("Página de 1 a $pageCount") })
            },
            confirmButton = {
                TextButton(enabled = valid != null, onClick = { valid?.let { page = it - 1 }; jump = false }) { Text("Abrir") }
            },
            dismissButton = { TextButton(onClick = { jump = false }) { Text("Cancelar") } })
    }
}

private fun renderManualPage(file: File, index: Int, zoom: Int): ManualPage {
    val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = try { PdfRenderer(descriptor) } catch (failure: Exception) {
        descriptor.close()
        throw failure
    }
    return renderer.use { pdf ->
        require(pdf.pageCount > 0)
        pdf.openPage(index.coerceIn(0, pdf.pageCount - 1)).use { page ->
            val scale = (900.0 * zoom) / maxOf(page.width, page.height)
            val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1),
                (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            ManualPage(bitmap, pdf.pageCount)
        }
    }
}
