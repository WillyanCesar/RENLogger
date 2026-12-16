package br.redlogger

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun LoggerTabs(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { index, label ->
            SegmentedButton(selected = selected == index, onClick = { select(index) },
                shape = SegmentedButtonDefaults.itemShape(index, labels.size), icon = {}) {
                Text(label)
            }
        }
    }
}

@Composable
internal fun LoggerStatus(label: String, positive: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val tint = if (positive) colors.tertiary else colors.onSurfaceVariant
    Surface(shape = CircleShape, color = colors.surfaceContainer) {
        Row(Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(6.dp).background(tint, CircleShape))
            Text(label, color = tint, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
internal fun LoggerCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(content = content)
    }
}

@Composable
internal fun LoggerNotice(title: String, detail: String) {
    LoggerCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(LoggerSpace.medium), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun LoggerRow(title: String, subtitle: String = "", value: String? = null, open: (() -> Unit)? = null) {
    val content: @Composable () -> Unit = {
        ListItem(headlineContent = { Text(title, fontWeight = FontWeight.SemiBold) },
            supportingContent = subtitle.takeIf(String::isNotBlank)?.let { text -> { Text(text) } },
            trailingContent = when {
                value != null -> {{ Text(value, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }}
                open != null -> {{ Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.primary) }}
                else -> null
            }, colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer))
    }
    if (open == null) LoggerCard(Modifier.fillMaxWidth()) { content() }
    else OutlinedCard(onClick = open, modifier = Modifier.fillMaxWidth(), colors = dashboardCardColors()) { content() }
}

@Composable
internal fun LoggerDialog(title: String, subtitle: String, backLabel: String, close: () -> Unit,
    status: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 900.dp).fillMaxSize().padding(horizontal = LoggerSpace.large)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = close, contentPadding = PaddingValues(end = 8.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar")
                            Spacer(Modifier.width(8.dp))
                            Text(backLabel)
                        }
                        if (status != null) LoggerStatus(status, status == "Conectado")
                    }
                    ScreenHeading(title, subtitle)
                    Spacer(Modifier.height(LoggerSpace.medium))
                    content()
                }
            }
        }
    }
}
