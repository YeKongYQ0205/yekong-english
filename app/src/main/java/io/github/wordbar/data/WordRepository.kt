package io.github.wordbar.data

import io.github.wordbar.data.catalog.CatalogDao
import io.github.wordbar.data.catalog.CatalogWordEntity
import io.github.wordbar.data.catalog.WordIdKey
import io.github.wordbar.data.user.BookProgressRow
import io.github.wordbar.data.user.BookDailyRow
import io.github.wordbar.data.user.LegacyAssignment
import io.github.wordbar.data.user.CustomBookEntity
import io.github.wordbar.data.user.CustomWordEntity
import io.github.wordbar.data.user.DailyStatEntity
import io.github.wordbar.data.user.SearchHistoryEntity
import io.github.wordbar.data.user.UserDao
import io.github.wordbar.data.user.WordProgressEntity
import io.github.wordbar.data.user.WordbookEntity
import io.github.wordbar.data.user.WordbookEntryEntity
import io.github.wordbar.model.ActiveBookProgress
import io.github.wordbar.model.DailyStat
import io.github.wordbar.model.DateWordCount
import io.github.wordbar.model.DictMeta
import io.github.wordbar.model.ExamItem
import io.github.wordbar.model.SearchHistoryItem
import io.github.wordbar.model.SentenceItem
import io.github.wordbar.model.StatsCalculator
import io.github.wordbar.model.StatsSummary
import io.github.wordbar.model.TransItem
import io.github.wordbar.model.WordEntry
import io.github.wordbar.model.WordProgress
import io.github.wordbar.model.WordbookHeader
import io.github.wordbar.model.WordbookIds
import io.github.wordbar.model.WordbookMeta
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

object SearchQueryHelper {
    // 两个词库共享排序规则。索引扫描与全表扫描的遍历顺序不同，用 id 稳定同序号的结果。
    private const val ORDER = """
        ORDER BY CASE
            WHEN word_lower = :rawLower THEN 0
            WHEN instr(word_lower, :rawLower) = 1 THEN 1
            WHEN instr(word_lower, :rawLower) > 1 THEN 2
            ELSE 3
        END, seq_index, id
        LIMIT :limit
    """
    internal const val SPELLINGS = " AND (:dictKey IS NULL OR dict_key = :dictKey) " + ORDER
    internal const val FULL = """
        WHERE (:dictKey IS NULL OR dict_key = :dictKey)
          AND (instr(word_lower, :rawLower) > 0 OR CASE
              WHEN :escapedRaw IS NULL THEN instr(trans_json, :rawLower) > 0
              ELSE trans_json LIKE '%' || :escapedRaw || '%' ESCAPE '\' END)
    """ + ORDER

    fun escapeLike(raw: String): String {
        if (raw.none { it == '\\' || it == '%' || it == '_' }) return raw
        return buildString {
            for (ch in raw) {
                if (ch == '\\' || ch == '%' || ch == '_') append('\\')
                append(ch)
            }
        }
    }

    /**
     * 对 SQL 模糊匹配的候选项再检查拼写和释义正文，
     * 排除仅命中 JSON 字段名（如 pos 或 tran）的结果。
     */
    fun matchesWord(entry: WordEntry, query: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase()
        if (entry.wordLower.contains(lower)) return true
        return entry.trans.any { t ->
            t.tran.contains(trimmed, ignoreCase = true)
        }
    }
}

data class DictPool(
    val dictKey: String,
    val dictName: String,
    val orderedIds: LongArray,
    val progressById: Map<Long, WordProgress>,
)

interface WordRepository {
    suspend fun getAllDicts(): List<DictMeta>
    suspend fun loadDictPool(dictKey: String): DictPool
    suspend fun getWordById(id: Long): WordEntry?
    suspend fun getWordByLower(wordLower: String): WordEntry? = null
    suspend fun getWordsForDict(dictKey: String, limit: Int = 200, offset: Int = 0): List<WordEntry> = emptyList()
    suspend fun getActiveBookWordsAlphabetical(dictKey: String): List<WordEntry> = emptyList()
    fun observeBookLearnedLowers(dictKey: String): Flow<Set<String>> = flowOf(emptySet())
    suspend fun getActiveBookProgress(dictKey: String): ActiveBookProgress =
        ActiveBookProgress(dictKey = dictKey, dictName = dictKey, totalCount = 0, learnedCount = 0)
    fun observeActiveBookProgress(dictKey: String): Flow<ActiveBookProgress> =
        flowOf(ActiveBookProgress(dictKey = dictKey, dictName = dictKey, totalCount = 0, learnedCount = 0))

    suspend fun searchWords(query: String, dictKey: String? = null, limit: Int = 50): List<WordEntry>
    suspend fun getProgress(wordLower: String): WordProgress?
    suspend fun getAllProgress(): List<WordProgress>

    // 学习、回顾与学习时长
    suspend fun markWordLearned(
        wordLower: String,
        dateKey: String = StatsCalculator.formatDate(LocalDate.now()),
        nowMillis: Long = System.currentTimeMillis(),
        dictKey: String? = null,
    ): WordProgress = WordProgress(wordLower = wordLower.trim().lowercase())

    suspend fun recordWordReviewed(
        wordLower: String,
        dateKey: String = StatsCalculator.formatDate(LocalDate.now()),
        nowMillis: Long = System.currentTimeMillis(),
        dictKey: String? = null,
    ): WordProgress = WordProgress(wordLower = wordLower.trim().lowercase())

    /** 只有全局已学的单词才计入全局回顾。 */
    suspend fun recordLearnedWordReviewed(
        wordLower: String,
        dateKey: String = StatsCalculator.formatDate(LocalDate.now()),
        nowMillis: Long = System.currentTimeMillis(),
    )

    suspend fun addStudySeconds(
        deltaSeconds: Int,
        dateKey: String = StatsCalculator.formatDate(LocalDate.now()),
        dictKey: String? = null,
    ) {}

    fun observeDays(dictKey: String?): Flow<List<DailyStat>> = flowOf(emptyList())
    fun pendingAssignment(): Flow<Int> = flowOf(0)
    suspend fun assignLegacy(dictKey: String?) {}
    suspend fun exportBookLearning(): BookLearning = BookLearning()
    suspend fun getLearnedDateCounts(): List<DateWordCount> = emptyList()
    /** 传入 null 表示所有学习日期，空集合表示不选任何日期。 */
    suspend fun getLearnedWordsByDates(dateKeys: Set<String>? = null): List<Pair<String, WordEntry>> = emptyList()
    suspend fun getBookLearnedWordsOn(dictKey: String, dateKey: String): List<WordEntry> = emptyList()
    fun observeLearnedWordCount(): Flow<Int> = flowOf(0)
    fun observeLifetimeCount(): Flow<Int> = observeLearnedWordCount()
    fun observeRecentLearnedCount(dateKeys: Set<String>): Flow<Int> = flowOf(0)

