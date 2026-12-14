package io.github.wordbar.overlay.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import io.github.wordbar.model.WordAnimation
import io.github.wordbar.overlay.resolve
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.engine.ReadingProgress
import io.github.wordbar.engine.ReadingStage
import io.github.wordbar.model.Accent
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.model.WordChange
import io.github.wordbar.model.WordEntry
import io.github.wordbar.overlay.GestureOutcome
import io.github.wordbar.overlay.OverlayGeometry
import io.github.wordbar.ui.theme.ThemePalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun FloatingBarContent(
    snapshot: PlaybackSnapshot,
    settings: DisplaySettings,
    isExpanded: Boolean,
    isScreenInteractive: Boolean,
    onTapBar: () -> Unit,
    onLongPressBar: () -> Unit,
    onSwipeNext: () -> Unit,
    onSwipePrev: () -> Unit,
    onDragStart: () -> Pair<Int, Int>,
    onDragTo: (Int, Int) -> Unit,
    onDragEnd: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToastConsumed: () -> Unit,
    modifier: Modifier = Modifier,
    onReadRawTouch: (() -> Pair<Float, Float>)? = null,
    progress: ReadingProgress = ReadingProgress(),
    onSpeak: (() -> Unit)? = null,
    revealed: Boolean,
    onReveal: () -> Unit,
    muted: Boolean = false,
) {
    val context = LocalContext.current
    val hostView = LocalView.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val viewConfig = LocalViewConfiguration.current
    val gestureScope = rememberCoroutineScope()

    val palette = remember(settings.themePreset) { ThemePalette.resolve(settings.themePreset, context) }
    val alpha = settings.barOpacity.coerceIn(0.5f, 1.0f)
    val gradient = remember(palette, alpha) {
        Brush.linearGradient(
            colors = listOf(
                palette.start.copy(alpha = alpha),
                palette.end.copy(alpha = alpha),
            ),
        )
    }

    val masked = !revealed && (settings.hideTrans || (settings.delayMeaning && !progress.revealed))

    val latestReveal by rememberUpdatedState(onReveal)
    val latestOnTap by rememberUpdatedState(onTapBar)
    val latestOnLongPress by rememberUpdatedState(onLongPressBar)
    val latestOnSwipeNext by rememberUpdatedState(onSwipeNext)
    val latestOnSwipePrev by rememberUpdatedState(onSwipePrev)
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestReadRawTouch by rememberUpdatedState(onReadRawTouch)
    val latestOnDragTo by rememberUpdatedState(onDragTo)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)
    val latestOnSpeak by rememberUpdatedState(onSpeak)
    val latestLockPosition by rememberUpdatedState(settings.lockPosition)
    val latestMasked by rememberUpdatedState(masked)
    val latestTapToSpeak by rememberUpdatedState(settings.tapToSpeak)
    val latestIsExpanded by rememberUpdatedState(isExpanded)

    // 短暂提示到时自动消失。
    LaunchedEffect(snapshot.toastMessage) {
        if (snapshot.toastMessage != null) {
            delay(850L)
            onToastConsumed()
        }
    }

    val swipeThresholdPx = with(density) { 48.dp.toPx() }
    val barHeightDp = with(density) {
        (settings.fontSizeSp + 7).sp.toDp() + (settings.fontSizeSp + 5).sp.toDp() + 20.dp
    }.coerceAtLeast(64.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeightDp)
            .shadow(elevation = 6.dp, shape = RoundedCornerShape(barHeightDp / 2), clip = false)
            .clip(RoundedCornerShape(barHeightDp / 2))
            .background(gradient),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(start = 20.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 文字区域支持点击和拖动，拖动使用屏幕坐标以免窗口漂移。
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(snapshot.revision, settings.hideTrans, settings.delayMeaning) {
                        val touchSlop = viewConfig.touchSlop
                        val loc = IntArray(2)
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val readRaw: (Float, Float) -> Pair<Float, Float> = { localX, localY ->
                                val rawReader = latestReadRawTouch
                                if (rawReader != null) {
                                    rawReader()
                                } else {
                                    hostView.getLocationOnScreen(loc)
                                    Pair(loc[0] + localX, loc[1] + localY)
                                }
                            }
                            val (downRawX, downRawY) = readRaw(down.position.x, down.position.y)
                            val (startWinX, startWinY) = latestOnDragStart()
                            val downTime = System.currentTimeMillis()
                            var dragging = false
                            var longPressed = false
                            var lastRawDx = 0f
                            var lastRawDy = 0f

                            val longPressJob = gestureScope.launch {
                                delay(450L)
                                if (!dragging && kotlin.math.hypot(lastRawDx.toDouble(), lastRawDy.toDouble()) <= touchSlop) {
                                    longPressed = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    latestOnLongPress()
                                }
                            }

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    val (curRawX, curRawY) = readRaw(change.position.x, change.position.y)
                                    val rawDx = curRawX - downRawX
                                    val rawDy = curRawY - downRawY
                                    lastRawDx = rawDx
                                    lastRawDy = rawDy

                                    if (!change.pressed) {
                                        longPressJob.cancel()
                                        change.consume()
                                        if (!longPressed || dragging) {
                                            val duration = System.currentTimeMillis() - downTime
                                            when (
                                                OverlayGeometry.classifyPointerRelease(
                                                    dxPx = rawDx,
                                                    dyPx = rawDy,
                                                    durationMs = duration,
                                                    touchSlopPx = touchSlop,
                                                    swipeThresholdPx = swipeThresholdPx,
                                                    wasDragging = dragging,
                                                )
                                            ) {
                                                GestureOutcome.TAP -> {
                                                    if (latestMasked && !latestIsExpanded) {
                                                        latestReveal()
                                                        if (latestTapToSpeak) latestOnSpeak?.invoke()
                                                    } else {
                                                        latestOnTap()
                                                    }
                                                }
                                                GestureOutcome.SWIPE_NEXT -> {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    latestOnSwipeNext()
                                                }
                                                GestureOutcome.SWIPE_PREV -> {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    latestOnSwipePrev()
                                                }
                                                GestureOutcome.DRAG_END -> {
                                                    if (dragging) {
                                                        val (x, y) = OverlayGeometry.computeDragPosition(
                                                            startWinX, startWinY, downRawX, downRawY, curRawX, curRawY,
                                                        )
                                                        latestOnDragTo(x, y)
                                                        latestOnDragEnd()
                                                    }
                                                }
                                            }
                                        }
                                        break
                                    }

                                    val elapsed = System.currentTimeMillis() - downTime
                                    if (!dragging) {
                                        if (kotlin.math.hypot(rawDx.toDouble(), rawDy.toDouble()) > touchSlop) {
                                            longPressJob.cancel()
                                        }
                                        if (
                                            OverlayGeometry.shouldEnterDrag(
                                                dxPx = rawDx,
                                                dyPx = rawDy,
                                                elapsedMs = elapsed,
                                                touchSlopPx = touchSlop,
                                                startedOnHandle = longPressed,
                                                lockPosition = latestLockPosition,
                                            )
                                        ) {
                                            dragging = true
                                            change.consume()
                                            val (tx, ty) = OverlayGeometry.computeDragPosition(
                                                startWinX, startWinY, downRawX, downRawY, curRawX, curRawY,
                                            )
                                            latestOnDragTo(tx, ty)
                                        }
                                    } else if (dragging) {
                                        change.consume()
                                        val (tx, ty) = OverlayGeometry.computeDragPosition(
                                            startWinX, startWinY, downRawX, downRawY, curRawX, curRawY,
                                        )
                                        latestOnDragTo(tx, ty)
                                    }
                                }
                            } finally {
                                longPressJob.cancel()
                            }
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    AnimatedContent(
                        targetState = snapshot.revision to snapshot.currentWord,
                        transitionSpec = {
                            val direction = if (snapshot.change == WordChange.PREVIOUS) -1 else 1
                            val ms = settings.animationMs
                            when (settings.animation.resolve(snapshot.change)) {
                                WordAnimation.NONE -> EnterTransition.None togetherWith ExitTransition.None
                                WordAnimation.HORIZONTAL ->
                                    slideInHorizontally(tween(ms)) { it * direction } togetherWith
                                        slideOutHorizontally(tween(ms)) { -it * direction }
                                WordAnimation.VERTICAL ->
                                    slideInVertically(tween(ms)) { it * direction } togetherWith
                                        slideOutVertically(tween(ms)) { -it * direction }
                                WordAnimation.SCALE ->
                                    (scaleIn(tween(ms), initialScale = 0.92f) + fadeIn(tween(ms))) togetherWith
                                        (scaleOut(tween(ms), targetScale = 1.05f) + fadeOut(tween(ms)))
                                else -> fadeIn(tween(ms)) togetherWith fadeOut(tween(ms))
                            }
                        },
                        label = "切换单词",
                    ) { (revision, word) ->
                        if (word == null) {
                            Text("暂无词条", color = Color.White, fontSize = 14.sp)
                        } else {
                            WordLines(
                                word = word,
                                settings = settings,
                                progress = if (revision == snapshot.revision) progress else ReadingProgress(),
                                masked = masked,
                                running = !snapshot.isPaused && !isExpanded && isScreenInteractive,
                            )
                        }
                    }

                    val toast = snapshot.toastMessage
                    if (toast != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.start.copy(alpha = 0.96f))
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = toast,
                                color = Color.White,
                                fontSize = (settings.fontSizeSp - 1).coerceAtLeast(12).sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                    }
                }
            }

            if (muted) Icon(Icons.AutoMirrored.Rounded.VolumeOff, "已静音", Modifier.size(16.dp), tint = Color.White)
            BarIconButton(
                icon = if (snapshot.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                desc = if (snapshot.isPaused) "继续" else "暂停",
                onClick = onTogglePause,
            )
            val isFav = snapshot.isCurrentFavorite
            BarIconButton(
                icon = if (isFav) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                desc = if (isFav) "取消收藏" else "收藏",
                tint = if (isFav) Color(0xFFFFD54F) else Color.White,
                onClick = onToggleFavorite,
            )
        }
        if (settings.showProgress && snapshot.currentWord != null && isScreenInteractive &&
            (progress.segments > 1 || progress.fraction > 0f)
        ) {
            Canvas(Modifier.align(Alignment.BottomCenter).padding(horizontal = barHeightDp / 2)
                .fillMaxWidth().height(2.dp)) {
                val gap = 4.dp.toPx()
                val width = (size.width - gap * (progress.segments - 1)) / progress.segments
                if (width <= 0f) return@Canvas
                repeat(progress.segments) { i ->
                    val x = i * (width + gap)
                    val y = size.height / 2
                    val done = (progress.fraction * progress.segments - i).coerceIn(0f, 1f)
                    drawLine(Color.White.copy(alpha = 0.26f), Offset(x, y), Offset(x + width, y), size.height)
                    drawLine(Color.White, Offset(x, y), Offset(x + width * done, y), size.height)
                }
            }
        }
    }
}

