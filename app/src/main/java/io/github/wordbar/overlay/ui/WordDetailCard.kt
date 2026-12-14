package io.github.wordbar.overlay.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.model.Accent
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlaybackSnapshot

@Composable
fun WordDetailCard(
    snapshot: PlaybackSnapshot,
    settings: DisplaySettings,
    onSpeak: (Accent) -> Unit,
    onSpeakText: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val word = snapshot.currentWord ?: return
    val isFav = snapshot.isCurrentFavorite

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "已复制：$label", Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(12.dp, RoundedCornerShape(16.dp), clip = false)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xF51E222C))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        // 标题区显示单词、复制按钮和当前队列位置。
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = word.word,
                color = Color(0xFFEEF1F6),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = "复制单词",
                tint = Color(0xFF98A2B8),
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        val ph = word.primaryPhonetic(settings.accent == Accent.UK)
                        val body = buildString {
                            append(word.word)
                            if (ph.isNotBlank()) append(" /$ph/")
                            // 复制时附上释义摘要，与下方逐行展示的完整释义分开处理。
                            val tr = word.summaryTrans()
                            if (tr.isNotBlank()) append(" $tr")
                        }
                        copyToClipboard(word.word, body)
                    }
                    .padding(2.dp),
            )
            if (snapshot.queueTotal > 0) {
                Text(
                    text = "${snapshot.queueIndex}/${snapshot.queueTotal}",
                    color = Color(0xFF8B95AA),
                    fontSize = 11.sp,
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val us = if (settings.hidePron) "" else word.usPhonetic
            val uk = if (settings.hidePron) "" else word.ukPhonetic
            PhoneticChip(if (us.isNotBlank()) "US /$us/" else "美音") { onSpeak(Accent.US) }
            PhoneticChip(if (uk.isNotBlank()) "UK /$uk/" else "英音") { onSpeak(Accent.UK) }
        }

        // 按词性列出完整释义，词书提供例句或真题时一并展示。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (tr in word.trans) {
                Row(verticalAlignment = Alignment.Top) {
                    if (tr.pos.isNotBlank()) {
                        Text(
                            text = "${tr.pos}.",
                            color = Color(0xFF7FB4FF),
                            fontSize = 12.sp,
                            fontStyle = FontStyle.Italic,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(end = 6.dp, top = 1.dp),
                        )
                    }
                    Text(
                        text = tr.tran,
                        color = Color(0xFFE5EAF4),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            }

            for (s in word.sentences) {
                SentenceBlock(
                    en = s.en,
                    sub = s.cn,
                    isExam = false,
                    onSpeak = { onSpeakText(s.en) },
                    onCopy = { copyToClipboard("例句", if (s.cn.isNotBlank()) "${s.en}\n${s.cn}" else s.en) },
                )
            }

            for (ex in word.exams) {
                SentenceBlock(
                    en = ex.en,
                    sub = if (ex.src.isNotBlank()) "真题 · ${ex.src}" else "真题例句",
                    isExam = true,
                    onSpeak = { onSpeakText(ex.en) },
                    onCopy = { copyToClipboard("真题例句", ex.en) },
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 上一词、收藏和下一词共用一行操作区。
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CardActionPill(
                label = "上一词",
                icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                bg = Color(0x1FFFFFFF),
                fg = Color(0xFFD5DCE8),
                onClick = onPrev,
                modifier = Modifier.weight(1f),
            )
            CardActionPill(
                label = if (isFav) "已藏" else "收藏",
                icon = if (isFav) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                bg = if (isFav) Color(0x40FFD54F) else Color(0x1FFFFFFF),
                fg = if (isFav) Color(0xFFFFE082) else Color(0xFFD5DCE8),
                onClick = onToggleFavorite,
                modifier = Modifier.weight(1f),
            )
            CardActionPill(
                label = "下一词",
                icon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                bg = Color(0x1FFFFFFF),
                fg = Color(0xFFD5DCE8),
                onClick = onNext,
                modifier = Modifier.weight(1f),
                iconAfter = true,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // 底部显示词书名、今日学习与回顾数量，以及设置入口。
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${snapshot.dictName} · 今日学习 ${snapshot.todayLearned} · 回顾 ${snapshot.todayReviewed}",
                color = Color(0xFF7B8499),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "设置",
                    tint = Color(0xFF98A2B8),
                    modifier = Modifier.size(13.dp),
                )
                Spacer(modifier = Modifier.width(3.dp))
                Text("设置", color = Color(0xFF98A2B8), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun PhoneticChip(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = Color(0xFFBCC5D8), fontSize = 11.5.sp)
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
            contentDescription = "发音",
            tint = Color(0xFF7FB4FF),
            modifier = Modifier.size(13.dp),
        )
    }
}

@Composable
private fun SentenceBlock(
    en: String,
    sub: String,
    isExam: Boolean,
    onSpeak: () -> Unit,
    onCopy: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .clickable(onClick = onSpeak)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(if (isExam) Color(0xFF7FB4FF) else Color(0xFF5F8DFF)),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = en,
                color = Color(0xFFDDE4F0),
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            if (sub.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = sub,
                    color = if (isExam) Color(0xFF7FB4FF) else Color(0xFF98A2B8),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                )
            }
        }
        Spacer(modifier = Modifier.width(6.dp))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                contentDescription = "朗读例句",
                tint = Color(0xFF7FB4FF),
                modifier = Modifier
                    .size(16.dp)
                    .clickable(onClick = onSpeak),
            )
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = "复制例句",
                tint = Color(0xFF8B95AA),
                modifier = Modifier
                    .size(14.dp)
                    .clickable(onClick = onCopy),
            )
        }
    }
}

@Composable
private fun CardActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    bg: Color,
    fg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconAfter: Boolean = false,
) {
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(bg)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!iconAfter) {
            Icon(imageVector = icon, contentDescription = label, tint = fg, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(4.dp))
        }
        Text(text = label, color = fg, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        if (iconAfter) {
            Spacer(modifier = Modifier.width(4.dp))
            Icon(imageVector = icon, contentDescription = label, tint = fg, modifier = Modifier.size(15.dp))
        }
    }
}
