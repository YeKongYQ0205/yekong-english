package io.github.wordbar.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import io.github.wordbar.model.ThemeMode

internal val MinimalDarkColorScheme = darkColorScheme(
    primary = Color(0xFF3A95EC),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF16293D),
    onPrimaryContainer = Color(0xFF8CC4F8),
    secondary = Color(0xFF8E97A8),
    onSecondary = Color(0xFF0B0D10),
    background = Color(0xFF0B0D10),
    onBackground = Color(0xFFF2F4F8),
    surface = Color(0xFF15181E),
    onSurface = Color(0xFFF2F4F8),
    surfaceVariant = Color(0xFF1E222B),
    onSurfaceVariant = Color(0xFF8E97A8),
    surfaceContainerLowest = Color(0xFF0B0D10),
    surfaceContainerLow = Color(0xFF111419),
    surfaceContainer = Color(0xFF15181E),
    surfaceContainerHigh = Color(0xFF1A1E26),
    surfaceContainerHighest = Color(0xFF1E222B),
    outline = Color(0xFF343A47),
    outlineVariant = Color(0xFF262B35),
    error = Color(0xFFE55353),
    onError = Color.White,
)

internal val MinimalLightColorScheme = lightColorScheme(
    primary = Color(0xFF1F7AE0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6F0FC),
    onPrimaryContainer = Color(0xFF1657A8),
    secondary = Color(0xFF646E7F),
    onSecondary = Color.White,
    background = Color(0xFFF6F7F9),
    onBackground = Color(0xFF14181F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF14181F),
    surfaceVariant = Color(0xFFECEFF4),
    onSurfaceVariant = Color(0xFF646E7F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF9FAFC),
    surfaceContainerHigh = Color(0xFFF3F5F8),
    surfaceContainerHighest = Color(0xFFECEFF4),
    outline = Color(0xFFD0D6E0),
    outlineVariant = Color(0xFFE3E7EE),
    error = Color(0xFFD93B3B),
    onError = Color.White,
)

/**
 * 结合 [themeMode] 和 [systemDark] 判断是否使用深色模式。
 */
fun resolveDarkTheme(themeMode: ThemeMode, systemDark: Boolean): Boolean = when (themeMode) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun WordBarTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    // 深浅模式和配色预设分别决定明暗及主色，跟随系统时需响应配置变化。
    val isDark = resolveDarkTheme(themeMode = themeMode, systemDark = isSystemInDarkTheme())
    MaterialTheme(
        colorScheme = if (isDark) MinimalDarkColorScheme else MinimalLightColorScheme,
        content = content,
    )
}
