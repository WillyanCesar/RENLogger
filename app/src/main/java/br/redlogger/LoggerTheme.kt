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
    background = Color(0xFF101113), surface = Color(0xFF18191C),
    surfaceContainerLow = Color(0xFF17181B), surfaceContainer = Color(0xFF202124),
    surfaceContainerHigh = Color(0xFF292A2E), surfaceContainerHighest = Color(0xFF35363A),
    outline = Color(0xFF88898D), outlineVariant = Color(0xFF45464A),
    primary = Color(0xFFFFC900), onPrimary = Color(0xFF1C1700),
    primaryContainer = Color(0xFF483800), onPrimaryContainer = Color(0xFFFFE180),
    secondary = Color(0xFFE2C16D), onSecondary = Color(0xFF211900),
    secondaryContainer = Color(0xFF3B321E), onSecondaryContainer = Color(0xFFFFE1A0),
    onBackground = Color(0xFFF6F6F7), onSurface = Color(0xFFF6F6F7),
    onSurfaceVariant = Color(0xFFB7B7BB), surfaceTint = Color(0xFFFFC900),
    error = Color(0xFFFF9B95), tertiary = Color(0xFF76D996)
)
private val light = lightColorScheme(
    background = Color(0xFFF6F5F2), surface = Color.White, surfaceContainer = Color(0xFFFFFEFC),
    surfaceContainerHigh = Color(0xFFF1EEE8), outline = Color(0xFF76736B), outlineVariant = Color(0xFFD1CEC5),
    primary = Color(0xFF705500), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFD84D), onPrimaryContainer = Color(0xFF231B00),
    secondary = Color(0xFF685A38), onSecondary = Color.White,
    secondaryContainer = Color(0xFFF3E3B2), onSecondaryContainer = Color(0xFF28200D),
    onBackground = Color(0xFF1A1B1E), onSurface = Color(0xFF1A1B1E),
    onSurfaceVariant = Color(0xFF514F49), surfaceTint = Color(0xFF705500),
    error = Color(0xFFB3261E), tertiary = Color(0xFF1B713C)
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
