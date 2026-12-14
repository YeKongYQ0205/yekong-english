package io.github.wordbar.data.user

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.RoomWarnings

// 主键属于表。分书记录复用这些列时，需要把 dict_key 一起作为主键。
@Entity(
    tableName = "word_progress",
    primaryKeys = ["word_lower"],
    indices = [
        Index(value = ["learned_date"], name = "idx_progress_learned_date"),
    ],
)
data class WordProgressEntity(
    @ColumnInfo(name = "word_lower")
    val wordLower: String,
    @ColumnInfo(name = "learned_date")
    val learnedDate: String? = null,
    @ColumnInfo(name = "learned_millis")
    val learnedMillis: Long = 0L,
    @ColumnInfo(name = "last_reviewed_millis")
    val lastReviewedMillis: Long = 0L,
    @ColumnInfo(name = "seen_count")
    val seenCount: Int = 0,
)

@Entity(tableName = "daily_stats", primaryKeys = ["date_key"])
data class DailyStatEntity(
    @ColumnInfo(name = "date_key")
    val dateKey: String,
    @ColumnInfo(name = "learned_count")
    val learnedCount: Int = 0,
    @ColumnInfo(name = "reviewed_count")
    val reviewedCount: Int = 0,
    @ColumnInfo(name = "study_seconds")
    val studySeconds: Int = 0,
    @ColumnInfo(name = "shown_count")
    val shownCount: Int = 0,
)

@Entity(tableName = "wordbooks")
data class WordbookEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "is_default")
    val isDefault: Boolean = false,
    @ColumnInfo(name = "created_millis")
    val createdMillis: Long = 0L,
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int = 0,
)

@Entity(
    tableName = "wordbook_entries",
    primaryKeys = ["book_id", "word_lower"],
    foreignKeys = [
        ForeignKey(
            entity = WordbookEntity::class,
            parentColumns = ["id"],
            childColumns = ["book_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["word_lower"], name = "idx_wb_entries_word"),
        Index(value = ["book_id", "added_millis"], name = "idx_wb_entries_book_added"),
    ],
)
data class WordbookEntryEntity(
    @ColumnInfo(name = "book_id")
    val bookId: String,
    @ColumnInfo(name = "word_lower")
    val wordLower: String,
    @ColumnInfo(name = "added_millis")
    val addedMillis: Long = 0L,
)

@Entity(
    tableName = "search_history",
    indices = [
        Index(value = ["searched_millis"], name = "idx_search_history_time"),
    ],
)
data class SearchHistoryEntity(
    @PrimaryKey
    @ColumnInfo(name = "word_lower")
    val wordLower: String,
    @ColumnInfo(name = "display_word")
    val displayWord: String,
    @ColumnInfo(name = "searched_millis")
    val searchedMillis: Long,
)

@Entity(tableName = "custom_books")
data class CustomBookEntity(
    @PrimaryKey
    @ColumnInfo(name = "dict_key")
    val dictKey: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "word_count")
    val wordCount: Int,
    @ColumnInfo(name = "created_millis")
    val createdMillis: Long,
)

@Entity(
    tableName = "custom_words",
    indices = [
        Index(value = ["dict_key", "seq_index"], name = "idx_custom_dict_seq"),
        Index(value = ["word_lower"], name = "idx_custom_word_lower"),
    ],
)
data class CustomWordEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,
    @ColumnInfo(name = "dict_key")
    val dictKey: String,
    @ColumnInfo(name = "seq_index")
    val seqIndex: Int,
    @ColumnInfo(name = "word")
    val word: String,
    @ColumnInfo(name = "word_lower")
    val wordLower: String,
    @ColumnInfo(name = "us_phonetic")
    val usPhonetic: String,
    @ColumnInfo(name = "uk_phonetic")
    val ukPhonetic: String,
    @ColumnInfo(name = "trans_json")
    val transJson: String,
    @ColumnInfo(name = "sents_json")
    val sentsJson: String,
    @ColumnInfo(name = "exams_json")
    val examsJson: String,
)

@Entity(tableName = "legacy_assignments", primaryKeys = ["word_lower", "learned_date"])
data class LegacyAssignment(
    @ColumnInfo(name = "word_lower") val wordLower: String,
    @ColumnInfo(name = "learned_date") val learnedDate: String,
)

// 空词书键专门保存 v4 之前尚未分配到词书的历史记录。
// 仅全局表按 learned_date 筛选。分书查询使用 (dict_key, word_lower)，无需复制日期索引。
@Suppress(RoomWarnings.INDEX_FROM_EMBEDDED_ENTITY_IS_DROPPED)
@Entity(tableName = "book_progress", primaryKeys = ["dict_key", "word_lower"])
data class BookProgressRow(
    @ColumnInfo(name = "dict_key") val dictKey: String,
    @Embedded val progress: WordProgressEntity,
)

@Entity(tableName = "book_daily", primaryKeys = ["dict_key", "date_key"])
data class BookDailyRow(
    @ColumnInfo(name = "dict_key") val dictKey: String,
    @Embedded val day: DailyStatEntity,
)
