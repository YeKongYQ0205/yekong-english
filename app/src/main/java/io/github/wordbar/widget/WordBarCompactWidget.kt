package io.github.wordbar.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import io.github.wordbar.WordBarApplication
import io.github.wordbar.model.Accent
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.ui.theme.ThemePalette

class WordBarCompactWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as WordBarApplication
        app.container.coordinator.ensureInitialized()

        provideContent {
            val snapshot by app.container.coordinator.snapshot.collectAsState()
            val settings by app.container.coordinator.settings.collectAsState()
            CompactWidgetContent(context = context, snapshot = snapshot, settings = settings)
        }
    }
}

@Composable
private fun CompactWidgetContent(
    context: Context,
    snapshot: PlaybackSnapshot,
    settings: DisplaySettings,
) {
    val palette = ThemePalette.resolve(settings.themePreset, context)
    val bgColor = palette.start.copy(alpha = settings.barOpacity.coerceIn(0.65f, 1.0f))
    val word = snapshot.currentWord
    val isFav = snapshot.isCurrentFavorite
    // 把当前拼写随点击参数传出，桌面刷新延迟时也能收藏屏幕上的词。
    val wordParams = if (word != null) {
        actionParametersOf(WidgetActionKeys.WORD_LOWER to word.wordLower)
    } else {
        actionParametersOf()
    }

    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(20.dp)
            .background(bgColor)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WidgetPillButton(text = "‹", onClick = actionRunCallback<PrevWordAction>())

        Spacer(modifier = GlanceModifier.width(6.dp))

        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .clickable(openWidgetWord(context, word?.id)),
        ) {
            if (word == null) {
                Text(
                    text = "选择词书",
                    style = TextStyle(color = ColorProvider(Color.White), fontSize = 14.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            } else {
                val ph = word.primaryPhonetic(preferUk = settings.accent == Accent.UK)
                val header = if (!settings.hidePron && ph.isNotBlank()) "${word.word}  /$ph/" else word.word
                Text(
                    text = header,
                    style = TextStyle(color = ColorProvider(Color.White), fontSize = 15.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
                Text(
                    text = if (settings.maskWidgetMeaning) "点击查看释义" else word.summaryTrans(),
                    style = TextStyle(color = ColorProvider(Color.White.copy(alpha = 0.88f)), fontSize = 12.sp),
                    maxLines = 1,
                )
            }
        }

        Spacer(modifier = GlanceModifier.width(4.dp))

        WidgetPillButton(text = "🔊", onClick = actionRunCallback<SpeakWordAction>())
        Spacer(modifier = GlanceModifier.width(3.dp))
        WidgetPillButton(
            text = if (isFav) "★" else "☆",
            onClick = actionRunCallback<ToggleFavoriteAction>(wordParams),
            textColor = if (isFav) Color(0xFFFFD54F) else Color.White,
        )
        Spacer(modifier = GlanceModifier.width(3.dp))
        WidgetPillButton(text = "›", onClick = actionRunCallback<NextWordAction>())
    }
}

@Composable
internal fun WidgetPillButton(
    text: String,
    onClick: androidx.glance.action.Action,
    textColor: Color = Color.White,
) {
    Box(
        modifier = GlanceModifier
            .cornerRadius(14.dp)
            .background(Color.White.copy(alpha = 0.18f))
            .clickable(onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyle(
                color = ColorProvider(textColor),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
    }
}