@Composable
private fun WordLines(
    word: WordEntry,
    settings: DisplaySettings,
    progress: ReadingProgress,
    masked: Boolean,
    running: Boolean,
) {
    val font = settings.fontSizeSp
    val secondary = (font - 1).coerceAtLeast(12).sp
    val phonetic = word.primaryPhonetic(preferUk = settings.accent == Accent.UK)
    val english = buildAnnotatedString {
        append(word.word)
        val index = progress.letter
        if (settings.highlightLetter && index != null && index in word.word.indices) {
            addStyle(SpanStyle(color = Color(0xFFFFEB85), textDecoration = TextDecoration.Underline), index, index + 1)
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // 先测量英文单词，再把剩余宽度分给音标。
            BasicText(
                text = english,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    lineHeight = (font + 7).sp,
                ),
                autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = (font + 3).sp, stepSize = 0.5.sp),
            )
            if (!settings.hidePron && phonetic.isNotBlank()) {
                BasicText(
                    text = "/$phonetic/",
                    modifier = Modifier.padding(start = 8.dp).layout { measurable, constraints ->
                        val label = measurable.measure(constraints)
                        val fits = label.width >= 38.dp.roundToPx()
                        layout(if (fits) label.width else 0, label.height) {
                            if (fits) label.place(0, 0)
                        }
                    },
                    style = TextStyle(
                        color = Color.White.copy(alpha = 0.88f),
                        lineHeight = (font + 4).sp,
                    ),
                    autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = secondary, stepSize = 0.5.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // 悬浮条使用释义摘要，随身听和锁屏听词使用的重点筛选不改变此处的内容。
        val translation = remember(word) { word.summaryTrans().ifBlank { "暂无释义" } }
        Text(
            text = if (masked) "点按揭晓释义" else translation,
            modifier = if (running && !masked) Modifier.basicMarquee(
                iterations = Int.MAX_VALUE,
                initialDelayMillis = 1100,
                velocity = settings.scrollSpeedDp.dp,
            ) else Modifier,
            color = when {
                masked -> Color.White.copy(alpha = 0.82f)
                progress.stage == ReadingStage.MEANING -> Color(0xFFFFEB85)
                else -> Color.White
            },
            fontSize = secondary,
            lineHeight = (font + 5).sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BarIconButton(
    icon: ImageVector,
    desc: String,
    tint: Color = Color.White.copy(alpha = 0.88f),
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = 20.dp, color = Color.White),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = desc,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    }
}
