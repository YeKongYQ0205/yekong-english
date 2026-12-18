package io.github.wordbar.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.WordbookIds
import io.github.wordbar.model.WordbookMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 在底部面板选择多个单词本，也可直接新建单词本。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WordbookPickerSheet(
    wordLower: String,
    displayWord: String,
    container: AppContainer,
    onDismiss: () -> Unit,
    onUpdated: (() -> Unit)? = null,
) {
    val normalizedLower = remember(wordLower) { wordLower.trim().lowercase() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // 连续选择多个词本时按顺序提交，避免较早的写入覆盖刚刚选中的状态。
    val writeMutex = remember { Mutex() }

    val wordbooks by remember(container) { container.wordRepository.observeWordbooks() }
        .collectAsState(initial = emptyList(), context = Dispatchers.Default)
    var selectedBookIds by remember(normalizedLower) { mutableStateOf<Set<String>>(emptySet()) }
    var isLoadingMembership by remember(normalizedLower) { mutableStateOf(true) }

    var showCreateInput by remember { mutableStateOf(false) }
    var newBookName by remember { mutableStateOf("") }
    var createError by remember { mutableStateOf<String?>(null) }
    var isCreating by remember { mutableStateOf(false) }
    val inputFocusRequester = remember { FocusRequester() }

    LaunchedEffect(container, normalizedLower) {
        isLoadingMembership = true
        selectedBookIds = if (normalizedLower.isEmpty()) {
            emptySet()
        } else {
            container.wordRepository.getWordbookIdsForWord(normalizedLower)
        }
        isLoadingMembership = false
    }

    LaunchedEffect(showCreateInput) {
        if (showCreateInput) {
            inputFocusRequester.requestFocus()
        }
    }

    fun toggleWordbook(book: WordbookMeta) {
        if (normalizedLower.isEmpty() || isLoadingMembership) return
        val deferred = container.appScope.async {
            writeMutex.withLock {
                runCatching {
                    val currentlySelected = book.id in container.wordRepository.getWordbookIdsForWord(normalizedLower)
                    if (book.id == WordbookIds.DEFAULT_VOCAB) {
                        container.coordinator.toggleFavorite(normalizedLower)
                    } else if (currentlySelected) {
                        container.wordRepository.removeWordFromWordbook(book.id, normalizedLower)
                    } else {
                        container.wordRepository.addWordToWordbook(book.id, normalizedLower)
                    }
                    container.wordRepository.getWordbookIdsForWord(normalizedLower)
                }
            }
        }
        scope.launch {
            deferred.await().onSuccess { updatedIds ->
                selectedBookIds = updatedIds
                onUpdated?.invoke()
            }
        }
    }

    fun createAndSelectWordbook() {
        val trimmed = newBookName.trim()
        if (trimmed.isEmpty()) {
            createError = "请输入单词本名称"
            return
        }
        if (isCreating || normalizedLower.isEmpty()) return
        isCreating = true
        createError = null
        val deferred = container.appScope.async {
            writeMutex.withLock {
                runCatching {
                    val created = container.wordRepository.createWordbook(trimmed)
                    container.wordRepository.addWordToWordbook(created.id, normalizedLower)
                    container.wordRepository.getWordbookIdsForWord(normalizedLower)
                }
            }
        }
        scope.launch {
            try {
                deferred.await().onSuccess { updatedIds ->
                    selectedBookIds = updatedIds
                    newBookName = ""
                    showCreateInput = false
                    createError = null
                    onUpdated?.invoke()
                }.onFailure { err ->
                    createError = err.message ?: "创建失败，请换个名称"
                }
            } finally {
                isCreating = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outlineVariant)
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "加入单词本",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = displayWord.ifBlank { normalizedLower },
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "完成",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .bounceClickable(onClick = onDismiss)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                wordbooks.forEach { book ->
                    val checked = book.id in selectedBookIds
                    WordbookSelectionRow(
                        book = book,
                        checked = checked,
                        enabled = !isLoadingMembership,
                        onClick = { toggleWordbook(book) },
                    )
                }
            }

            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

            if (!showCreateInput) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .bounceClickable(pressedScale = 0.98f) {
                            createError = null
                            showCreateInput = true
                        }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "新建单词本",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = newBookName,
                            onValueChange = {
                                newBookName = it
                                if (createError != null) createError = null
                            },
                            placeholder = { Text("输入单词本名称", fontSize = 14.sp) },
                            singleLine = true,
                            isError = createError != null,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { createAndSelectWordbook() }),
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(inputFocusRequester),
                        )
                        TextButton(
                            onClick = { createAndSelectWordbook() },
                            enabled = !isCreating,
                        ) {
                            Text("创建", fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(
                            onClick = {
                                showCreateInput = false
                                newBookName = ""
                                createError = null
                            },
                        ) {
                            Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (createError != null) {
                        Text(
                            text = createError.orEmpty(),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WordbookSelectionRow(
    book: WordbookMeta,
    checked: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val badgeBg = if (book.isDefault) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val badgeTint = if (book.isDefault) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    val checkContainerColor by animateColorAsState(
        targetValue = if (checked) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = tween(160),
        label = "wordbook_check_bg",
    )
    val checkBorderColor by animateColorAsState(
        targetValue = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        animationSpec = tween(160),
        label = "wordbook_check_border",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .bounceClickable(
                enabled = enabled,
                pressedScale = 0.98f,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (book.isDefault) Icons.Rounded.Bookmark else Icons.Rounded.Book,
                contentDescription = null,
                tint = badgeTint,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = book.name,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${book.wordCount} 词",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(checkContainerColor)
                .border(1.5.dp, checkBorderColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = checked,
                enter = scaleIn(animationSpec = tween(140)),
                exit = scaleOut(animationSpec = tween(120)),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = if (checked) "已选中" else null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}
