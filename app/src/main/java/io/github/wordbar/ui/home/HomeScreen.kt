package io.github.wordbar.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.StudySessionMode
import io.github.wordbar.ui.components.ActivePulseDot
import io.github.wordbar.ui.components.BounceSurface
import io.github.wordbar.ui.profile.ProfileAvatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlin.math.abs

@Composable
fun HomeScreen(
    container: AppContainer,
    onNavigateToSearch: () -> Unit,
    onNavigateToSettings: () -> Unit,
    preparingStudy: StudySessionMode? = null,
    onStudy: (StudySessionMode) -> Unit,
) {
    val snapshot by container.coordinator.snapshot.collectAsState()
    val settings by container.coordinator.settings.collectAsState()
    val bookProgress by remember(container, settings.dictKey) {
        container.wordRepository.observeActiveBookProgress(settings.dictKey)
    }.collectAsState(initial = null, context = Dispatchers.Default)

    // 首页进度以当前词书为准，临时播放列表的长度不能作为词书总数。
    val unlearnedCount = bookProgress?.unlearnedCount ?: snapshot.activeBookUnlearnedCount
    val learnedCount = bookProgress?.learnedCount ?: snapshot.activeBookLearnedCount

    val activeBook = snapshot.isOverlayRunning && snapshot.playlistTitle == null
    val scroll = rememberScrollState()
    val threshold = with(LocalDensity.current) { 80.dp.toPx() }
    val pull = remember(threshold) { SearchPull(threshold) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .pullToSearch(scroll, pull, onNavigateToSearch),
    ) {
        // 为标题保留顶部空间。小屏幕先压缩间距，
        // 尽可能让两个学习入口同时可见。
        val titleInset = (maxHeight - 440.dp).coerceAtLeast(0.dp) * .42f
        val actionGap = (maxHeight - 320.dp).coerceIn(24.dp, 120.dp)
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 600.dp)
                .fillMaxSize()
                .padding(top = 72.dp)
                .verticalScroll(scroll)
                .padding(top = titleInset, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = bookProgress?.dictName ?: snapshot.dictName,
                fontWeight = FontWeight.SemiBold,
                fontSize = 25.sp,
                lineHeight = 32.sp,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 28.dp),
                overflow = TextOverflow.Ellipsis,
                maxLines = 2,
            )
            Text(
                text = "已学 $learnedCount / ${learnedCount + unlearnedCount}",
                fontSize = 17.sp,
                lineHeight = 24.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
            )
            Box(
                Modifier.fillMaxWidth(.58f).height(4.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
            ) {
                Spacer(
                    Modifier.fillMaxWidth(bookCompletion(learnedCount, unlearnedCount)).height(4.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
            }
            Spacer(Modifier.height(actionGap))
            val learnActive = activeBook && snapshot.sessionMode == StudySessionMode.LEARN
            StudyModeButton(
                label = if (learnActive) "继续学习" else "学习",
                count = unlearnedCount,
                active = learnActive,
                preparing = preparingStudy == StudySessionMode.LEARN,
                onClick = { onStudy(StudySessionMode.LEARN) },
            )

            Spacer(modifier = Modifier.height(14.dp))

            val reviewActive = activeBook && snapshot.sessionMode == StudySessionMode.REVIEW
            StudyModeButton(
                label = if (reviewActive) "继续回顾" else "回顾",
                count = learnedCount,
                active = reviewActive,
                preparing = preparingStudy == StudySessionMode.REVIEW,
                onClick = { onStudy(StudySessionMode.REVIEW) },
            )
        }

        BounceSurface(
            onClick = onNavigateToSettings,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 20.dp, top = 14.dp)
                .size(48.dp)
                .semantics { contentDescription = "用户设置" },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            pressedScale = 0.93f,
        ) {
            ProfileAvatar(container.profilePhoto, settings.userNickname, Modifier.fillMaxSize())
        }
        IconButton(
            onClick = onNavigateToSearch,
            modifier = Modifier.align(Alignment.TopEnd).padding(end = 20.dp, top = 14.dp).size(48.dp),
        ) {
            Icon(Icons.Rounded.Search, contentDescription = "搜索单词", modifier = Modifier.size(26.dp))
        }
        SearchHint(pull, Modifier.align(Alignment.TopCenter))
    }
}

