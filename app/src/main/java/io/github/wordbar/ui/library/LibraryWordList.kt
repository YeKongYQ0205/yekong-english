package io.github.wordbar.ui.library

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.wordbar.di.AppContainer
import io.github.wordbar.engine.TtsAvailability
import io.github.wordbar.model.Accent
import io.github.wordbar.model.WordEntry
import io.github.wordbar.ui.components.WordListScaffold
import io.github.wordbar.ui.components.WordListSection
import io.github.wordbar.ui.components.WordbookPickerSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
internal fun LibraryWordList(
    container: AppContainer,
    title: String,
    sections: List<WordListSection>,
    onBack: () -> Unit,
    onNavigateToWordDetail: (Long) -> Unit,
    emptyText: String,
    onListen: ((List<WordEntry>) -> Unit)? = null,
    customWordbookId: String? = null,
    titleContent: (@Composable () -> Unit)? = null,
    subHeaderTrailing: (@Composable () -> Unit)? = null,
    extraTopBarAction: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val settings by container.coordinator.settings.collectAsState()
    val favorites by remember(container) {
        container.wordRepository.observeDefaultFavoriteLowers()
    }.collectAsState(initial = emptySet())
    var pickerTarget by remember { mutableStateOf<WordEntry?>(null) }

    WordListScaffold(
        title = title,
        sections = sections,
        onListen = onListen,
        favoriteLowers = favorites,
        preferUk = settings.accent == Accent.UK,
        hidePron = settings.hidePron,
        allStarredOverride = customWordbookId != null,
        onBack = onBack,
        onSpeak = { speakLibraryWord(context, container, it.word) },
        onStarClick = { entry ->
            if (customWordbookId == null) {
                container.appScope.launch { container.coordinator.toggleFavorite(entry.wordLower) }
            } else {
                container.appScope.launch(Dispatchers.IO) {
                    container.wordRepository.removeWordFromWordbook(customWordbookId, entry.wordLower)
                }
            }
        },
        onStarLongClick = { pickerTarget = it },
        onOpenDetail = { onNavigateToWordDetail(it.id) },
        titleContent = titleContent,
        subHeaderTrailing = subHeaderTrailing,
        extraTopBarAction = extraTopBarAction,
        emptyText = emptyText,
    )
    pickerTarget?.let { target ->
        WordbookPickerSheet(
            wordLower = target.wordLower,
            displayWord = target.word,
            container = container,
            onDismiss = { pickerTarget = null },
        )
    }
}

// 语音引擎初始化期间仍可提交点读，由协调器处理等待。
private fun speakLibraryWord(
    context: Context,
    container: AppContainer,
    text: String,
) {
    when (container.speechEngine.availability.value) {
        TtsAvailability.MISSING_ENGLISH_VOICE -> {
            Toast.makeText(context, "缺少英文语音包，请到设置页安装", Toast.LENGTH_SHORT).show()
        }
        TtsAvailability.UNAVAILABLE -> {
            Toast.makeText(context, "当前设备暂不支持系统语音引擎", Toast.LENGTH_SHORT).show()
        }
        TtsAvailability.INITIALIZING, TtsAvailability.READY -> {
            container.coordinator.speakText(text)
        }
    }
}
