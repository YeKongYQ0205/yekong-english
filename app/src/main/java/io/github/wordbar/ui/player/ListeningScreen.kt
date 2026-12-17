package io.github.wordbar.ui.player

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.Accent
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.model.StudySessionMode
import io.github.wordbar.model.WordAnimation
import io.github.wordbar.model.WordChange
import io.github.wordbar.model.WordEntry
import io.github.wordbar.overlay.OverlayWordService
import io.github.wordbar.overlay.resolve
import io.github.wordbar.ui.components.AnimatedStarButton
import io.github.wordbar.ui.components.PlayPauseIcon
import io.github.wordbar.ui.components.SelectionIcon
import io.github.wordbar.ui.components.WordbookPickerSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ListeningScreen(container: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val coordinator = container.coordinator
    val snapshot by coordinator.snapshot.collectAsState()
    val settings by coordinator.settings.collectAsState()
    val frame by container.readingProgress.collectAsState()
    val remaining by container.sleepTimer.remainingMinutes.collectAsState()
    val favorites by remember(container) {
        container.wordRepository.observeDefaultFavoriteLowers()
    }.collectAsState(initial = emptySet())
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    var started by rememberSaveable { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var playlist by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<PlaybackSnapshot?>(null) }
    var picker by remember { mutableStateOf<WordEntry?>(null) }

    fun collapse() {
        if (!leaving) {
            leaving = true
            onBack()
        }
    }

    BackHandler { collapse() }
    LaunchedEffect(snapshot.isOverlayRunning) {
        if (snapshot.isOverlayRunning) {
            started = true
        } else {
            // 页面可能先打开，刚启动的服务随后才发布第一份播放状态。
            if (!started) delay(5_000L)
            if (!coordinator.snapshot.value.isOverlayRunning) collapse()
        }
    }
    LaunchedEffect(snapshot.toastMessage) {
        snapshot.toastMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            coordinator.clearToast()
        }
    }

    val word = snapshot.currentWord
    val revision = snapshot.revision
    val progress = frame?.takeIf { it.revision == revision }?.progress
    var hidden by rememberSaveable { mutableStateOf(false) }
    // 把手动揭晓绑定到当前展示轮次，连续遇到相同拼写也要重新遮挡。
    var peeked by key(revision, word?.id, settings.hideTrans, settings.delayMeaning) {
        rememberSaveable { mutableStateOf(false) }
    }
    val text = remember(word, settings, progress?.revealed, hidden, peeked) {
        word?.listeningContent(settings, progress, hidden, peeked)
    }
    fun reveal() {
        if (text?.canReveal != true || coordinator.snapshot.value.revision != revision) return
        container.revealWindow.reveal(revision)
        peeked = true
    }
    val colors = MaterialTheme.colorScheme
    val muted by container.speechEngine.muted.collectAsState()
    val revealTarget = if (text?.canReveal == true) Modifier.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClickLabel = "揭晓释义",
        onClick = ::reveal,
    ) else Modifier
    Column(
        Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding().then(revealTarget),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = ::collapse) {
                Icon(Icons.Rounded.KeyboardArrowDown, "收起随身听", modifier = Modifier.size(30.dp))
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (muted) "随身听 · 静音" else "随身听", style = MaterialTheme.typography.titleMedium)
                remaining?.let { Text("$it 分钟后停止", color = colors.onSurfaceVariant, fontSize = 13.sp) }
            }
            IconButton(onClick = { options = true }) { Icon(Icons.Rounded.MoreHoriz, "播放设置和停止") }
        }
        Box(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().weight(1f)
                .wordArrival(snapshot, settings),
            contentAlignment = Alignment.Center,
        ) {
            if (word == null || text == null) {
                Text(if (snapshot.isOverlayRunning) "暂无可播放的单词" else "正在准备…")
            } else key(revision) {
                ListeningWord(
                    word = word,
                    content = text,
                    settings = settings,
                    onSpeak = { coordinator.speakText(it, settings.accent) },
                    letter = progress?.letter?.takeIf { settings.highlightLetter },
                    favorite = word.wordLower in favorites,
                    onFavorite = { container.appScope.launch { coordinator.toggleFavorite(word.wordLower) } },
                    onLongPress = { picker = word },
                    onDetail = {
                        val current = coordinator.snapshot.value
                        if (current.currentWord == word && current.revision == revision && current.isOverlayRunning) {
                            detail = current
                            if (!current.isPaused) coordinator.setPaused(true)
                        }
                    },
                )
            }
        }
        PlaybackControls(
            snapshot, settings, text, progress?.fraction ?: 0f,
            onPlaylist = { playlist = true },
            onPrevious = { scope.launch { coordinator.prevWord() } },
            onPlay = coordinator::togglePaused,
            onNext = { scope.launch { coordinator.nextWord(allowAutoSpeak = false) } },
            onToggleMeaning = {
                if (text?.canReveal == true) {
                    reveal()
                    hidden = false
                } else {
                    peeked = false
                    hidden = true
                }
            },
        )
    }

    if (playlist) {
        PlaylistSheet(container, snapshot, settings.playOrder, onDismiss = { playlist = false })
    }
    if (options) {
        ListeningOptions(container, settings, remaining, onDismiss = { options = false }) {
            options = false
            container.sleepTimer.set(null)
            OverlayWordService.stop(context)
            collapse()
        }
    }
    picker?.let { selected ->
        WordbookPickerSheet(selected.wordLower, selected.word, container, onDismiss = { picker = null })
    }
    detail?.let { opened ->
        val selected = opened.currentWord ?: return@let
        LaunchedEffect(snapshot.revision, snapshot.isPaused) {
            val current = coordinator.snapshot.value
            if (!current.isPaused || current.revision != opened.revision) detail = null
        }
        DisposableEffect(opened) {
            onDispose {
                if (opened.shouldResumeAfterDetail(coordinator.snapshot.value)) coordinator.setPaused(false)
            }
        }
        ListeningDetail(selected, settings, coordinator, onDismiss = { detail = null })
    }
}

