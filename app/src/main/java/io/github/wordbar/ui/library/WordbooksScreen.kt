package io.github.wordbar.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import io.github.wordbar.ui.components.bounceClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DefaultBookCoverColor = Color(0xFFE95656)
private val DefaultBookAccentColor = Color(0xFFFBD160)
private val CustomBookPalette = listOf(
    Color(0xFFF3B73F),
    Color(0xFF3A95EC),
    Color(0xFF28A785),
    Color(0xFF6B7CFF),
)

/**
 * 管理默认生词本和自建单词本，默认生词本受保护。
 */
@Composable
fun WordbooksScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenWordbook: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val wordbooks by remember(container) {
        container.wordRepository.observeWordbooks()
    }.collectAsState(initial = emptyList(), context = Dispatchers.Default)

    // 将受保护的默认词本和可重命名、删除的自建词本分开显示。
    val defaultBook = remember(wordbooks) {
        wordbooks.firstOrNull { it.isDefault || it.id == WordbookIds.DEFAULT_VOCAB }
            ?: WordbookMeta(
                id = WordbookIds.DEFAULT_VOCAB,
                name = WordbookIds.DEFAULT_VOCAB_NAME,
                isDefault = true,
                wordCount = 0,
            )
    }
    val customBooks = remember(wordbooks) {
        wordbooks.filterNot { it.isDefault || it.id == WordbookIds.DEFAULT_VOCAB }
    }

    var showCreateDialog by remember { mutableStateOf(false) }
    var renamingBook by remember { mutableStateOf<WordbookMeta?>(null) }
    var deletingBook by remember { mutableStateOf<WordbookMeta?>(null) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .height(48.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(40.dp)
                        .clip(CircleShape)
                        .bounceClickable(pressedScale = 0.90f, onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "返回",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Text(
                    text = "单词本",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 28.dp),
            ) {
                item(key = "section_default", contentType = "section_header") {
                    WordbookSectionHeader(text = "默认单词本", topPaddingDp = 12)
                }

                item(key = "book_default", contentType = "wordbook_row") {
                    WordbookRow(
                        book = defaultBook,
                        coverColor = DefaultBookCoverColor,
                        isDefault = true,
                        onClick = { onOpenWordbook(WordbookIds.DEFAULT_VOCAB) },
                        onRename = null,
                        onDelete = null,
                    )
                }

                item(key = "section_custom", contentType = "section_header") {
                    WordbookSectionHeader(
                        text = "自建单词本  ${customBooks.size}本",
                        topPaddingDp = 24,
                    )
                }

                itemsIndexed(
                    items = customBooks,
                    key = { _, book -> book.id },
                    contentType = { _, _ -> "wordbook_row" },
                ) { index, book ->
                    val coverColor = CustomBookPalette[index % CustomBookPalette.size]
                    WordbookRow(
                        book = book,
                        coverColor = coverColor,
                        isDefault = false,
                        onClick = { onOpenWordbook(book.id) },
                        onRename = { renamingBook = book },
                        onDelete = { deletingBook = book },
                    )
                }

                item(key = "create_wordbook", contentType = "create_row") {
                    CreateWordbookActionRow(
                        onClick = { showCreateDialog = true },
                    )
                }
            }
        }
    }

    if (showCreateDialog) {
        WordbookNameDialog(
            dialogTitle = "新建单词本",
            confirmLabel = "创建",
            initialName = "",
            existingNames = wordbooks.map { it.name },
            currentBookName = null,
            onDismiss = { showCreateDialog = false },
            onSubmit = { name, onError ->
                scope.launch {
                    val result = runCatching {
                        withContext(NonCancellable + Dispatchers.IO) {
                            container.wordRepository.createWordbook(name)
                        }
                    }
                    result.onSuccess {
                        showCreateDialog = false
                    }.onFailure { err ->
                        onError(err.message ?: "创建失败，请换个名称")
                    }
                }
            },
        )
    }

    renamingBook?.let { target ->
        if (!target.isDefault && target.id != WordbookIds.DEFAULT_VOCAB) {
            WordbookNameDialog(
                dialogTitle = "重命名单词本",
                confirmLabel = "保存",
                initialName = target.name,
                existingNames = wordbooks.filter { it.id != target.id }.map { it.name },
                currentBookName = target.name,
                onDismiss = { renamingBook = null },
                onSubmit = { newName, onError ->
                    if (newName == target.name.trim()) {
                        renamingBook = null
                        return@WordbookNameDialog
                    }
                    scope.launch {
                        val result = runCatching {
                            withContext(NonCancellable + Dispatchers.IO) {
                                container.wordRepository.renameWordbook(target.id, newName)
                            }
                        }
                        result.onSuccess {
                            renamingBook = null
                        }.onFailure { err ->
                            onError(err.message ?: "重命名失败，请换个名称")
                        }
                    }
                },
            )
        }
    }

    deletingBook?.let { target ->
        if (!target.isDefault && target.id != WordbookIds.DEFAULT_VOCAB) {
            AlertDialog(
                onDismissRequest = { deletingBook = null },
                containerColor = MaterialTheme.colorScheme.surface,
                title = {
                    Text(
                        text = "删除「${target.name}」？",
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                text = {
                    Text(
                        text = "将移出该单词本内的 ${target.wordCount} 个词条，不会影响你的学习进度和生词本。",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val idToDelete = target.id
                            deletingBook = null
                            container.appScope.launch(Dispatchers.IO) {
                                container.wordRepository.deleteWordbook(idToDelete)
                            }
                        },
                    ) {
                        Text(
                            text = "删除",
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deletingBook = null }) {
                        Text(
                            text = "取消",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun WordbookSectionHeader(
    text: String,
    topPaddingDp: Int,
) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = topPaddingDp.dp, bottom = 10.dp),
    )
}

@Composable
private fun WordbookRow(
    book: WordbookMeta,
    coverColor: Color,
    isDefault: Boolean,
    onClick: () -> Unit,
    onRename: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bounceClickable(pressedScale = 0.985f, onClick = onClick)
            .padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WordbookCoverTile(
            coverColor = coverColor,
            isDefault = isDefault,
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = book.name,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "${book.wordCount} 词",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (!isDefault && onRename != null && onDelete != null) {
            Box {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .bounceClickable(pressedScale = 0.88f) { menuExpanded = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "更多操作",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = MaterialTheme.colorScheme.surface,
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "重命名",
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "删除",
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun WordbookCoverTile(
    coverColor: Color,
    isDefault: Boolean,
) {
    Box(
        modifier = Modifier
            .size(width = 48.dp, height = 58.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(coverColor),
    ) {
        // 左侧窄色带表示书脊。
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .width(7.dp)
                .height(58.dp)
                .background(Color.Black.copy(alpha = 0.14f)),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isDefault) {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = null,
                    tint = DefaultBookAccentColor,
                    modifier = Modifier.size(22.dp),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Book,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun CreateWordbookActionRow(
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bounceClickable(pressedScale = 0.985f, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 48.dp, height = 58.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = "新建单词本",
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun WordbookNameDialog(
    dialogTitle: String,
    confirmLabel: String,
    initialName: String,
    existingNames: List<String>,
    currentBookName: String?,
    onDismiss: () -> Unit,
    onSubmit: (trimmedName: String, onError: (String) -> Unit) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    fun attemptSubmit() {
        if (isSubmitting) return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            errorText = "词本名称不能为空"
            return
        }
        val duplicate = existingNames.any { existing ->
            existing.trim().equals(trimmed, ignoreCase = true) &&
                !existing.trim().equals(currentBookName?.trim(), ignoreCase = true)
        }
        if (duplicate) {
            errorText = "词本名称「$trimmed」已存在"
            return
        }
        isSubmitting = true
        errorText = null
        onSubmit(trimmed) { message ->
            errorText = message
            isSubmitting = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = dialogTitle,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        if (errorText != null) errorText = null
                    },
                    placeholder = { Text("输入单词本名称", fontSize = 14.sp) },
                    singleLine = true,
                    isError = errorText != null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { attemptSubmit() }),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                )
                if (errorText != null) {
                    Text(
                        text = errorText.orEmpty(),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = ::attemptSubmit,
                enabled = !isSubmitting,
            ) {
                Text(
                    text = confirmLabel,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSubmitting,
            ) {
                Text(
                    text = "取消",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}