    // 单词本成员关系统一以 wordbook_entries 表为准。
    suspend fun ensureDefaultWordbook() {}
    suspend fun getAllWordbooks(): List<WordbookMeta> = emptyList()
    fun observeWordbooks(): Flow<List<WordbookMeta>> = flowOf(emptyList())
    fun observeWordbookCount(): Flow<Int> = observeWordbooks().map { it.size }
    fun observeWordbookHeader(bookId: String): Flow<WordbookHeader?> = observeWordbooks().map { books ->
        books.firstOrNull { it.id == bookId }?.let { WordbookHeader(it.name, it.isDefault) }
    }
    suspend fun createWordbook(name: String, nowMillis: Long = System.currentTimeMillis()): WordbookMeta =
        WordbookMeta(id = "", name = name, isDefault = false, wordCount = 0, createdMillis = nowMillis)
    suspend fun renameWordbook(bookId: String, newName: String) {}
    suspend fun deleteWordbook(bookId: String) {}
    suspend fun isWordInDefaultVocab(wordLower: String): Boolean = false
    fun observeDefaultFavoriteLowers(): Flow<Set<String>> = flowOf(emptySet())
    suspend fun toggleDefaultFavorite(wordLower: String, nowMillis: Long = System.currentTimeMillis()): Boolean = false
    suspend fun getWordbookIdsForWord(wordLower: String): Set<String> = emptySet()
    suspend fun setWordbooksForWord(
        wordLower: String,
        bookIds: Set<String>,
        nowMillis: Long = System.currentTimeMillis(),
    ) {}
    suspend fun addWordToWordbook(
        bookId: String,
        wordLower: String,
        nowMillis: Long = System.currentTimeMillis(),
    ) {}
    suspend fun removeWordFromWordbook(bookId: String, wordLower: String) {}
    suspend fun getWordsInWordbook(bookId: String): List<WordEntry> = emptyList()
    fun observeWordsInWordbook(bookId: String): Flow<List<WordEntry>> = flowOf(emptyList())
    suspend fun getAllWordbookExportData(): Pair<List<WordbookMeta>, Map<String, List<Pair<String, Long>>>> =
        emptyList<WordbookMeta>() to emptyMap()

    // 搜索历史
    suspend fun recordSearchHistory(word: WordEntry, nowMillis: Long = System.currentTimeMillis()) {}
    fun observeSearchHistory(): Flow<List<Pair<SearchHistoryItem, WordEntry?>>> = flowOf(emptyList())
    suspend fun clearSearchHistory() {}

    suspend fun getStatsSummary(rangeDays: Int = 7, today: LocalDate = LocalDate.now()): StatsSummary
    fun observeStatsSummary(rangeDays: Int = 7): Flow<StatsSummary>
    suspend fun getAllDailyStats(): List<DailyStat>
    suspend fun getTodayDailyStat(
        dateKey: String = StatsCalculator.formatDate(LocalDate.now()),
        dictKey: String? = null,
    ): DailyStat? = getAllDailyStats().firstOrNull { it.dateKey == dateKey }
    suspend fun restoreLearningData(
        progress: List<WordProgress>,
        dailyStats: List<DailyStat>,
        mode: RestoreMode = RestoreMode.MERGE_LATEST,
    )
    suspend fun restoreLearningData(
        progress: List<WordProgress>,
        dailyStats: List<DailyStat>,
        mode: RestoreMode,
        wordbooks: List<WordbookMeta> = emptyList(),
        wordbookEntries: Map<String, List<Pair<String, Long>>> = emptyMap(),
        isLegacyWordbookFormat: Boolean = false,
        customBooks: List<CustomBookBundle> = emptyList(),
        learning: BookLearning? = null,
        beforeCommit: suspend () -> Unit = {},
    ) {
        require(customBooks.isEmpty())
        restoreLearningData(progress, dailyStats, mode)
    }
    suspend fun restoreLearningData(
        backup: FullBackupData,
        mode: RestoreMode = RestoreMode.MERGE_LATEST,
        beforeCommit: suspend () -> Unit = {},
    ) {
        val metas = backup.wordbooks.map { wb ->
            WordbookMeta(
                id = wb.id,
                name = wb.name,
                isDefault = wb.isDefault,
                wordCount = wb.entries.size,
                createdMillis = wb.createdMillis,
            )
        }
        val entriesMap = backup.wordbooks.associate { wb ->
            wb.id to wb.entries.map { it.wordLower to it.addedMillis }
        }
        restoreLearningData(
            progress = backup.progress,
            dailyStats = backup.dailyStats,
            mode = mode,
            wordbooks = metas,
            wordbookEntries = entriesMap,
            isLegacyWordbookFormat = backup.isLegacyWordbookFormat,
            customBooks = backup.customBooks,
            learning = backup.learning,
            beforeCommit = beforeCommit,
        )
    }
    suspend fun resetAllLearningData()
    suspend fun saveCustomBook(dictKey: String, name: String, words: List<WordEntry>)
    suspend fun renameCustomBook(dictKey: String, newName: String) {}
    suspend fun deleteCustomBook(dictKey: String)
    suspend fun getAllCustomBookBundles(): List<CustomBookBundle> = emptyList()

    companion object {
        const val CUSTOM_ID_OFFSET: Long = 1_000_000_000L
        const val CUSTOM_BOOK_PREFIX: String = "custom_"
    }
}

