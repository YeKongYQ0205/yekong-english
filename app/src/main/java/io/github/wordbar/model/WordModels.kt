package io.github.wordbar.model

import kotlinx.serialization.Serializable

object WordbookIds {
    const val DEFAULT_VOCAB = "default_vocab"
    const val DEFAULT_VOCAB_NAME = "生词本"
}

data class WordbookHeader(val name: String, val isDefault: Boolean)

data class WordbookMeta(
    val id: String,
    val name: String,
    val isDefault: Boolean,
    val wordCount: Int,
    val createdMillis: Long = 0L,
)

data class SearchHistoryItem(
    val wordLower: String,
    val displayWord: String,
    val searchedMillis: Long,
)

@Serializable
data class TransItem(
    val pos: String = "",
    val tran: String,
    // 保存义项原文（可省略末尾括注），避免释义顺序调整后标错位置。
    val focus: List<String> = emptyList(),
)

@Serializable
data class SentenceItem(
    val en: String,
    val cn: String = "",
)

@Serializable
data class ExamItem(
    val en: String,
    val src: String = "",
)

data class WordEntry(
    val id: Long,
    val dictKey: String,
    val word: String,
    val wordLower: String,
    val usPhonetic: String,
    val ukPhonetic: String,
    val trans: List<TransItem>,
    val sentences: List<SentenceItem>,
    val exams: List<ExamItem>,
) {
    fun primaryPhonetic(preferUk: Boolean = false): String {
        return if (preferUk) {
            ukPhonetic.ifBlank { usPhonetic }
        } else {
            usPhonetic.ifBlank { ukPhonetic }
        }
    }

    fun summaryTrans(): String {
        return trans.joinToString("；") { item ->
            if (item.pos.isNotBlank()) "${item.pos}. ${item.tran}" else item.tran
        }
    }
}

data class DictMeta(
    val key: String,
    val name: String,
    val totalCount: Int,
    val learnedCount: Int = 0,
    val isCustom: Boolean = false,
) {
    val unlearnedCount: Int
        get() = (totalCount - learnedCount).coerceAtLeast(0)
}
