package io.github.wordbar.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.WordEntry
import io.github.wordbar.ui.components.bounceClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 按学习日期倒序展示已学词，可同时筛选多个日期。
 */
@Composable
fun AllLearnedScreen(
    container: AppContainer,
    selectedDates: Set<String>,
    onOpenDateFilter: () -> Unit,
    onClearDateFilter: () -> Unit,
    onBack: () -> Unit,
    onNavigateToWordDetail: (WordEntry) -> Unit,
    onListen: (String, List<WordEntry>) -> Unit,
) {
    // 学习总数变化时重新读取日期分组，使当前筛选也能反映新增记录。
    val totalLearnedSignal by remember(container) {
        container.wordRepository.observeLearnedWordCount()
    }.collectAsState(initial = null, context = Dispatchers.Default)

    val today = rememberCurrentLocalDate()
    var learnedPairs by remember(selectedDates) { mutableStateOf<List<Pair<String, WordEntry>>>(emptyList()) }
    var isLoading by remember(selectedDates) { mutableStateOf(true) }

    LaunchedEffect(container, selectedDates, totalLearnedSignal) {
        if (totalLearnedSignal == null) return@LaunchedEffect
        isLoading = true
        learnedPairs = withContext(Dispatchers.IO) {
            container.wordRepository.getLearnedWordsByDates(selectedDates.takeIf { it.isNotEmpty() })
        }
        isLoading = false
    }

    val sections = remember(learnedPairs, today) {
        buildLearnedDateSections(pairs = learnedPairs, today = today)
    }

    val source = if (selectedDates.isEmpty()) "全部已学" else "全部已学 · 已选 ${selectedDates.size} 天"
    LibraryWordList(
        container = container,
        title = "全部已学",
        sections = sections,
        onListen = if (isLoading) null else { words -> onListen(source, words) },
        onBack = onBack,
        onNavigateToWordDetail = onNavigateToWordDetail,
        subHeaderTrailing = {
            val hasFilter = selectedDates.isNotEmpty()
            val shape = RoundedCornerShape(16.dp)
            val border = if (hasFilter) {
                Modifier.border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), shape)
            } else Modifier
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(shape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .then(border)
                        .bounceClickable(pressedScale = 0.94f, onClick = onOpenDateFilter)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (hasFilter) "已选 ${selectedDates.size} 天" else "按日期筛选",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (hasFilter) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .bounceClickable(pressedScale = 0.90f, onClick = onClearDateFilter),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "清除日期筛选",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        },
        emptyText = when {
            isLoading -> ""
            selectedDates.isNotEmpty() -> "所选日期暂无已学单词"
            else -> "暂无已学单词"
        },
    )
}