// 读词条时保留具体词书的释义，跨词书汇总学习记录时才按小写拼写匹配。
class RoomWordRepository(
    private val catalogDao: CatalogDao,
    private val userDao: UserDao,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val runInUserTransaction: suspend (suspend () -> Unit) -> Unit = { block -> block() },
) : WordRepository {

    // 预装词库在运行期间只读，按书缓存小写拼写，避免每次打开选书界面都扫描全库。
    private val catalogLowersCache = ConcurrentHashMap<String, List<String>>()

    private suspend fun getCatalogLowersCached(dictKey: String): List<String> {
        return catalogLowersCache[dictKey] ?: catalogDao.getWordLowersForDict(dictKey).also {
            catalogLowersCache[dictKey] = it
        }
    }

    override suspend fun getAllDicts(): List<DictMeta> {
        val learned = userDao.learnedWordsByBook()
        suspend fun meta(key: String, name: String, total: Int, custom: Boolean): DictMeta {
            val count = learned[key]?.let { known ->
                // 没有已学记录的词书无需读取拼写。导入词书的重复词条仍按条计数。
                val lowers = if (custom) userDao.getCustomWordLowers(key) else getCatalogLowersCached(key)
                lowers.count { it in known }
            } ?: 0
            return DictMeta(key, name, total, count.coerceAtMost(total), custom)
        }

        return catalogDao.getAllBooks().map {
            meta(it.dictKey, it.name, it.wordCount, custom = false)
        } + userDao.getAllCustomBooks().map {
            meta(it.dictKey, it.name, it.wordCount, custom = true)
        }
    }

    // 进度和词书写入由仓库统一协调，事务提交后再通知观察者。
    private val progressLock = Mutex()
    private val progressRevision = MutableStateFlow(0L)
    private var activeBook: ActiveBookProgress? = null
    // 在 progressLock 内只保留最近一本预装词书的顺序。进度和可被替换的导入词书始终重读。
    private var catalogOrder: Pair<String, List<WordIdKey>>? = null
    // 导入的数据可能含有同一拼写的多条记录。
    private var unlearnedCounts = HashMap<String, Int>()

    private suspend fun changeBooksOrProgress(block: suspend () -> Unit) = progressLock.withLock {
        try {
            block()
        } finally {
            activeBook = null
            unlearnedCounts.clear()
            progressRevision.value++
        }
    }

    override suspend fun loadDictPool(dictKey: String): DictPool = progressLock.withLock {
        loadPoolLocked(dictKey)
    }

    private suspend fun loadPoolLocked(dictKey: String): DictPool {
        val custom = if (dictKey.startsWith(WordRepository.CUSTOM_BOOK_PREFIX)) userDao.getCustomBook(dictKey) else null
        val book = if (custom != null) {
            ActiveBookProgress(custom.dictKey, custom.name, custom.wordCount, 0)
        } else {
            val catalog = catalogDao.getBook(dictKey) ?: catalogDao.getAllBooks().firstOrNull()
            ActiveBookProgress(catalog?.dictKey ?: dictKey, catalog?.name ?: dictKey, catalog?.wordCount ?: 0, 0)
        }
        val pairs = if (custom != null) userDao.getCustomWordIds(book.dictKey) else {
            catalogOrder?.takeIf { it.first == book.dictKey }?.second
                ?: catalogDao.getWordIdsForDict(book.dictKey).also { catalogOrder = book.dictKey to it }
        }
        val offset = if (custom != null) WordRepository.CUSTOM_ID_OFFSET else 0L
        val progress = userDao.bookProgress(book.dictKey).associateBy { it.progress.wordLower }
        val byId = HashMap<Long, WordProgress>(minOf(progress.size, pairs.size))
        val remaining = HashMap<String, Int>(pairs.size)
        var learned = 0
        val ids = LongArray(pairs.size) { index ->
            val (rawId, lower) = pairs[index]
            val id = rawId + offset
            val item = progress[lower]?.progress?.toModel()
            if (item != null) byId[id] = item
            if (item?.isLearned == true) learned++ else remaining[lower] = (remaining[lower] ?: 0) + 1
            id
        }
        unlearnedCounts = remaining
        activeBook = book.copy(learnedCount = learned.coerceAtMost(book.totalCount))
        return DictPool(book.dictKey, book.dictName, ids, byId)
    }

    override suspend fun getWordById(id: Long): WordEntry? {
        return if (id >= WordRepository.CUSTOM_ID_OFFSET) {
            userDao.getCustomWordById(id - WordRepository.CUSTOM_ID_OFFSET)?.toModel(json)
        } else {
            catalogDao.getWordById(id)?.toModel(json)
        }
    }

    override suspend fun getWordByLower(wordLower: String): WordEntry? {
        val key = wordLower.trim().lowercase()
        if (key.isEmpty()) return null
        return catalogDao.getFirstWordByLower(key)?.toModel(json)
            ?: userDao.getFirstCustomWordByLower(key)?.toModel(json)
    }

    override suspend fun getWordsForDict(dictKey: String, limit: Int, offset: Int): List<WordEntry> {
        val safeLimit = limit.coerceIn(1, 50_000)
        val safeOffset = offset.coerceAtLeast(0)
        if (dictKey.startsWith(WordRepository.CUSTOM_BOOK_PREFIX)) {
            return userDao.getCustomWordsPaged(dictKey, safeLimit, safeOffset).map { it.toModel(json) }
        }
        return catalogDao.getWordsForDictPaged(dictKey, safeLimit, safeOffset).map { it.toModel(json) }
    }

    override suspend fun getActiveBookWordsAlphabetical(dictKey: String): List<WordEntry> {
        return if (dictKey.startsWith(WordRepository.CUSTOM_BOOK_PREFIX)) {
            userDao.getCustomWordsAlphabetical(dictKey).map { it.toModel(json) }
        } else {
            catalogDao.getWordsForDictAlphabetical(dictKey).map { it.toModel(json) }
        }
    }

    override suspend fun getActiveBookProgress(dictKey: String): ActiveBookProgress = progressLock.withLock {
        activeBook?.takeIf { it.dictKey == dictKey } ?: run {
            loadPoolLocked(dictKey)
            checkNotNull(activeBook)
        }
    }

    override fun observeActiveBookProgress(dictKey: String): Flow<ActiveBookProgress> =
        progressRevision.map { getActiveBookProgress(dictKey) }

    override fun observeBookLearnedLowers(dictKey: String): Flow<Set<String>> =
        userDao.observeBookLearnedLowers(dictKey).distinctUntilChanged().map { it.toHashSet() }

    override suspend fun searchWords(query: String, dictKey: String?, limit: Int): List<WordEntry> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || limit <= 0) return emptyList()
        val rawLower = trimmed.lowercase()
        // 纯中文和符号直接查找字面值。含英文的释义仍按 LIKE 忽略大小写。
        val escapedRaw = if (trimmed == rawLower && rawLower.none { it in 'a'..'z' }) null
        else SearchQueryHelper.escapeLike(trimmed)
        val queryLimit = (limit * 3L).coerceIn(100L, Int.MAX_VALUE.toLong()).toInt()
        val results = LinkedHashMap<String, WordEntry>()

        // 短前缀用索引范围查找，较长的词根只扫描拼写索引。预装词库中超过 7 个字母的
        // 子串均不足默认的一页。任何不足一页的情况都回到完整搜索。
        val pattern = when {
            rawLower.length > 7 || !rawLower.all { it in 'a'..'z' } -> null
            rawLower.length <= 2 -> "$rawLower*"
            else -> "*$rawLower*"
        }
        suspend fun <T> collect(
            spellings: suspend (String) -> List<T>,
            full: suspend () -> List<T>,
            spelling: (T) -> String,
            decode: (T) -> WordEntry,
        ) {
            val head = pattern?.let { spellings(it).distinctBy(spelling) }.orEmpty()
            val rows = if (head.size >= limit) head.take(limit) else full()
            for (row in rows) {
                val key = spelling(row)
                if (key in results) continue
                val entry = decode(row)
                if (SearchQueryHelper.matchesWord(entry, trimmed)) results[key] = entry
            }
        }
        val custom = dictKey?.startsWith(WordRepository.CUSTOM_BOOK_PREFIX)
        if (custom != true) {
            collect(
                { catalogDao.searchSpellings(dictKey, rawLower, it, queryLimit) },
                { catalogDao.searchWords(dictKey, rawLower, escapedRaw, queryLimit) },
                CatalogWordEntity::wordLower,
            ) { it.toModel(json) }
        }
        if (custom != false) {
            collect(
                { userDao.searchCustomSpellings(dictKey, rawLower, it, queryLimit) },
                { userDao.searchCustomWords(dictKey, rawLower, escapedRaw, queryLimit) },
                CustomWordEntity::wordLower,
            ) { it.toModel(json) }
        }
        return results.values
            .sortedBy {
                when {
                    it.wordLower == rawLower -> 0
                    it.wordLower.startsWith(rawLower) -> 1
                    it.wordLower.contains(rawLower) -> 2
                    else -> 3
                }
            }
            .take(limit)
    }

    override suspend fun getProgress(wordLower: String): WordProgress? {
        val key = wordLower.trim().lowercase()
        if (key.isEmpty()) return null
        return userDao.getProgress(key)?.toModel()
    }

    override suspend fun getAllProgress(): List<WordProgress> {
        return userDao.getAllProgress().map { it.toModel() }
    }

    override suspend fun markWordLearned(wordLower: String, dateKey: String, nowMillis: Long, dictKey: String?): WordProgress =
        progressLock.withLock {
            val result = try {
                recordProgress(wordLower, dateKey, nowMillis, dictKey, learning = true)
            } catch (e: Throwable) {
                activeBook = null
                progressRevision.value++
                throw e
            }
            val book = activeBook
            val count = if (dictKey != null && book?.dictKey == dictKey && result.isLearned) unlearnedCounts.remove(result.wordLower) else null
            if (book != null && count != null) {
                activeBook = book.copy(learnedCount = (book.learnedCount + count).coerceAtMost(book.totalCount))
            }
            progressRevision.value++
            result
        }

    override suspend fun recordWordReviewed(wordLower: String, dateKey: String, nowMillis: Long, dictKey: String?): WordProgress =
        recordProgress(wordLower, dateKey, nowMillis, dictKey, learning = false)

    override suspend fun recordLearnedWordReviewed(wordLower: String, dateKey: String, nowMillis: Long) {
        recordProgress(wordLower, dateKey, nowMillis, dictKey = null, learning = false, onlyIfLearned = true)
    }

    private suspend fun recordProgress(
        wordLower: String, dateKey: String, nowMillis: Long, dictKey: String?, learning: Boolean, onlyIfLearned: Boolean = false,
    ): WordProgress {
        val key = wordLower.trim().lowercase()
        if (key.isEmpty()) return WordProgress(wordLower = key)
        val date = dateKey.trim().ifEmpty { StatsCalculator.formatDate(LocalDate.now()) }
        val time = nowMillis.coerceAtLeast(0L)
        fun updated(old: WordProgressEntity) = old.copy(
            learnedDate = if (learning) old.learnedDate ?: date else old.learnedDate,
            learnedMillis = if (learning && old.learnedDate == null) time else old.learnedMillis,
            lastReviewedMillis = if (learning) old.lastReviewedMillis else time,
            seenCount = old.seenCount.incrementCount(1),
        )
        lateinit var result: WordProgressEntity
        runInUserTransaction {
            val global = userDao.getProgress(key) ?: WordProgressEntity(key)
            if (onlyIfLearned && global.learnedDate.isNullOrBlank()) {
                result = global
                return@runInUserTransaction
            }
            val local = if (dictKey == null) global else {
                require(dictKey.isNotBlank())
                userDao.bookWord(dictKey, key)?.progress ?: WordProgressEntity(key)
            }
            if (learning && !local.learnedDate.isNullOrBlank()) {
                result = local
                return@runInUserTransaction
            }
            result = updated(local)
            val review = if (learning) 0 else 1
            if (dictKey != null) {
                userDao.saveBookProgress(listOf(BookProgressRow(dictKey, result)))
                bumpDailyStats(date, shownDelta = 1, learnedDelta = 1 - review, reviewedDelta = review, dictKey = dictKey)
            }
            userDao.upsertProgress(updated(global))
            // 同一拼写首次在另一本书中学到时，记录分书学习活动，全局不重复计新词或回顾。
            bumpDailyStats(date, shownDelta = 1, reviewedDelta = review,
                learnedDelta = if (learning && global.learnedDate.isNullOrBlank()) 1 else 0)
        }
        return result.toModel()
    }

    override suspend fun addStudySeconds(deltaSeconds: Int, dateKey: String, dictKey: String?) {
        if (deltaSeconds <= 0 || dateKey.isBlank()) return
        runInUserTransaction {
            bumpDailyStats(dateKey, studySecondsDelta = deltaSeconds)
            if (!dictKey.isNullOrBlank()) bumpDailyStats(dateKey, studySecondsDelta = deltaSeconds, dictKey = dictKey)
        }
    }

    override fun observeDays(dictKey: String?): Flow<List<DailyStat>> =
        if (dictKey == null) userDao.observeAllDailyStats().map { rows -> rows.map { it.toModel() } }
        else userDao.observeBookDays(dictKey).map { rows -> rows.map { it.day.toModel() } }

    override fun pendingAssignment() = userDao.pendingAssignment()

    override suspend fun assignLegacy(dictKey: String?) = changeBooksOrProgress {
        val words = dictKey?.let { key ->
            if (key.startsWith(WordRepository.CUSTOM_BOOK_PREFIX)) userDao.getCustomWordLowers(key)
            else getCatalogLowersCached(key)
        }?.toHashSet()
        runInUserTransaction {
            if (dictKey != null && words != null) {
                require(words.isNotEmpty()) { "词书已不存在或为空" }
                val existing = userDao.bookProgress(dictKey).associateBy { it.progress.wordLower }
                val matches = userDao.bookProgress("").map { it.progress }.filter {
                    it.wordLower in words && it.learnedDate != null && existing[it.wordLower]?.progress?.learnedDate == null
                }
                matches.chunked(500).forEach { rows ->
                    userDao.saveBookProgress(rows.map { BookProgressRow(dictKey, it) })
                    userDao.recordAssignments(rows.map { LegacyAssignment(it.wordLower, requireNotNull(it.learnedDate)) })
                }
                for ((date, rows) in matches.groupBy { requireNotNull(it.learnedDate) }) {
                    bumpDailyStats(date, learnedDelta = rows.size, shownDelta = rows.size, dictKey = dictKey)
                }
            }
            userDao.clearPending()
        }
    }

    override suspend fun exportBookLearning(): BookLearning {
        val byBook = userDao.allBookProgress().groupBy({ it.dictKey }, { it.progress.toModel() })
        return BookLearning(
            byBook - "",
            userDao.allBookDays().groupBy({ it.dictKey }, { it.day.toModel() }),
            byBook[""].orEmpty(),
            userDao.legacyAssignments().map { AssignedLegacyWord(it.wordLower, it.learnedDate) },
        )
    }

    override suspend fun getLearnedDateCounts(): List<DateWordCount> {
        val dates = userDao.learnedDatesByWord()
        return resolveExistingLowers(dates.keys).groupingBy { dates.getValue(it) }.eachCount()
            .map { (date, count) -> DateWordCount(date, count) }
            .sortedByDescending { it.dateKey }
    }

    override suspend fun getLearnedWordsByDates(dateKeys: Set<String>?): List<Pair<String, WordEntry>> {
        // 先按日期倒序分批，批内沿用数据库的日期、时间和拼写顺序，无需对所有单词二次排序。
        val rows = if (dateKeys == null) userDao.getAllLearnedProgress()
        else dateKeys.sortedDescending().chunked(QUERY_BATCH).flatMap { userDao.getLearnedProgressByDates(it) }
        if (rows.isEmpty()) return emptyList()
        val resolved = resolveWordEntriesByLowers(rows.map { it.wordLower })
        return rows.mapNotNull { row ->
            val date = row.learnedDate?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val entry = resolved[row.wordLower] ?: return@mapNotNull null
            date to entry
        }
    }

    override suspend fun getBookLearnedWordsOn(dictKey: String, dateKey: String): List<WordEntry> {
        // 分书的首次学习日期和释义都可能与全局不同。只取当天的拼写，不改动播放中的词池。
        val times = userDao.learnedTimesOn(dictKey, dateKey)
        if (times.isEmpty()) return emptyList()
        val batches = times.keys.chunked(QUERY_BATCH)
        val words = if (dictKey.startsWith(WordRepository.CUSTOM_BOOK_PREFIX)) {
            batches.flatMap { userDao.getCustomWordsByLowers(dictKey, it) }
                .sortedBy { it.seqIndex }.distinctBy { it.wordLower }.map { it.toModel(json) }
        } else {
            batches.flatMap { catalogDao.getWordsByLowers(dictKey, it) }
                .sortedBy { it.seqIndex }.map { it.toModel(json) }
        }
        // 相同学习时间沿用书内顺序。
        return words.sortedByDescending { times.getValue(it.wordLower).coerceAtLeast(0L) }
    }

    // 累计学习数包含删除自定义词书后仍保留的学习记录。
    override fun observeLifetimeCount(): Flow<Int> = userDao.observeLifetimeCount()

    override fun observeLearnedWordCount(): Flow<Int> = learnedCounts(userDao.observeLearnedLowers())

    override fun observeRecentLearnedCount(dateKeys: Set<String>): Flow<Int> {
        val dates = dateKeys.filterNot { it.isBlank() }
        if (dates.isEmpty()) return flowOf(0)
        val lowers = if (dates.size <= QUERY_BATCH) userDao.observeLearnedLowersByDates(dates)
        else combine(dates.chunked(QUERY_BATCH).map(userDao::observeLearnedLowersByDates)) { it.flatMap { batch -> batch } }
        return learnedCounts(lowers)
    }

    // 回顾只改次数和时间，拼写列表不变时无需再次核对词库。自定义词书变动仍要重新核对。
    private fun learnedCounts(lowers: Flow<List<String>>) =
        combine(lowers.distinctUntilChanged(), userDao.observeAllCustomBooks()) { words, _ ->
            resolveExistingLowers(words).size
        }

    // 维护默认生词本与自建单词本。
    override suspend fun ensureDefaultWordbook() {
        userDao.insertWordbookIgnore(
            WordbookEntity(
                id = WordbookIds.DEFAULT_VOCAB,
                name = WordbookIds.DEFAULT_VOCAB_NAME,
                isDefault = true,
                createdMillis = 0L,
                sortOrder = 0,
            ),
        )
    }

    override suspend fun getAllWordbooks(): List<WordbookMeta> {
        ensureDefaultWordbook()
        return mapWordbooksWithExistingCounts(
            books = userDao.getAllWordbooks(),
            entries = userDao.getAllWordbookEntries(),
        )
    }

    override fun observeWordbooks(): Flow<List<WordbookMeta>> {
        return combine(
            userDao.observeWordbooks(),
            userDao.observeAllWordbookEntries(),
            userDao.observeAllCustomBooks(),
        ) { books, entries, _ ->
            mapWordbooksWithExistingCounts(books, entries)
        }.onStart { ensureDefaultWordbook() }
    }

    override fun observeWordbookCount(): Flow<Int> =
        userDao.observeWordbookCount().onStart { ensureDefaultWordbook() }

    override fun observeWordbookHeader(bookId: String): Flow<WordbookHeader?> =
        userDao.observeWordbookHeader(bookId).onStart { ensureDefaultWordbook() }

    private suspend fun mapWordbooksWithExistingCounts(
        books: List<WordbookEntity>,
        entries: List<WordbookEntryEntity>,
    ): List<WordbookMeta> {
        val existingLowers = resolveExistingLowers(entries.map { it.wordLower })
        val counts = entries.asSequence().filter { it.wordLower in existingLowers }.groupingBy { it.bookId }.eachCount()
        // 两次查询都按默认标记、排序值、创建时间和编号排列，确保列表顺序一致。
        return books.map { it.toMeta(counts[it.id] ?: 0) }
    }

    private fun WordbookEntity.toMeta(count: Int) = WordbookMeta(id, name, isDefault, count, createdMillis)

    override suspend fun createWordbook(name: String, nowMillis: Long): WordbookMeta {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "词本名称不能为空" }
        lateinit var created: WordbookEntity
        runInUserTransaction {
            ensureDefaultWordbook()
            val existing = userDao.getAllWordbooks()
            require(existing.none { it.name.trim().equals(trimmed, ignoreCase = true) }) {
                "词本名称「$trimmed」已存在"
            }
            val nextSortOrder = (existing.maxOfOrNull { it.sortOrder } ?: 0) + 1
            val id = "wb_" + UUID.randomUUID().toString().replace("-", "").take(12)
            created = WordbookEntity(
                id = id,
                name = trimmed,
                isDefault = false,
                createdMillis = nowMillis,
                sortOrder = nextSortOrder,
            )
            userDao.insertWordbookIgnore(created)
        }
        return created.toMeta(0)
    }

    override suspend fun renameWordbook(bookId: String, newName: String) {
        require(bookId != WordbookIds.DEFAULT_VOCAB) { "默认生词本不可重命名" }
        val trimmed = newName.trim()
        require(trimmed.isNotEmpty()) { "词本名称不能为空" }
        runInUserTransaction {
            ensureDefaultWordbook()
            val existing = userDao.getAllWordbooks()
            require(existing.any { it.id == bookId }) { "词本不存在" }
            require(existing.none { it.id != bookId && it.name.trim().equals(trimmed, ignoreCase = true) }) {
                "词本名称「$trimmed」已存在"
            }
            userDao.renameWordbook(bookId, trimmed)
        }
    }

    override suspend fun deleteWordbook(bookId: String) {
        require(bookId != WordbookIds.DEFAULT_VOCAB) { "默认生词本不可删除" }
        runInUserTransaction {
            userDao.deleteWordbookEntries(bookId)
            userDao.deleteWordbook(bookId)
        }
    }

    override suspend fun isWordInDefaultVocab(wordLower: String): Boolean {
        val key = wordLower.trim().lowercase()
        if (key.isEmpty()) return false
        return userDao.isWordInWordbook(WordbookIds.DEFAULT_VOCAB, key)
    }

    override fun observeDefaultFavoriteLowers(): Flow<Set<String>> {
        return userDao.observeWordbookWordLowers(WordbookIds.DEFAULT_VOCAB).map { it.toSet() }
    }

    override suspend fun toggleDefaultFavorite(wordLower: String, nowMillis: Long): Boolean {
        val key = wordLower.trim().lowercase()
        if (key.isEmpty()) return false
        var isNowFav = false
        runInUserTransaction {
            ensureDefaultWordbook()
            val book = WordbookIds.DEFAULT_VOCAB
            isNowFav = !userDao.isWordInWordbook(book, key)
            if (isNowFav) userDao.upsertWordbookEntry(WordbookEntryEntity(book, key, nowMillis))
            else userDao.deleteWordbookEntry(book, key)
        }
        return isNowFav
    }

    override suspend fun getWordbookIdsForWord(wordLower: String): Set<String> {
        val key = wordLower.trim().lowercase()
        if (key.isEmpty()) return emptySet()
        return userDao.getWordbookIdsForWord(key).toSet()
    }

    override suspend fun setWordbooksForWord(
        wordLower: String,
        bookIds: Set<String>,
        nowMillis: Long,
    ) {
        val key = wordLower.trim().lowercase()
        if (key.isEmpty()) return
        runInUserTransaction {
            ensureDefaultWordbook()
            val validIds = userDao.getAllWordbooks().mapTo(HashSet()) { it.id }
            val targetIds = bookIds.filterTo(LinkedHashSet()) { it in validIds }
            val existing = userDao.getWordbookIdsForWord(key).toSet()
            for (id in existing - targetIds) userDao.deleteWordbookEntry(id, key)
            for (id in targetIds - existing) userDao.upsertWordbookEntry(WordbookEntryEntity(id, key, nowMillis))
        }
    }

    override suspend fun addWordToWordbook(bookId: String, wordLower: String, nowMillis: Long) {
        val key = wordLower.trim().lowercase()
        if (key.isEmpty()) return
        runInUserTransaction {
            if (bookId == WordbookIds.DEFAULT_VOCAB) {
                ensureDefaultWordbook()
            }
            if (userDao.getWordbook(bookId) == null) return@runInUserTransaction
            userDao.upsertWordbookEntriesIgnore(listOf(WordbookEntryEntity(bookId, key, nowMillis)))
        }
    }

    override suspend fun removeWordFromWordbook(bookId: String, wordLower: String) {
        val key = wordLower.trim().lowercase()
        if (key.isEmpty()) return
        userDao.deleteWordbookEntry(bookId, key)
    }

    override suspend fun getWordsInWordbook(bookId: String): List<WordEntry> {
        val lowers = userDao.getWordbookWordLowers(bookId)
        return resolveOrderedWordEntries(lowers)
    }

    override fun observeWordsInWordbook(bookId: String): Flow<List<WordEntry>> {
        return combine(
            userDao.observeWordbookWordLowers(bookId).distinctUntilChanged(),
            userDao.observeAllCustomBooks(),
        ) { lowers, _ ->
            resolveOrderedWordEntries(lowers)
        }
    }

    override suspend fun getAllWordbookExportData(): Pair<List<WordbookMeta>, Map<String, List<Pair<String, Long>>>> {
        ensureDefaultWordbook()
        val books = userDao.getAllWordbooks()
        val entries = userDao.getAllWordbookEntries()
        return mapWordbooksWithExistingCounts(books, entries) to
            entries.groupBy({ it.bookId }, { it.wordLower to it.addedMillis })
    }

    // 维护搜索历史。
    override suspend fun recordSearchHistory(word: WordEntry, nowMillis: Long) {
        val key = word.wordLower.trim().lowercase()
        if (key.isEmpty()) return
        val display = word.word.trim().ifEmpty { key }
        runInUserTransaction {
            userDao.upsertSearchHistory(
                SearchHistoryEntity(
                    wordLower = key,
                    displayWord = display,
                    searchedMillis = nowMillis,
                ),
            )
            userDao.trimSearchHistory(limit = SEARCH_HISTORY_LIMIT)
        }
    }

    override fun observeSearchHistory(): Flow<List<Pair<SearchHistoryItem, WordEntry?>>> {
        return combine(
            userDao.observeSearchHistory(limit = SEARCH_HISTORY_LIMIT),
            userDao.observeAllCustomBooks(),
        ) { historyEntities, _ ->
            val resolved = resolveWordEntriesByLowers(historyEntities.map { it.wordLower })
            historyEntities.map { entity ->
                val item = SearchHistoryItem(
                    wordLower = entity.wordLower,
                    displayWord = entity.displayWord,
                    searchedMillis = entity.searchedMillis,
                )
                item to resolved[entity.wordLower]
            }
        }
    }

    override suspend fun clearSearchHistory() {
        userDao.clearSearchHistory()
    }

    // 恢复的计数可能已经达到存储上限。
    private fun Int.incrementCount(delta: Int): Int =
        (toLong() + delta).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

    private suspend fun bumpDailyStats(
        dateKey: String = StatsCalculator.formatDate(LocalDate.now()),
        shownDelta: Int = 0,
        learnedDelta: Int = 0,
        reviewedDelta: Int = 0,
        studySecondsDelta: Int = 0,
        dictKey: String? = null,
    ) {
        val cleanDate = dateKey.trim()
        if (cleanDate.isEmpty()) return
        val existing = if (dictKey == null) userDao.getDailyStat(cleanDate) else userDao.bookDay(dictKey, cleanDate)?.day
        val next = DailyStatEntity(
            dateKey = cleanDate,
            learnedCount = (existing?.learnedCount ?: 0).incrementCount(learnedDelta),
            reviewedCount = (existing?.reviewedCount ?: 0).incrementCount(reviewedDelta),
            studySeconds = (existing?.studySeconds ?: 0).incrementCount(studySecondsDelta),
            shownCount = (existing?.shownCount ?: 0).incrementCount(shownDelta),
        )
        if (dictKey == null) userDao.upsertDailyStat(next)
        else userDao.saveBookDays(listOf(BookDailyRow(dictKey, next)))
    }

    override suspend fun getStatsSummary(rangeDays: Int, today: LocalDate): StatsSummary {
        return StatsCalculator.buildSummary(getAllDailyStats(), observeLearnedWordCount().first(), today, rangeDays)
    }

    // 计时器可单独改变每日时长，更新统计时还要观察每日记录。
    override fun observeStatsSummary(rangeDays: Int): Flow<StatsSummary> =
        combine(userDao.observeAllDailyStats(), observeLearnedWordCount()) { daily, count ->
            StatsCalculator.buildSummary(daily.map { it.toModel() }, count, LocalDate.now(), rangeDays)
        }

    override suspend fun getAllDailyStats(): List<DailyStat> {
        return userDao.getAllDailyStats().map { it.toModel() }
    }

    override suspend fun getTodayDailyStat(dateKey: String, dictKey: String?): DailyStat? {
        val cleanDate = dateKey.trim()
        if (cleanDate.isEmpty()) return null
        return if (dictKey == null) userDao.getDailyStat(cleanDate)?.toModel()
        else userDao.bookDay(dictKey, cleanDate)?.day?.toModel()
    }

    override suspend fun restoreLearningData(progress: List<WordProgress>, dailyStats: List<DailyStat>, mode: RestoreMode) =
        restoreLearningData(progress, dailyStats, mode, isLegacyWordbookFormat = true)

    override suspend fun restoreLearningData(
        progress: List<WordProgress>,
        dailyStats: List<DailyStat>,
        mode: RestoreMode,
        wordbooks: List<WordbookMeta>,
        wordbookEntries: Map<String, List<Pair<String, Long>>>,
        isLegacyWordbookFormat: Boolean,
        customBooks: List<CustomBookBundle>,
        learning: BookLearning?,
        beforeCommit: suspend () -> Unit,
    ) = changeBooksOrProgress {
        runInUserTransaction {
            ensureDefaultWordbook()
            val incoming = progress.filter { it.isLearned || it.lastReviewedMillis > 0 || it.seenCount > 0 }
            if (mode == RestoreMode.OVERWRITE) {
                userDao.resetAllLearningData()
                if (isLegacyWordbookFormat) {
                    userDao.deleteWordbookEntries(WordbookIds.DEFAULT_VOCAB)
                } else {
                    userDao.clearAllWordbookEntries()
                    userDao.deleteNonDefaultWordbooks()
                }
                ensureDefaultWordbook()
            }
            val merge = mode != RestoreMode.OVERWRITE
            val previous = if (merge) getAllProgress() else emptyList()
            val finalProgress = BackupMerger.mergeProgress(previous, incoming)
            val finalDaily = mergeLearningDays(
                if (merge) getAllDailyStats() else emptyList(), dailyStats, previous, incoming, finalProgress,
            )

            finalProgress.chunked(500).forEach { chunk ->
                userDao.upsertProgressBatch(chunk.map { it.toEntity() })
            }
            finalDaily.chunked(500).forEach { chunk ->
                userDao.upsertDailyStatBatch(chunk.map { it.toEntity() })
            }

            val local = if (merge) exportBookLearning() else BookLearning()
            val source = learning ?: BookLearning(pending = incoming.filter { it.isLearned })
            val assigned = (local.assigned + source.assigned).toMutableSet()
            val pending = BackupMerger.mergeProgress(local.pending, source.pending).filter { it.isLearned }
            val pendingKeys = pending.mapTo(HashSet()) { AssignedLegacyWord(it.wordLower, requireNotNull(it.learnedDate)) }
            // 缺少时间戳的旧桌面备份以导入日补齐日期。
            // 跨日重复导入时，补出的日期无法唯一标识原记录。
            val undated = pending.filter { it.learnedMillis == 0L }.mapTo(HashSet()) { it.wordLower }
            for (key in local.progress.keys + source.progress.keys + source.days.keys) {
                val current = local.progress[key].orEmpty()
                val imported = source.progress[key].orEmpty()
                val combined = BackupMerger.mergeProgress(current, imported)
                // 早期第 4 版备份没有关联历史。即使合并改变了单词在本书的首次学习日期，
                // 也要保留此前已匹配的关联关系。
                val dates = combined.associate { it.wordLower to it.learnedDate }
                for (row in current.asSequence() + imported.asSequence()) {
                    val identity = AssignedLegacyWord(row.wordLower, row.learnedDate ?: continue)
                    if (identity in pendingKeys || row.wordLower in undated || dates[row.wordLower] != row.learnedDate) {
                        assigned.add(identity)
                    }
                }
                if (key !in source.progress && key !in source.days) continue
                combined.chunked(500).forEach { chunk ->
                    userDao.saveBookProgress(chunk.map { BookProgressRow(key, it.toEntity()) })
                }
                mergeLearningDays(local.days[key].orEmpty(), source.days[key].orEmpty(), current, imported, combined)
                    .chunked(500).forEach { chunk ->
                        userDao.saveBookDays(chunk.map { BookDailyRow(key, it.toEntity()) })
                    }
            }
            // 双向核对历史关联，防止再次合并同一份快照后，
            // 已经分配到词书的旧记录重新出现在待分配列表里。
            userDao.clearPending()
            (assigned - local.assigned.toSet()).chunked(500).forEach { rows ->
                userDao.recordAssignments(rows.map { LegacyAssignment(it.wordLower, it.learnedDate) })
            }
            val claimedWords = assigned.mapTo(HashSet()) { it.wordLower }
            pending.filter {
                if (it.learnedMillis == 0L) it.wordLower !in claimedWords
                else AssignedLegacyWord(it.wordLower, requireNotNull(it.learnedDate)) !in assigned
            }.chunked(500).forEach { chunk ->
                userDao.saveBookProgress(chunk.map {
                    BookProgressRow("", it.copy(lastReviewedMillis = 0L, seenCount = 1).toEntity())
                })
            }
            restoreWordbooksAndEntries(wordbooks, wordbookEntries, isLegacyWordbookFormat)
            for (book in customBooks) writeCustomBook(book.dictKey, book.name, book.words)
            beforeCommit()
        }
    }

    private fun mergeLearningDays(
        local: List<DailyStat>, incoming: List<DailyStat>,
        before: List<WordProgress>, imported: List<WordProgress>, merged: List<WordProgress>,
    ): List<DailyStat> {
        val daily = BackupMerger.mergeDailyStats(local, incoming)
        fun counts(words: List<WordProgress>) = words.mapNotNull { it.learnedDate }.groupingBy { it }.eachCount()
        val firstDates = counts(merged)
        // 保留无法从逐词记录还原的历史汇总。
        fun legacyFloor(days: List<DailyStat>, words: List<WordProgress>): Map<String, Int> {
            val known = counts(words)
            return days.filter { it.learnedCount > (known[it.dateKey] ?: 0) }
                .associate { it.dateKey to it.learnedCount }
        }
        val a = legacyFloor(local, before)
        val b = legacyFloor(incoming, imported)
        // 旧备份可能只记录首次学习日期，缺少对应的每日统计。
        // 为全局和分书统计补齐缺失日期，保证各统计视图口径一致。
        val missing = firstDates.keys - daily.map { it.dateKey }.toSet()
        return (daily + missing.map { DailyStat(it) }).map { day ->
            val key = day.dateKey
            val learned = maxOf(firstDates[key] ?: 0, a[key] ?: 0, b[key] ?: 0)
            day.copy(learnedCount = learned, shownCount = maxOf(learned, day.shownCount))
        }
    }

    private suspend fun restoreWordbooksAndEntries(
        wordbooks: List<WordbookMeta>,
        wordbookEntries: Map<String, List<Pair<String, Long>>>,
        isLegacyWordbookFormat: Boolean,
    ) {
        val idRemap = HashMap<String, String>()
        if (wordbooks.isNotEmpty()) {
            val existingBooks = userDao.getAllWordbooks()
            var nextSort = (existingBooks.maxOfOrNull { it.sortOrder } ?: 0) + 1
            val byId = existingBooks.associateBy { it.id }.toMutableMap()
            val byNameLower = existingBooks.associateBy { it.name.trim().lowercase() }.toMutableMap()

            for (wb in wordbooks) {
                if (wb.id == WordbookIds.DEFAULT_VOCAB || wb.isDefault) {
                    idRemap[wb.id] = WordbookIds.DEFAULT_VOCAB
                    continue
                }
                if (isLegacyWordbookFormat) continue
                val trimmedName = wb.name.trim()
                if (wb.id.isBlank() || trimmedName.isEmpty()) continue
                val existingById = byId[wb.id]
                if (existingById != null) {
                    idRemap[wb.id] = existingById.id
                    continue
                }
                val existingByName = byNameLower[trimmedName.lowercase()]
                if (existingByName != null) {
                    idRemap[wb.id] = existingByName.id
                    continue
                }
                val entity = WordbookEntity(
                    id = wb.id,
                    name = trimmedName,
                    isDefault = false,
                    createdMillis = wb.createdMillis.coerceAtLeast(0L),
                    sortOrder = nextSort++,
                )
                userDao.insertWordbookIgnore(entity)
                byId[entity.id] = entity
                byNameLower[trimmedName.lowercase()] = entity
                idRemap[wb.id] = wb.id
            }
        }

        if (wordbookEntries.isNotEmpty()) {
            val validBookIds = if (isLegacyWordbookFormat) {
                setOf(WordbookIds.DEFAULT_VOCAB)
            } else {
                userDao.getAllWordbooks().mapTo(HashSet()) { it.id }
            }
            val dedupIncoming = LinkedHashMap<Pair<String, String>, Long>()
            for ((rawBookId, items) in wordbookEntries) {
                val targetBookId = idRemap[rawBookId] ?: rawBookId
                if (targetBookId !in validBookIds) continue
                for ((rawWord, addedMillis) in items) {
                    val lower = rawWord.trim().lowercase()
                    if (lower.isEmpty()) continue
                    val cleanMillis = addedMillis.coerceAtLeast(0L)
                    val key = targetBookId to lower
                    val prev = dedupIncoming[key]
                    dedupIncoming[key] = if (prev == null) cleanMillis else max(prev, cleanMillis)
                }
            }
            if (dedupIncoming.isNotEmpty()) {
                val existingMillis = userDao.getAllWordbookEntries()
                    .associate { (it.bookId to it.wordLower) to it.addedMillis }
                val toInsert = mutableListOf<WordbookEntryEntity>()
                for ((key, incomingAdded) in dedupIncoming) {
                    val existingAdded = existingMillis[key]
                    val entity = WordbookEntryEntity(
                        bookId = key.first,
                        wordLower = key.second,
                        addedMillis = incomingAdded,
                    )
                    if (existingAdded == null) {
                        toInsert.add(entity)
                    } else if (incomingAdded > existingAdded) {
                        userDao.upsertWordbookEntry(entity)
                    }
                }
                toInsert.chunked(500).forEach { chunk ->
                    userDao.upsertWordbookEntriesIgnore(chunk)
                }
            }
        }
    }

    override suspend fun resetAllLearningData() = changeBooksOrProgress {
        userDao.resetAllLearningData()
    }

    override suspend fun saveCustomBook(dictKey: String, name: String, words: List<WordEntry>) = changeBooksOrProgress {
        runInUserTransaction { writeCustomBook(dictKey, name, words) }
    }

    private suspend fun writeCustomBook(dictKey: String, name: String, words: List<WordEntry>) {
        val normalizedKey = if (dictKey.startsWith(WordRepository.CUSTOM_BOOK_PREFIX)) {
            dictKey
        } else {
            WordRepository.CUSTOM_BOOK_PREFIX + dictKey
        }
        userDao.deleteCustomBookWithWords(normalizedKey)
        userDao.insertCustomBook(
            CustomBookEntity(
                dictKey = normalizedKey,
                name = name,
                wordCount = words.size,
                createdMillis = System.currentTimeMillis(),
            ),
        )
        words.chunked(500).forEachIndexed { chunkIdx, chunk ->
            val baseSeq = chunkIdx * 500
            val entities = chunk.mapIndexed { idx, w ->
                CustomWordEntity(
                    dictKey = normalizedKey,
                    seqIndex = baseSeq + idx,
                    word = w.word,
                    wordLower = w.wordLower,
                    usPhonetic = w.usPhonetic,
                    ukPhonetic = w.ukPhonetic,
                    transJson = json.encodeToString(w.trans),
                    sentsJson = json.encodeToString(w.sentences),
                    examsJson = json.encodeToString(w.exams),
                )
            }
            userDao.insertCustomWords(entities)
        }
    }

    override suspend fun renameCustomBook(dictKey: String, newName: String) = changeBooksOrProgress {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return@changeBooksOrProgress
        userDao.renameCustomBook(dictKey, trimmed)
    }

    override suspend fun deleteCustomBook(dictKey: String) = changeBooksOrProgress {
        userDao.deleteCustomBookWithWords(dictKey)
    }

    override suspend fun getAllCustomBookBundles(): List<CustomBookBundle> {
        return userDao.getAllCustomBooks().map { book ->
            val words = userDao.getAllCustomWordsForBook(book.dictKey).map { it.toModel(json) }
            CustomBookBundle(dictKey = book.dictKey, name = book.name, words = words)
        }
    }

    // 大批量核对时只保留只读词库的去重拼写，不缓存可变的导入词或释义。
    @Volatile private var catalogVocabulary: Set<String>? = null

    private suspend fun resolveExistingLowers(wordLowers: Collection<String>): Set<String> {
        if (wordLowers.isEmpty()) return emptySet()
        val words = wordLowers.toHashSet()
        val catalog = catalogVocabulary ?: if (words.size < CATALOG_CACHE_THRESHOLD) {
            words.chunked(QUERY_BATCH).flatMapTo(HashSet()) { catalogDao.existingWordLowers(it) }
        } else {
            catalogDao.allWordLowers().toHashSet().also { catalogVocabulary = it }
        }
        val remaining = words.filterNot { it in catalog }
        if (remaining.isEmpty()) return words
        words.retainAll(catalog)
        for (chunk in remaining.chunked(QUERY_BATCH)) words.addAll(userDao.existingCustomWordLowers(chunk))
        return words
    }

    private suspend fun resolveWordEntriesByLowers(wordLowers: List<String>): Map<String, WordEntry> {
        if (wordLowers.isEmpty()) return emptyMap()
        val map = HashMap<String, WordEntry>(wordLowers.size)
        // 学习记录、单本词本和搜索历史都以拼写为唯一键。
        for (chunk in wordLowers.chunked(QUERY_BATCH)) {
            for (c in catalogDao.getFirstWordsByLowers(chunk)) {
                map.putIfAbsent(c.wordLower, c.toModel(json))
            }
            val remaining = chunk.filter { it !in map }
            if (remaining.isNotEmpty()) {
                for (cw in userDao.getFirstCustomWordsByLowers(remaining)) {
                    map.putIfAbsent(cw.wordLower, cw.toModel(json))
                }
            }
        }
        return map
    }

    private suspend fun resolveOrderedWordEntries(orderedLowers: List<String>): List<WordEntry> {
        val resolved = resolveWordEntriesByLowers(orderedLowers)
        return orderedLowers.mapNotNull { resolved[it] }
    }

    private companion object {
        const val QUERY_BATCH = 500
        // 约 4 批后，读取全部去重拼写的开销才与分批查询相当。
        const val CATALOG_CACHE_THRESHOLD = 2_000
        const val SEARCH_HISTORY_LIMIT = 50
    }
}

