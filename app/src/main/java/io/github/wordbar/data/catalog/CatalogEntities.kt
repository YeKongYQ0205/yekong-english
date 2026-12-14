package io.github.wordbar.data.catalog

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "dict_books")
data class DictBookEntity(
    @PrimaryKey
    @ColumnInfo(name = "dict_key")
    val dictKey: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "word_count")
    val wordCount: Int,
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int,
)

@Entity(
    tableName = "catalog_words",
    indices = [
        Index(value = ["dict_key", "seq_index"], name = "idx_catalog_dict_seq"),
        Index(value = ["word_lower"], name = "idx_catalog_word_lower"),
    ],
)
data class CatalogWordEntity(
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
    // JSON 保留词性、原文和可选的重点义项，缺少标注的旧词书仍可解码。
    @ColumnInfo(name = "trans_json")
    val transJson: String,
)

data class WordIdKey(
    @ColumnInfo(name = "id") val id: Long,
    @ColumnInfo(name = "word_lower") val wordLower: String,
)
