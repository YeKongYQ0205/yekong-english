package io.github.wordbar.data.catalog

import androidx.room.Dao
import androidx.room.Query

// 队列和分页详情按同一词书顺序读取，避免统计页用词条索引定位到其他单词。
@Dao
interface CatalogDao {
    @Query("SELECT * FROM dict_books ORDER BY sort_order ASC")
    suspend fun getAllBooks(): List<DictBookEntity>

    @Query("SELECT * FROM dict_books WHERE dict_key = :dictKey LIMIT 1")
    suspend fun getBook(dictKey: String): DictBookEntity?

    @Query("SELECT id, word_lower FROM catalog_words WHERE dict_key = :dictKey ORDER BY seq_index ASC")
    suspend fun getWordIdsForDict(dictKey: String): List<WordIdKey>

    @Query("SELECT * FROM catalog_words WHERE id = :id LIMIT 1")
    suspend fun getWordById(id: Long): CatalogWordEntity?

    @Query("SELECT DISTINCT word_lower FROM catalog_words WHERE word_lower IN (:wordLowers)")
    suspend fun existingWordLowers(wordLowers: List<String>): List<String>

    @Query("SELECT * FROM catalog_words WHERE dict_key = :dictKey ORDER BY seq_index ASC LIMIT :limit OFFSET :offset")
    suspend fun getWordsForDictPaged(dictKey: String, limit: Int, offset: Int): List<CatalogWordEntity>

    @Query("SELECT * FROM catalog_words WHERE dict_key = :dictKey ORDER BY word_lower COLLATE NOCASE ASC")
    suspend fun getWordsForDictAlphabetical(dictKey: String): List<CatalogWordEntity>

    @Query("SELECT * FROM catalog_words WHERE word_lower = :wordLower LIMIT 1")
    suspend fun getFirstWordByLower(wordLower: String): CatalogWordEntity?

    @Query(
        """
        SELECT * FROM catalog_words
        WHERE word_lower IN (:wordLowers)
        GROUP BY word_lower
        """,
    )
    suspend fun getFirstWordsByLowers(wordLowers: List<String>): List<CatalogWordEntity>

    @Query(
        """
        SELECT * FROM catalog_words
        WHERE (:dictKey IS NULL OR dict_key = :dictKey)
          AND (
            word_lower LIKE '%' || :escapedLower || '%' ESCAPE '\'
            OR trans_json LIKE '%' || :escapedRaw || '%' ESCAPE '\'
          )
        ORDER BY
          CASE
            WHEN word_lower = :rawLower THEN 0
            WHEN word_lower LIKE :escapedLower || '%' ESCAPE '\' THEN 1
            WHEN word_lower LIKE '%' || :escapedLower || '%' ESCAPE '\' THEN 2
            ELSE 3
          END,
          seq_index ASC
        LIMIT :limit
        """,
    )
    suspend fun searchWords(
        dictKey: String?,
        rawLower: String,
        escapedLower: String,
        escapedRaw: String,
        limit: Int = 100,
    ): List<CatalogWordEntity>

    @Query("SELECT word_lower FROM catalog_words WHERE dict_key = :dictKey")
    suspend fun getWordLowersForDict(dictKey: String): List<String>
}