private fun CatalogWordEntity.toModel(json: Json): WordEntry = WordEntry(
    id = id,
    dictKey = dictKey,
    word = word,
    wordLower = wordLower,
    usPhonetic = usPhonetic,
    ukPhonetic = ukPhonetic,
    // 单个可选字段损坏时仍保留拼写和其余可读内容，避免中断整组词的加载。
    trans = runCatching { json.decodeFromString<List<TransItem>>(transJson) }.getOrDefault(emptyList()),
    // 预装库只保存词条和释义，导入词书的例句与真题由用户库单独解码。
    sentences = emptyList(),
    exams = emptyList(),
)

private fun CustomWordEntity.toModel(json: Json): WordEntry = WordEntry(
    id = id + WordRepository.CUSTOM_ID_OFFSET,
    dictKey = dictKey,
    word = word,
    wordLower = wordLower,
    usPhonetic = usPhonetic,
    ukPhonetic = ukPhonetic,
    trans = runCatching { json.decodeFromString<List<TransItem>>(transJson) }.getOrDefault(emptyList()),
    sentences = runCatching { json.decodeFromString<List<SentenceItem>>(sentsJson) }.getOrDefault(emptyList()),
    exams = runCatching { json.decodeFromString<List<ExamItem>>(examsJson) }.getOrDefault(emptyList()),
)

