package io.github.wordbar.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.ui.graphics.Color
import io.github.wordbar.model.ThemePreset

data class BarThemeColors(
    val start: Color,
    val end: Color,
    val accent: Color,
    val label: String,
)

object ThemePalette {
    val BLUE = BarThemeColors(Color(0xFF3F7BFF), Color(0xFF5F8DFF), Color(0xFF3F7BFF), "晴空蓝")
    val PURPLE = BarThemeColors(Color(0xFF7C4DFF), Color(0xFF9C6DFF), Color(0xFF7C4DFF), "优雅紫")
    val GREEN = BarThemeColors(Color(0xFF0FA968), Color(0xFF2EC284), Color(0xFF0FA968), "青翠绿")
    val ORANGE = BarThemeColors(Color(0xFFF2711C), Color(0xFFFF9A3C), Color(0xFFF2711C), "活力橙")
    val DARK = BarThemeColors(Color(0xFF2B2F3A), Color(0xFF3A4050), Color(0xFF4F8CFF), "暗夜灰")

    fun resolve(preset: ThemePreset, context: Context? = null): BarThemeColors = when (preset) {
        ThemePreset.BLUE -> BLUE
        ThemePreset.PURPLE -> PURPLE
        ThemePreset.GREEN -> GREEN
        ThemePreset.ORANGE -> ORANGE
        ThemePreset.DARK -> DARK
        // 动态配色依赖系统版本和上下文，预览及旧系统仍需可用的固定配色。
        ThemePreset.DYNAMIC -> {
            if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val dyn = dynamicDarkColorScheme(context)
                BarThemeColors(
                    start = dyn.primaryContainer,
                    end = dyn.tertiaryContainer,
                    accent = dyn.primary,
                    label = "跟随系统",
                )
            } else {
                BLUE.copy(label = "跟随系统")
            }
        }
    }
}
