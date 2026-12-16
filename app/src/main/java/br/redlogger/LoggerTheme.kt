package br.redlogger

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

internal enum class ThemeMode(val label: String) { Dark("Escuro"), Light("Claro"), System("Android") }

private val dark = darkColorScheme(
    background = Color(0xFF080D16), surface = Color(0xFF111827),
    surfaceContainer = Color(0xFF162132), surfaceContainerHigh = Color(0xFF1E293B),
    outlineVariant = Color(0xFF2D3A4F), primary = Color(0xFF60A5FA),
    primaryContainer = Color(0xFF183964), onPrimaryContainer = Color(0xFFDCEBFF),
    secondary = Color(0xFF06B6D4), onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9), onSurfaceVariant = Color(0xFF94A3B8),
    error = Color(0xFFEF4444), tertiary = Color(0xFF22C55E)
)
private val light = lightColorScheme(
    background = Color(0xFFF1F5F9), surface = Color.White, surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFE2E8F0), outlineVariant = Color(0xFFCBD5E1),
    primary = Color(0xFF2563EB), primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF173A79), secondary = Color(0xFF08758F),
    onBackground = Color(0xFF0F172A), onSurface = Color(0xFF0F172A),
    onSurfaceVariant = Color(0xFF475569), error = Color(0xFFDC2626), tertiary = Color(0xFF15803D)
)

internal object LoggerSpace {
    val tight = 6.dp
    val small = 10.dp
    val medium = 16.dp
    val large = 24.dp
    val round = 16.dp
    val chart = 182.dp
    val recording = Color(0xFFF43F5E)
}

@Composable
internal fun LoggerTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val isDark = when (mode) {
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
        ThemeMode.System -> isSystemInDarkTheme()
    }
    val defaults = Typography()
    MaterialTheme(colorScheme = if (isDark) dark else light,
        shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp),
            large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(24.dp)),
        typography = defaults.copy(headlineLarge = defaults.headlineLarge.copy(fontWeight = FontWeight.Bold),
            headlineSmall = defaults.headlineSmall.copy(fontWeight = FontWeight.Bold),
            titleMedium = defaults.titleMedium.copy(fontWeight = FontWeight.SemiBold)),
        content = content)
}

@Composable
internal fun TechnicalText(value: String) {
    Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
}
