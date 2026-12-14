package io.github.wordbar.widget

import android.content.Context
import android.content.Intent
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
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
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
import io.github.wordbar.ui.MainActivity
import io.github.wordbar.ui.theme.ThemePalette

class WordBarCardWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as WordBarApplication
        app.container.coordinator.ensureInitialized()

        provideContent {
            val snapshot by app.container.coordinator.snapshot.collectAsState()
            val settings by app.container.coordinator.settings.collectAsState()
            CardWidgetContent(context = context, snapshot = snapshot, settings = settings)
        }
    }
}

@Composable
private fun CardWidgetContent(
    context: Context,
    snapshot: PlaybackSnapshot,
    settings: DisplaySettings,
) {
    val palette = ThemePalette.resolve(settings.themePreset, context)
    val bgColor = palette.start.copy(alpha = settings.barOpacity.coerceIn(0.75f, 1.0f))
    val word = snapshot.currentWord
    val isFav = snapshot.isCurrentFavorite
    // 收藏操作绑定渲染时的单词，避免点击时队列已经切到下一词。
    val wordParams = if (word != null) {
        actionParametersOf(WidgetActionKeys.WORD_LOWER to word.wordLower)
    } else {
        actionParametersOf()
    }
    val openSettingsIntent = Intent(context, MainActivity::class.java).apply {
        action = MainActivity.ACTION_OPEN_SETTINGS
    }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .background(bgColor)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        // 词卡顶部信息区。
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${snapshot.dictName} · 今日学 ${snapshot.todayLearned} · 顾 ${snapshot.todayReviewed}",
                style = TextStyle(
                    color = ColorProvider(Color.White.copy(alpha = 0.80f)),
                    fontSize = 11.sp,
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
            WidgetPillButton(
                text = if (isFav) "★" else "☆",
                onClick = actionRunCallback<ToggleFavoriteAction>(wordParams),
                textColor = if (isFav) Color(0xFFFFD54F) else Color.White,
            )
            Spacer(modifier = GlanceModifier.width(4.dp))
            WidgetPillButton(text = "🔊", onClick = actionRunCallback<SpeakWordAction>())
            Spacer(modifier = GlanceModifier.width(4.dp))
            WidgetPillButton(text = "⚙", onClick = actionStartActivity(openSettingsIntent))
        }

        Spacer(modifier = GlanceModifier.height(6.dp))

        // 词卡正文区。
        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .defaultWeight()
                .clickable(openWidgetWord(context, word?.id)),
        ) {
            if (word == null) {
                Text(
                    text = "当前词库为空",
                    style = TextStyle(color = ColorProvider(Color.White), fontSize = 18.sp, fontWeight = FontWeight.Bold),
                )
                Text(
                    text = "轻点打开应用选择或导入词库",
                    style = TextStyle(color = ColorProvider(Color.White.copy(alpha = 0.85f)), fontSize = 12.sp),
                )
            } else {
                val ph = word.primaryPhonetic(preferUk = settings.accent == Accent.UK)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = word.word,
                        style = TextStyle(color = ColorProvider(Color.White), fontSize = 21.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                    if (!settings.hidePron && ph.isNotBlank()) {
                        Spacer(modifier = GlanceModifier.width(8.dp))
                        Text(
                            text = "/$ph/",
                            style = TextStyle(color = ColorProvider(Color.White.copy(alpha = 0.80f)), fontSize = 12.sp),
                            maxLines = 1,
                        )
                    }
                }
                Spacer(modifier = GlanceModifier.height(3.dp))
                Text(
                    text = if (settings.maskWidgetMeaning) "自测模式：轻点打开应用查看释义" else word.summaryTrans(),
                    style = TextStyle(color = ColorProvider(Color.White.copy(alpha = 0.96f)), fontSize = 13.5.sp),
                    maxLines = 2,
                )
                val previewSent = word.sentences.firstOrNull()?.en ?: word.exams.firstOrNull()?.en
                if (!settings.maskWidgetMeaning && !previewSent.isNullOrBlank()) {
                    Spacer(modifier = GlanceModifier.height(4.dp))
                    Text(
                        text = previewSent,
                        style = TextStyle(color = ColorProvider(Color.White.copy(alpha = 0.76f)), fontSize = 11.5.sp),
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(modifier = GlanceModifier.height(6.dp))

        // 底部提供上一词、收藏和下一词操作。
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CardFooterPill(
                text = "‹ 上一词",
                onClick = actionRunCallback<PrevWordAction>(),
                modifier = GlanceModifier.defaultWeight(),
            )
            Spacer(modifier = GlanceModifier.width(5.dp))
            CardFooterPill(
                text = if (isFav) "★ 已收藏" else "☆ 收藏",
                onClick = actionRunCallback<ToggleFavoriteAction>(wordParams),
                modifier = GlanceModifier.defaultWeight(),
                backgroundColor = if (isFav) Color(0xFFFFD54F).copy(alpha = 0.25f) else Color.White.copy(alpha = 0.20f),
                textColor = if (isFav) Color(0xFFFFE082) else Color.White,
            )
            Spacer(modifier = GlanceModifier.width(5.dp))
            CardFooterPill(
                text = "下一词 ›",
                onClick = actionRunCallback<NextWordAction>(),
                modifier = GlanceModifier.defaultWeight(),
            )
        }
    }
}

@Composable
private fun CardFooterPill(
    text: String,
    onClick: androidx.glance.action.Action,
    modifier: GlanceModifier = GlanceModifier,
    backgroundColor: Color = Color.White.copy(alpha = 0.20f),
    textColor: Color = Color.White,
) {
    Box(
        modifier = modifier
            .cornerRadius(14.dp)
            .background(backgroundColor)
            .clickable(onClick)
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyle(
                color = ColorProvider(textColor),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            ),
            maxLines = 1,
        )
    }
}
