package br.redlogger

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
internal fun DdtExplorer(key: String, open: suspend (String) -> DdtReader) {
    var show by remember(key) { mutableStateOf(false) }
    TextButton(onClick = { show = true }) { Text("Examinar leituras DDT") }
    if (!show) return
    var reader by remember(key) { mutableStateOf<DdtReader?>(null) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<DdtRead?>(null) }
    var decimalRaw by remember(selected) { mutableStateOf(false) }
    var input by remember(selected) { mutableStateOf("") }
    var readings by remember(selected, input, decimalRaw) { mutableStateOf<List<DdtReading>>(emptyList()) }
    var decodeError by remember(selected, input) { mutableStateOf<String?>(null) }
    LaunchedEffect(key) {
        try { reader = open(key) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (e: Exception) { error = e.message ?: "Falha ao abrir a definição" }
    }
    AlertDialog(onDismissRequest = { show = false },
        title = { Text(selected?.name ?: "Leituras DDT offline") },
        text = {
            val request = selected
            if (request != null) {
                Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    TechnicalText("Requisição ${request.requestHex}")
                    DdtItemHelp(request.name, DdtItemRole.Capture)
                    FilterChip(decimalRaw, { decimalRaw = !decimalRaw }, label = { Text("Decimal bruto") })
                    OutlinedTextField(value = input, onValueChange = { if (it.length <= 12000) input = it },
                        label = { Text("Resposta hexadecimal capturada") }, minLines = 2, maxLines = 3)
                    Button(onClick = {
                        runCatching { checkNotNull(reader).decode(request, input, decimalRaw) }
                            .onSuccess { readings = it; decodeError = null }
                            .onFailure { decodeError = it.message; readings = emptyList() }
                    }, enabled = input.isNotBlank()) { Text("Decodificar") }
                    decodeError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    LazyColumn(Modifier.heightIn(max = 220.dp)) {
                        items(readings) { reading ->
                            Text(reading.name)
                            DdtItemHelp(reading.name, DdtItemRole.Parameter, reader?.fieldComment(reading.name))
                            TechnicalText(reading.value?.let { formatMeasurement(it, reading.unit,
                                isOxygenVoltageField("${reading.name} ${reader?.fieldComment(reading.name).orEmpty()}", reading.unit)) }
                                ?: "Indisponível")
                            HorizontalDivider()
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(LoggerSpace.small)) {
                    if (reader == null) Text(error ?: "Carregando definição…") else {
                        OutlinedTextField(value = query, onValueChange = { query = it },
                            label = { Text("Buscar por nome ou requisição") }, singleLine = true)
                        val choices = remember(reader, query) { reader?.reads.orEmpty().filter {
                            it.name.contains(query.trim(), true) || it.requestHex.contains(query.trim(), true)
                        } }
                        Text("${choices.size} leituras encontradas")
                        LazyColumn(Modifier.heightIn(max = 280.dp)) {
                            items(choices) { read ->
                                TextButton(onClick = { selected = read }) {
                                    Text("${read.requestHex} · ${read.name}")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { show = false }) { Text("Fechar") } },
        dismissButton = { if (selected != null) TextButton(onClick = { selected = null }) { Text("Voltar") } })
}

@Composable
internal fun SessionStatistics(review: SessionReview, baseline: Pair<SavedSession, SessionReview>?) {
    var detail by remember(review) { mutableStateOf(false) }
    Text("Duração · ${review.durationMs / 1000} s")
    if (baseline != null) {
        Text("Referência · ${sessionDate.format(baseline.first.updatedAt)} · ${baseline.second.source}")
        if (baseline.second.source != review.source) Text("As sessões têm origens diferentes.")
    }
    TextButton(onClick = { detail = !detail }) {
        Text(if (detail) "Ocultar estatísticas" else "Ver estatísticas da sessão")
    }
    if (!detail) return
    for (signal in signals) {
        val current = review.statistics[signal.pid]
        val previous = baseline?.second?.statistics?.get(signal.pid)
        if (current == null && previous == null) continue
        HorizontalDivider()
        val oxygen = signal.isOxygenVoltage()
        fun shown(value: Double?) = if (oxygen && value != null) formatMillivolts(value * 1000) else formatted(value)
        val unit = if (oxygen) "mV" else signal.definition.unit
        Text("${signal.name} · $unit", style = MaterialTheme.typography.titleSmall)
        if (current != null) {
            TechnicalText("Mín. ${shown(current.minimum)}   Méd. ${shown(current.average)}   Máx. ${shown(current.maximum)}")
            Text("${current.valid} válidas · ${current.invalid} indisponíveis")
        } else Text("Sinal ausente nesta sessão")
        if (baseline != null) {
            val now = current?.average
            val before = previous?.average
            val delta = if (now != null && before != null) now - before else null
            TechnicalText("Média ref. ${shown(before)}   Dif. ${shown(delta)}")
        }
    }
}

private fun formatted(value: Double?): String =
    value?.let { String.format(Locale.getDefault(), "%.2f", it) } ?: "—"