@Composable
private fun Modifier.pullToSearch(
    scroll: ScrollState,
    pull: SearchPull,
    onSearch: () -> Unit,
): Modifier {
    val search by rememberUpdatedState(onSearch)
    val haptics = LocalHapticFeedback.current
    return pointerInput(scroll, pull, haptics) {
        awaitEachGesture {
            val start = awaitFirstDown(pass = PointerEventPass.Initial)
            if (scroll.value != 0 || scroll.isScrollInProgress) return@awaitEachGesture
            var dragging = false
            var signalled = false
            try {
                while (true) {
                    // 只拦截达到手势判定条件的下拉操作。
                    // 点击、横向滑动和向上滚动仍交给子组件。
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                    if (change.id != start.id || change.isConsumed) break
                    val delta = change.position - start.position
                    if (!dragging) {
                        if (!change.pressed) break
                        if (delta.getDistance() < viewConfiguration.touchSlop) continue
                        if (delta.y <= abs(delta.x)) break
                        dragging = true
                    }
                    change.consume()
                    pull.move(delta.y)
                    if (pull.ready && !signalled) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        signalled = true
                    }
                    if (!change.pressed) {
                        if (pull.release()) search()
                        break
                    }
                }
            } finally {
                pull.move(0f)
            }
        }
    }
}

@Composable
private fun SearchHint(pull: SearchPull, modifier: Modifier) {
    val amount by animateFloatAsState(
        targetValue = pull.fraction,
        animationSpec = tween(if (pull.fraction == 0f) 180 else 45),
        label = "home_search_pull",
    )
    if (amount <= 0f) return
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.padding(horizontal = 76.dp, vertical = 16.dp)
            .widthIn(max = 320.dp).fillMaxWidth().height(44.dp)
            .graphicsLayer {
                alpha = amount
                translationY = (amount - 1f) * size.height
            }
            .background(if (pull.ready) colors.primaryContainer else colors.surfaceVariant, CircleShape),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        val color = if (pull.ready) colors.onPrimaryContainer else colors.onSurfaceVariant
        Icon(Icons.Rounded.Search, null, Modifier.size(20.dp), tint = color)
        Spacer(Modifier.width(8.dp))
        Text(if (pull.ready) "松开搜索" else "下拉搜索", color = color, maxLines = 1, fontSize = 15.sp)
    }
}

@Composable
private fun StudyModeButton(
    label: String,
    count: Int,
    active: Boolean,
    preparing: Boolean,
    onClick: () -> Unit,
) {
    val containerColor by animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        animationSpec = tween(durationMillis = 180),
        label = "home_mode_container",
    )
    val borderColor by animateColorAsState(
        targetValue = if (active) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant
        },
        animationSpec = tween(durationMillis = 180),
        label = "home_mode_border",
    )

    BounceSurface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth(0.75f)
            .heightIn(min = 68.dp),
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = BorderStroke(if (active) 1.5.dp else 1.dp, borderColor),
        pressedScale = 0.96f,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (preparing && !active) DelayedStudyProgress(label)
                Text(
                    text = count.toString(),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (active) {
                    Spacer(modifier = Modifier.width(8.dp))
                    ActivePulseDot(color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun DelayedStudyProgress(label: String) {
    // 快速启动时仅显示按压反馈，避免进度圈一闪而过。
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(180)
        visible = true
    }
    if (visible) {
        CircularProgressIndicator(
            Modifier.size(18.dp).semantics { contentDescription = "正在准备$label" },
            strokeWidth = 2.dp,
        )
        Spacer(Modifier.width(10.dp))
    }
}