/** 只让新词入场，立即移除上一轮的释义和可点击区域，避免自测时残留答案。 */
@Composable
internal fun Modifier.wordArrival(snapshot: PlaybackSnapshot, settings: DisplaySettings): Modifier {
    val revision = snapshot.revision
    val first = remember { revision }
    val animation = remember(revision) { settings.animation.resolve(snapshot.change) }
    if (revision == first || animation == WordAnimation.NONE) return this
    val progress = remember(revision) { Animatable(0f) }
    LaunchedEffect(progress) {
        progress.animateTo(1f, tween(settings.animationMs, easing = LinearOutSlowInEasing))
    }
    val direction = if (snapshot.change == WordChange.PREVIOUS) -1 else 1
    return graphicsLayer {
        val remaining = 1f - progress.value
        alpha = progress.value
        when (animation) {
            WordAnimation.HORIZONTAL -> translationX = direction * 32.dp.toPx() * remaining
            WordAnimation.VERTICAL -> translationY = direction * 20.dp.toPx() * remaining
            WordAnimation.SCALE -> {
                scaleX = 1f - .06f * remaining
                scaleY = scaleX
            }
            else -> Unit
        }
    }
}

@Composable
private fun ListeningWord(
    word: WordEntry,
    content: ListeningContent,
    settings: DisplaySettings,
    onSpeak: (String) -> Unit,
    letter: Int?,
    favorite: Boolean,
    onFavorite: () -> Unit,
    onLongPress: () -> Unit,
    onDetail: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gutter = (maxWidth * 0.085f).coerceIn(20.dp, 48.dp)
        val topGap = (maxHeight * 0.12f - 32.dp).coerceIn(0.dp, 72.dp)
        val meaningGap = if (maxHeight < 150.dp) 0.dp else 8.dp
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = gutter),
        ) {
            Column(Modifier.fillMaxWidth().padding(top = topGap)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ListeningHeadword(word.word, letter, onDetail, Modifier.weight(1f))
                    AnimatedStarButton(favorite, onFavorite, onLongPress, Modifier.size(48.dp), iconSize = 28.dp)
                }
                Row(
                    Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "朗读单词") {
                        onSpeak(word.word)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(if (settings.accent == Accent.UK) "英" else "美", color = colors.onSurfaceVariant)
                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = colors.primary, modifier = Modifier.size(20.dp))
                    content.phonetic?.let {
                        Text("/$it/", color = colors.onSurfaceVariant, fontSize = 17.sp)
                    }
                }
                Spacer(Modifier.height(meaningGap))
            }
            val opacity by animateFloatAsState(
                targetValue = if (content.meaning != null) 1f else 0f,
                animationSpec = tween(160),
                label = "definition",
            )
            if (content.canReveal) {
                Text(
                    "轻点查看释义",
                    color = colors.onSurfaceVariant,
                    fontSize = 17.sp,
                    lineHeight = 31.sp,
                )
            } else content.meaning?.let { meaning ->
                val annotated = remember(content) {
                    buildAnnotatedString {
                        append(meaning)
                        val bold = SpanStyle(fontWeight = FontWeight.Bold)
                        content.focusRanges.forEach { addStyle(bold, it.first, it.last + 1) }
                    }
                }
                Text(annotated, Modifier.graphicsLayer {
                    alpha = opacity
                    translationY = (1f - opacity) * 8.dp.toPx()
                }, fontSize = 21.sp, lineHeight = 31.sp)
            }
        }
    }
}