private fun WordProgressEntity.toModel(): WordProgress = WordProgress(
    wordLower = wordLower,
    learnedDate = learnedDate,
    learnedMillis = learnedMillis.coerceAtLeast(0L),
    lastReviewedMillis = lastReviewedMillis.coerceAtLeast(0L),
    seenCount = seenCount.coerceAtLeast(0),
)

private fun WordProgress.toEntity(): WordProgressEntity = WordProgressEntity(
    wordLower = wordLower.trim().lowercase(),
    learnedDate = learnedDate?.trim()?.takeIf { it.isNotEmpty() },
    learnedMillis = learnedMillis.coerceAtLeast(0L),
    lastReviewedMillis = lastReviewedMillis.coerceAtLeast(0L),
    seenCount = seenCount.coerceAtLeast(0),
)

private fun DailyStatEntity.toModel(): DailyStat = DailyStat(
    dateKey = dateKey,
    learnedCount = learnedCount,
    reviewedCount = reviewedCount,
    studySeconds = studySeconds,
    shownCount = shownCount,
)

private fun DailyStat.toEntity(): DailyStatEntity = DailyStatEntity(
    dateKey = dateKey.trim(),
    learnedCount = learnedCount.coerceAtLeast(0),
    reviewedCount = reviewedCount.coerceAtLeast(0),
    studySeconds = studySeconds.coerceAtLeast(0),
    shownCount = shownCount.coerceAtLeast(0),
)
