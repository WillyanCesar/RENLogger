package br.redlogger

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.NumberFormat

private fun PlaybackRow.chartValue(): Double? {
    val number = value.value.toDoubleOrNull()?.takeIf { value.valid && it.isFinite() } ?: return null
    return if (oxygenVoltage()) oxygenMillivolts(number, value.unit) else number
}

@Composable
internal fun SessionPlaybackChart(window: PlaybackWindow?, position: Long, duration: Long, seek: (Long) -> Unit) {
    var selected by remember { mutableStateOf<Pair<String, String>?>(null) }
    var menu by remember { mutableStateOf(false) }
    val onSeek by rememberUpdatedState(seek)
    val choices = remember(window) {
        window?.rows.orEmpty().filter { it.chartValue() != null }.distinctBy { it.key }
            .sortedWith(compareBy<PlaybackRow> { !it.oxygenVoltage() }.thenBy { it.value.label })
    }
    val active = if (selected == null) choices.firstOrNull() else choices.firstOrNull { it.key == selected }
    val format = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 3 } }
    LoggerCard(Modifier.fillMaxWidth()) {
    Column(Modifier.fillMaxWidth().padding(LoggerSpace.medium), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box {
            OutlinedButton(onClick = { menu = true }, enabled = choices.isNotEmpty()) {
                Text(active?.let { "${it.value.label} · ${it.key.first}" } ?: "Selecionar sinal",
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DropdownMenu(expanded = menu && choices.isNotEmpty(), onDismissRequest = { menu = false }) {
                choices.forEach { option ->
                    DropdownMenuItem(text = { Text("${option.value.label} · ${option.key.first}") }, onClick = {
                        selected = option.key
                        menu = false
                    })
                }
            }
        }
        if (window == null) return@Column
        if (active == null) {
            Text("Sem amostras numéricas válidas para o sinal neste trecho.")
            return@Column
        }
        val series = remember(window, active.key) { window.rows.filter { it.key == active.key } }
        val values = remember(series) { series.mapNotNull { it.chartValue() } }
        val lowest = values.min()
        val highest = values.max()
        val span = (minOf(window.start + playbackWindowMs, duration) - window.start).coerceAtLeast(1L)
        val line = MaterialTheme.colorScheme.primary
        val grid = MaterialTheme.colorScheme.outlineVariant
        val cursor = MaterialTheme.colorScheme.tertiary
        val marker = MaterialTheme.colorScheme.secondary
        val markers = remember(window) { window.rows.filter { it.event.isNotBlank() } }
        val unit = if (active.oxygenVoltage()) "mV" else active.value.unit
        Text("${format.format(lowest)} a ${format.format(highest)} $unit".trimEnd(),
            style = MaterialTheme.typography.labelMedium)
        Canvas(Modifier.fillMaxWidth().height(120.dp).pointerInput(window.start, span) {
            detectTapGestures { touch ->
                val fraction = (touch.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                onSeek((window.start + (fraction * span).toLong()).coerceAtMost(duration))
            }
        }) {
            fun x(time: Long) = ((time - window.start).toDouble() / span).toFloat().coerceIn(0f, 1f) * size.width
            val top = 6.dp.toPx()
            val bottom = size.height - top
            for (fraction in listOf(0f, .5f, 1f)) {
                val y = top + fraction * (bottom - top)
                drawLine(grid, Offset(0f, y), Offset(size.width, y))
            }
            markers.forEach { drawLine(marker, Offset(x(it.time), top), Offset(x(it.time), bottom)) }
            var previous: Offset? = null
            series.forEach { row ->
                val point = row.chartValue()?.let { v ->
                    val fraction = if (lowest == highest) .5 else (v - lowest) / (highest - lowest)
                    Offset(x(row.time), bottom - fraction.toFloat() * (bottom - top))
                }
                if (point != null) {
                    previous?.let { drawLine(line, it, point, 2.dp.toPx()) }
                    drawCircle(line, 2.dp.toPx(), point)
                }
                previous = point
            }
            drawLine(cursor, Offset(x(position), 0f), Offset(x(position), size.height), 2.dp.toPx())
        }
        Text("${window.start / 1000}s até ${minOf(window.start + playbackWindowMs, duration) / 1000}s · toque no gráfico para navegar",
            style = MaterialTheme.typography.labelMedium)
    }
    }
}