@Composable
private fun ListeningHeadword(word: String, letter: Int?, onDetail: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Bold, fontSize = 46.sp)
    BoxWithConstraints(modifier) {
        val available = constraints.maxWidth
        // 仅在单词或可用宽度变化时调整字号，拼读高亮不影响排版。
        val size = remember(word, available, measurer, style) {
            val naturalWidth = measurer.measure(word, style, softWrap = false).size.width
            if (naturalWidth <= available) 46f
            else (46f * (available - 2) / naturalWidth).coerceAtLeast(26f)
        }
        Text(
            buildAnnotatedString {
                append(word)
                if (letter != null && letter in word.indices) {
                    addStyle(SpanStyle(color = colors.onPrimaryContainer, background = colors.primaryContainer),
                        letter, letter + 1)
                }
            },
            modifier = Modifier.heightIn(min = 54.dp).clickable(onClickLabel = "查看单词详情", onClick = onDetail),
            style = style,
            fontSize = size.sp,
            lineHeight = (size + 8f).sp,
            color = colors.primary,
        )
    }
}

@Composable
private fun PlaybackControls(
    snapshot: PlaybackSnapshot,
    settings: DisplaySettings,
    content: ListeningContent?,
    progress: Float,
    onPlaylist: () -> Unit,
    onPrevious: () -> Unit,
    onPlay: () -> Unit,
    onNext: () -> Unit,
    onToggleMeaning: () -> Unit,
) {
    val enabled = snapshot.isOverlayRunning && snapshot.currentWord != null
    val mode = if (snapshot.sessionMode == StudySessionMode.REVIEW) "回顾" else "学习"
    val compact = LocalWindowInfo.current.containerDpSize.height < 410.dp
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = if (compact) 4.dp else 8.dp)) {
            Text(snapshot.playlistTitle ?: "${snapshot.dictName} · $mode", Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (snapshot.queueTotal > 0) {
                Text(snapshot.positionLabel, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (settings.showProgress) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                trackColor = MaterialTheme.colorScheme.primaryContainer,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = if (compact) 6.dp else 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPlaylist, enabled = enabled) {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, "播放列表")
            }
            IconButton(onClick = onPrevious, enabled = enabled) {
                Icon(Icons.Rounded.SkipPrevious, "上一词", Modifier.size(32.dp))
            }
            FilledIconButton(onClick = onPlay, enabled = enabled, modifier = Modifier.size(68.dp)) {
                PlayPauseIcon(snapshot.isPaused, if (snapshot.isPaused) "播放" else "暂停", Modifier.size(40.dp))
            }
            IconButton(onClick = onNext, enabled = enabled) {
                Icon(Icons.Rounded.SkipNext, "下一词", Modifier.size(32.dp))
            }
            val masked = content?.canReveal == true
            IconButton(onClick = onToggleMeaning, enabled = masked || content?.meaning != null) {
                SelectionIcon(
                    selected = masked,
                    inactiveIcon = Icons.Rounded.VisibilityOff, activeIcon = Icons.Rounded.Visibility,
                    description = if (masked) "显示释义" else "隐藏释义",
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}
