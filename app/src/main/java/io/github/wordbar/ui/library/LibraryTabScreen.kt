package io.github.wordbar.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.di.AppContainer
import io.github.wordbar.ui.components.BounceSurface
import io.github.wordbar.ui.components.bounceClickable
import io.github.wordbar.ui.stats.DictPickerSheet
import kotlinx.coroutines.Dispatchers

private val TealIconTint = Color(0xFF14B8A6)
private val AmberIconTint = Color(0xFFD4921D)
private val EmeraldIconTint = Color(0xFF22A06B)

/**
 * 词库页汇集在学词书、已学记录和单词本入口。
 */
@Composable
fun LibraryTabScreen(
    container: AppContainer,
    onOpenActiveBook: () -> Unit,
    onOpenRecentLearned: () -> Unit,
    onOpenAllLearned: () -> Unit,
    onOpenWordbooks: () -> Unit,
) {
    val settings by container.coordinator.settings.collectAsState()
    val snapshot by container.coordinator.snapshot.collectAsState()

    val activeBookProgress by remember(container, settings.dictKey) {
        container.wordRepository.observeActiveBookProgress(settings.dictKey)
    }.collectAsState(initial = null, context = Dispatchers.Default)
    var showDictPicker by rememberSaveable { mutableStateOf(false) }
    val activeBookTotal = activeBookProgress?.totalCount ?: snapshot.activeBookTotalCount

    // 近日已学按本地日历日统计，跨天时同步刷新入口数量。
    val today = rememberCurrentLocalDate()
    val recentDateKeys = remember(today) { recentThreeDateKeys(today).toSet() }
    val recent3DayCount by remember(container, recentDateKeys) {
        container.wordRepository.observeRecentLearnedCount(recentDateKeys)
    }.collectAsState(initial = 0, context = Dispatchers.Default)

    val totalLearnedCount by remember(container) {
        container.wordRepository.observeLearnedWordCount()
    }.collectAsState(initial = 0, context = Dispatchers.Default)

    val wordbookCount by remember(container) {
        container.wordRepository.observeWordbookCount()
    }.collectAsState(initial = 1)

    val cardShape = RoundedCornerShape(18.dp)
    val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = cardShape,
            color = MaterialTheme.colorScheme.surface,
            border = cardBorder,
        ) {
            Column {
                Box(Modifier.fillMaxWidth().bounceClickable(pressedScale = 0.985f, onClick = onOpenActiveBook)) {
                    LibraryEntryRowContent(
                        icon = Icons.AutoMirrored.Rounded.MenuBook,
                        iconTint = TealIconTint,
                        iconBackground = TealIconTint.copy(alpha = 0.14f),
                        title = "在学词书",
                        trailingCount = "$activeBookTotal 词",
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 18.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bounceClickable(pressedScale = 0.985f) { showDictPicker = true }
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = activeBookProgress?.dictName ?: snapshot.dictName,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                    )
                    Text(
                        text = "换本词书",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = cardShape,
            color = MaterialTheme.colorScheme.surface,
            border = cardBorder,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bounceClickable(pressedScale = 0.985f, onClick = onOpenRecentLearned),
                ) {
                    LibraryEntryRowContent(
                        icon = Icons.Rounded.DateRange,
                        iconTint = AmberIconTint,
                        iconBackground = AmberIconTint.copy(alpha = 0.15f),
                        title = "近日已学",
                        trailingCount = "$recent3DayCount 词",
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.padding(start = 68.dp, end = 18.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bounceClickable(pressedScale = 0.985f, onClick = onOpenAllLearned),
                ) {
                    LibraryEntryRowContent(
                        icon = Icons.Rounded.CheckCircleOutline,
                        iconTint = EmeraldIconTint,
                        iconBackground = EmeraldIconTint.copy(alpha = 0.14f),
                        title = "全部已学",
                        trailingCount = "$totalLearnedCount 词",
                    )
                }
            }
        }

        val primaryColor = MaterialTheme.colorScheme.primary
        BounceSurface(
            onClick = onOpenWordbooks,
            modifier = Modifier.fillMaxWidth(),
            shape = cardShape,
            color = MaterialTheme.colorScheme.surface,
            border = cardBorder,
            pressedScale = 0.98f,
            contentAlignment = Alignment.CenterStart,
        ) {
            LibraryEntryRowContent(
                icon = Icons.Rounded.Bookmarks,
                iconTint = primaryColor,
                iconBackground = primaryColor.copy(alpha = 0.14f),
                title = "单词本",
                trailingCount = "$wordbookCount 本",
            )
        }
    }
    if (showDictPicker) {
        DictPickerSheet(
            container = container,
            activeDictKey = settings.dictKey,
            onDismiss = { showDictPicker = false },
        )
    }
}

@Composable
private fun LibraryEntryRowContent(
    icon: ImageVector,
    iconTint: Color,
    iconBackground: Color,
    title: String,
    trailingCount: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconBackground),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = trailingCount,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.size(20.dp),
        )
    }
}
