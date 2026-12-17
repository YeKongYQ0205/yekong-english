package io.github.wordbar.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.data.WordRepository
import io.github.wordbar.model.WordEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class WordSearchResults(val words: List<WordEntry> = emptyList(), val complete: Boolean = false)

@Composable
internal fun rememberWordSearch(repository: WordRepository, query: String): WordSearchResults {
    var results by remember(repository) { mutableStateOf(WordSearchResults()) }
    val trimmed = query.trim()
    LaunchedEffect(repository, trimmed) {
        if (trimmed.isEmpty()) {
            results = WordSearchResults()
            return@LaunchedEffect
        }
        // 等待连续输入结束时先保留上一批结果，查询完成后才能判断是否为空。
        results = results.copy(complete = false)
        delay(150L)
        val words = withContext(Dispatchers.IO) { repository.searchWords(trimmed) }
        results = WordSearchResults(words, complete = true)
    }
    return results
}

@Composable
internal fun EmptySearchResult() {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = "未找到相关单词",
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = (maxHeight - 48.dp).coerceIn(0.dp, 48.dp)),
        )
    }
}

/** 首页查词和词表内定位共用展开曲线。收起或中途反向时沿用当前进度。 */
@Composable
internal fun <T> Transition<T>.searchExpansion(open: (T) -> Boolean) = animateFloat(
    transitionSpec = {
        if (open(targetState)) tween(300, easing = LinearOutSlowInEasing)
        else tween(190, easing = FastOutLinearInEasing)
    },
    label = "search_expansion",
) { if (open(it)) 1f else 0f }

@Composable
internal fun WordSearchTopBar(
    query: String,
    onQueryChange: (String) -> Unit,
    focusRequester: FocusRequester,
    placeholder: String,
    onCancel: () -> Unit,
    expansion: () -> Float,
    iconInset: Dp,
    active: Boolean = true,
    verticalPadding: Dp = 6.dp,
) {
    var cancelWidth by remember { mutableIntStateOf(0) }
    val gutter = 16.dp
    val gap = 10.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (active) Modifier else Modifier.clearAndSetSemantics {})
            .padding(horizontal = gutter, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        WordSearchField(
            query, onQueryChange, focusRequester, placeholder,
            // 从原放大镜的中心展开，取消按钮变宽时起点不变。
            modifier = Modifier.weight(1f).drawWithContent {
                val sign = if (layoutDirection == LayoutDirection.Ltr) 1f else -1f
                val shift = (gutter + gap - iconInset).toPx() + cancelWidth + size.height / 2
                translate(left = sign * shift * (1f - expansion())) { this@drawWithContent.drawContent() }
            },
            active = active,
            expansion = expansion,
        )
        Text(
            text = "取消",
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .onSizeChanged { cancelWidth = it.width }
                .graphicsLayer { alpha = ((expansion() - .5f) * 2f).coerceIn(0f, 1f) }
                .clip(RoundedCornerShape(10.dp))
                .then(if (active) Modifier.bounceClickable(pressedScale = 0.94f, onClick = onCancel) else Modifier)
                .heightIn(min = 48.dp)
                .wrapContentHeight()
                .padding(horizontal = 9.dp),
        )
    }
}

// 仅改变绘制宽度，输入控件和键盘焦点始终使用最终布局。两侧圆弧不会被裁断。
private fun Modifier.searchCapsule(background: Color, border: Color, expansion: () -> Float) = drawWithContent {
    val inset = (size.width - size.height).coerceAtLeast(0f) * (1f - expansion().coerceIn(0f, 1f))
    val ltr = layoutDirection == LayoutDirection.Ltr
    val left = if (ltr) inset else 0f
    val right = left + size.width - inset
    val radius = CornerRadius(size.height / 2)
    val stroke = 1.dp.toPx()
    drawRoundRect(background, Offset(left, 0f), Size(right - left, size.height), radius)
    drawRoundRect(border, Offset(left + stroke / 2, stroke / 2),
        Size(right - left - stroke, size.height - stroke), radius, style = Stroke(stroke))
    if (inset == 0f) {
        drawContent()
    } else {
        val edge = 12.dp.toPx()
        clipRect(left + edge, 0f, right - edge, size.height) {
            translate(left = if (ltr) inset else -inset) { this@drawWithContent.drawContent() }
        }
    }
}

@Composable
internal fun WordSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    focusRequester: FocusRequester,
    placeholder: String,
    modifier: Modifier = Modifier,
    background: Color = MaterialTheme.colorScheme.surface,
    active: Boolean = true,
    expansion: () -> Float = { 1f },
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val border by animateColorAsState(
        if (active && focused) colors.primary else colors.outlineVariant,
        tween(160), label = "search_focus",
    )
    Row(
        modifier = modifier
            .height(48.dp)
            .searchCapsule(background, border, expansion)
            .padding(start = 14.dp, end = if (query.isEmpty()) 14.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = if (active && focused) colors.primary else colors.onSurfaceVariant,
            modifier = Modifier.size(19.dp),
        )
        // 收起时只保留外框和放大镜，立即释放键盘、输入语义和清除按钮。
        if (!active) return@Row
        Box(
            modifier = Modifier.weight(1f).graphicsLayer { alpha = ((expansion() - .45f) * 2f).coerceIn(0f, 1f) },
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        focusManager.clearFocus()
                        keyboard?.hide()
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .focusRequester(focusRequester),
                decorationBox = { innerTextField ->
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                },
            )
        }
        val clear by animateFloatAsState(if (query.isNotEmpty()) 1f else 0f, tween(160), label = "search_clear")
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .bounceClickable(pressedScale = 0.90f) {
                        onQueryChange("")
                        focusRequester.requestFocus()
                        keyboard?.show()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "清除",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp).graphicsLayer {
                        scaleX = .65f + .35f * clear
                        scaleY = scaleX
                        rotationZ = -45f * (1f - clear)
                    },
                )
            }
        }
    }
}
