package io.github.wordbar.data
import io.github.wordbar.data.user.BookDailyRow
import io.github.wordbar.data.user.LegacyAssignment
import io.github.wordbar.data.user.BookProgressRow

import io.github.wordbar.data.catalog.CatalogDao
import io.github.wordbar.data.catalog.CatalogWordEntity
import io.github.wordbar.data.catalog.DictBookEntity
import io.github.wordbar.data.catalog.WordIdKey
import io.github.wordbar.data.user.CustomBookEntity
import io.github.wordbar.data.user.CustomWordEntity
import io.github.wordbar.data.user.DailyStatEntity
import io.github.wordbar.data.user.SearchHistoryEntity
import io.github.wordbar.data.user.UserDao
import io.github.wordbar.data.user.WordProgressEntity
import io.github.wordbar.data.user.WordbookEntity
import io.github.wordbar.data.user.WordbookEntryEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

// 保留真实查询的顺序与分页约定，使队列和索引测试可以在 JVM 上运行。
internal class InMemoryCatalogDao(
    books: List<DictBookEntity> = defaultBooks(),
    words: List<CatalogWordEntity> = defaultWords(),
) : CatalogDao {
    var wordLowersQueries = 0
    private val books = books.toList()
    private val words = words.toList()

    override suspend fun getAllBooks(): List<DictBookEntity> = books.sortedBy { it.sortOrder }

    override suspend fun getBook(dictKey: String): DictBookEntity? = books.find { it.dictKey == dictKey }

    override suspend fun getWordIdsForDict(dictKey: String): List<WordIdKey> =
        words.filter { it.dictKey == dictKey }.sortedBy { it.seqIndex }.map { WordIdKey(it.id, it.wordLower) }

    override suspend fun getWordById(id: Long): CatalogWordEntity? = words.find { it.id == id }

    var membershipQueries = 0
    override suspend fun existingWordLowers(wordLowers: List<String>): List<String> {
        membershipQueries++
        return words.map { it.wordLower }.intersect(wordLowers.toSet()).toList()
    }

    override suspend fun getWordsForDictPaged(dictKey: String, limit: Int, offset: Int): List<CatalogWordEntity> =
        words.filter { it.dictKey == dictKey }.sortedBy { it.seqIndex }.drop(offset).take(limit)

    override suspend fun getWordsForDictAlphabetical(dictKey: String): List<CatalogWordEntity> =
        words.filter { it.dictKey == dictKey }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.wordLower })

    override suspend fun getFirstWordByLower(wordLower: String): CatalogWordEntity? =
        words.firstOrNull { it.wordLower == wordLower }

    var batchWordReads = 0
    override suspend fun getFirstWordsByLowers(wordLowers: List<String>): List<CatalogWordEntity> {
        batchWordReads++
        val set = wordLowers.toHashSet()
        return words.filter { it.wordLower in set }.distinctBy { it.wordLower }
    }

    override suspend fun searchWords(
        dictKey: String?,
        rawLower: String,
        escapedLower: String,
        escapedRaw: String,
        limit: Int,
    ): List<CatalogWordEntity> {
        return words.filter { w ->
            (dictKey == null || w.dictKey == dictKey) &&
                (w.wordLower.contains(rawLower) || w.transJson.contains(rawLower, ignoreCase = true))
        }.take(limit)
    }

    override suspend fun getWordLowersForDict(dictKey: String): List<String> {
        wordLowersQueries++
        return words.filter { it.dictKey == dictKey }.map { it.wordLower }
    }

    companion object {
        fun defaultBooks(): List<DictBookEntity> = listOf(
            DictBookEntity("CET4", "大学英语四级", 2, 0),
        )

        fun defaultWords(): List<CatalogWordEntity> = listOf(
            CatalogWordEntity(
                id = 1L,
                dictKey = "CET4",
                seqIndex = 0,
                word = "inspect",
                wordLower = "inspect",
                usPhonetic = "ɪnˈspekt",
                ukPhonetic = "",
                transJson = """[{"pos":"v","tran":"检查，视察"}]""",
            ),
            CatalogWordEntity(
                id = 2L,
                dictKey = "CET4",
                seqIndex = 1,
                word = "vivid",
                wordLower = "vivid",
                usPhonetic = "ˈvɪvɪd",
                ukPhonetic = "",
                transJson = """[{"pos":"adj","tran":"生动的"}]""",
            ),
        )
    }
}

internal class InMemoryUserDao : UserDao {
    private val assignments = linkedSetOf<LegacyAssignment>()
    override suspend fun legacyAssignments() = assignments.toList()
    override suspend fun recordAssignments(rows: List<LegacyAssignment>) { assignments.addAll(rows) }
    override suspend fun clearAssignments() { assignments.clear() }
    private val scoped = MutableStateFlow<Map<Pair<String, String>, BookProgressRow>>(emptyMap())
    private val scopedDays = MutableStateFlow<Map<Pair<String, String>, BookDailyRow>>(emptyMap())
    override suspend fun allBookProgress() = scoped.value.values.toList()
    override suspend fun bookProgress(key: String) = allBookProgress().filter { it.dictKey == key }
    override suspend fun bookWord(key: String, word: String) = scoped.value[key to word]
    override suspend fun saveBookProgress(rows: List<BookProgressRow>) {
        scoped.value += rows.associateBy { it.dictKey to it.progress.wordLower }
    }
    override fun pendingAssignment() = scoped.map { rows -> rows.keys.count { it.first.isEmpty() } }
    override suspend fun clearPending() { scoped.value = scoped.value.filterKeys { it.first.isNotEmpty() } }
    override suspend fun clearBookProgress() { scoped.value = emptyMap() }
    override suspend fun allBookDays() = scopedDays.value.values.toList()
    override fun observeBookDays(key: String) = scopedDays.map { rows ->
        rows.values.filter { it.dictKey == key }.sortedBy { it.day.dateKey }
    }
    override suspend fun bookDay(key: String, date: String) = scopedDays.value[key to date]
    override suspend fun saveBookDays(rows: List<BookDailyRow>) {
        scopedDays.value += rows.associateBy { it.dictKey to it.day.dateKey }
    }
    override suspend fun clearBookDays() { scopedDays.value = emptyMap() }

    private var nextCustomWordId = 1L
    private val progress = LinkedHashMap<String, WordProgressEntity>()
    private val daily = LinkedHashMap<String, DailyStatEntity>()
    private val customBooks = LinkedHashMap<String, CustomBookEntity>()
    private val customWords = mutableListOf<CustomWordEntity>()
    private val wordbooks = LinkedHashMap<String, WordbookEntity>()
    private val wordbookEntries = LinkedHashMap<Pair<String, String>, WordbookEntryEntity>()
    private val searchHistory = LinkedHashMap<String, SearchHistoryEntity>()

    private val progressFlow = MutableStateFlow<List<WordProgressEntity>>(emptyList())
    private val dailyFlow = MutableStateFlow<List<DailyStatEntity>>(emptyList())
    private val customBooksFlow = MutableStateFlow<List<CustomBookEntity>>(emptyList())
    private val wordbooksFlow = MutableStateFlow<List<WordbookEntity>>(emptyList())
    private val wordbookEntriesFlow = MutableStateFlow<List<WordbookEntryEntity>>(emptyList())
    private val searchHistoryFlow = MutableStateFlow<List<SearchHistoryEntity>>(emptyList())

    var progressScans = 0
    override suspend fun getAllProgress(): List<WordProgressEntity> {
        progressScans++
        return progress.values.toList()
    }
    override fun observeLifetimeCount() = observeAllProgress().map { rows -> rows.count { !it.learnedDate.isNullOrBlank() } }

    override fun observeAllProgress(): Flow<List<WordProgressEntity>> = progressFlow
    override suspend fun getProgress(wordLower: String): WordProgressEntity? = progress[wordLower]

    override suspend fun getAllLearnedProgress(): List<WordProgressEntity> {
        progressScans++
        return progress.values
            .filter { !it.learnedDate.isNullOrBlank() }
            .sortedWith(
                compareByDescending<WordProgressEntity> { it.learnedDate }
                    .thenByDescending { it.learnedMillis }
                    .thenBy { it.wordLower },
            )
    }

    override suspend fun getLearnedProgressByDates(dateKeys: List<String>): List<WordProgressEntity> {
        val set = dateKeys.toHashSet()
        return progress.values
            .filter { !it.learnedDate.isNullOrBlank() && it.learnedDate in set }
            .sortedWith(
                compareByDescending<WordProgressEntity> { it.learnedDate }
                    .thenByDescending { it.learnedMillis }
                    .thenBy { it.wordLower },
            )
    }

    override suspend fun upsertProgress(entity: WordProgressEntity) {
        progress[entity.wordLower] = entity
        progressFlow.value = progress.values.toList()
    }

    override suspend fun upsertProgressBatch(entities: List<WordProgressEntity>) {
        entities.forEach { progress[it.wordLower] = it }
        progressFlow.value = progress.values.toList()
    }

    override suspend fun clearProgress() {
        progress.clear()
        progressFlow.value = emptyList()
    }

    override suspend fun getAllDailyStats(): List<DailyStatEntity> = daily.values.sortedBy { it.dateKey }
    override fun observeAllDailyStats(): Flow<List<DailyStatEntity>> = dailyFlow
    override suspend fun getDailyStat(dateKey: String): DailyStatEntity? = daily[dateKey]

    override suspend fun upsertDailyStat(entity: DailyStatEntity) {
        daily[entity.dateKey] = entity
        dailyFlow.value = daily.values.sortedBy { it.dateKey }
    }

    override suspend fun upsertDailyStatBatch(entities: List<DailyStatEntity>) {
        entities.forEach { daily[it.dateKey] = it }
        dailyFlow.value = daily.values.sortedBy { it.dateKey }
    }

    override suspend fun clearDailyStats() {
        daily.clear()
        dailyFlow.value = emptyList()
    }

    override suspend fun getAllCustomBooks(): List<CustomBookEntity> = customBooks.values.toList()
    override fun observeAllCustomBooks(): Flow<List<CustomBookEntity>> = customBooksFlow
    override suspend fun getCustomBook(dictKey: String): CustomBookEntity? = customBooks[dictKey]

    override suspend fun insertCustomBook(book: CustomBookEntity) {
        customBooks[book.dictKey] = book
        customBooksFlow.value = customBooks.values.toList()
    }

    override suspend fun insertCustomWords(words: List<CustomWordEntity>) {
        words.forEach { w ->
            val assignedId = if (w.id == 0L) nextCustomWordId++ else w.id
            customWords.add(w.copy(id = assignedId))
        }
    }

    override suspend fun getCustomWordIds(dictKey: String): List<WordIdKey> =
        customWords.filter { it.dictKey == dictKey }.sortedBy { it.seqIndex }.map { WordIdKey(it.id, it.wordLower) }

    override suspend fun getCustomWordById(rawId: Long): CustomWordEntity? = customWords.find { it.id == rawId }
    override suspend fun existingCustomWordLowers(wordLowers: List<String>): List<String> =
        customWords.map { it.wordLower }.intersect(wordLowers.toSet()).toList()

    override suspend fun getCustomWordsPaged(dictKey: String, limit: Int, offset: Int): List<CustomWordEntity> =
        customWords.filter { it.dictKey == dictKey }.sortedBy { it.seqIndex }.drop(offset).take(limit)

    override suspend fun getAllCustomWordsForBook(dictKey: String): List<CustomWordEntity> =
        customWords.filter { it.dictKey == dictKey }.sortedBy { it.seqIndex }

    override suspend fun getCustomWordsAlphabetical(dictKey: String): List<CustomWordEntity> =
        customWords.filter { it.dictKey == dictKey }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.wordLower })

    override suspend fun renameCustomBook(dictKey: String, newName: String) {
        customBooks[dictKey]?.let {
            customBooks[dictKey] = it.copy(name = newName)
            customBooksFlow.value = customBooks.values.toList()
        }
    }

    override suspend fun getCustomWordLowers(dictKey: String): List<String> =
        customWords.filter { it.dictKey == dictKey }.map { it.wordLower }

    override suspend fun getFirstCustomWordByLower(wordLower: String): CustomWordEntity? =
        customWords.firstOrNull { it.wordLower == wordLower }

    var batchWordReads = 0
    override suspend fun getFirstCustomWordsByLowers(wordLowers: List<String>): List<CustomWordEntity> {
        batchWordReads++
        val set = wordLowers.toHashSet()
        return customWords.filter { it.wordLower in set }.distinctBy { it.wordLower }
    }

    override suspend fun searchCustomWords(
        dictKey: String?,
        rawLower: String,
        escapedLower: String,
        escapedRaw: String,
        limit: Int,
    ): List<CustomWordEntity> {
        return customWords.filter { w ->
            (dictKey == null || w.dictKey == dictKey) &&
                (w.wordLower.contains(rawLower) || w.transJson.contains(rawLower, ignoreCase = true))
        }.take(limit)
    }

    override suspend fun deleteCustomWords(dictKey: String) {
        customWords.removeAll { it.dictKey == dictKey }
    }

    override suspend fun deleteCustomBook(dictKey: String) {
        customBooks.remove(dictKey)
        customBooksFlow.value = customBooks.values.toList()
    }

    // 单词本
    private fun sortedWordbooks(): List<WordbookEntity> =
        wordbooks.values.sortedWith(
            compareByDescending<WordbookEntity> { it.isDefault }
                .thenBy { it.sortOrder }
                .thenBy { it.createdMillis }
                .thenBy { it.id },
        )

    private fun refreshWordbooksFlow() {
        wordbooksFlow.value = sortedWordbooks()
    }

    private fun refreshWordbookEntriesFlow() {
        wordbookEntriesFlow.value = wordbookEntries.values.toList()
    }

    override suspend fun getAllWordbooks(): List<WordbookEntity> = sortedWordbooks()
    override fun observeWordbooks(): Flow<List<WordbookEntity>> = wordbooksFlow
    override suspend fun getWordbook(bookId: String): WordbookEntity? = wordbooks[bookId]

    override suspend fun insertWordbookIgnore(entity: WordbookEntity) {
        if (!wordbooks.containsKey(entity.id)) {
            wordbooks[entity.id] = entity
            refreshWordbooksFlow()
        }
    }

    override suspend fun renameWordbook(bookId: String, newName: String) {
        wordbooks[bookId]?.let {
            wordbooks[bookId] = it.copy(name = newName)
            refreshWordbooksFlow()
        }
    }

    override suspend fun deleteWordbook(bookId: String) {
        wordbooks.remove(bookId)
        wordbookEntries.keys.removeAll { it.first == bookId }
        refreshWordbooksFlow()
        refreshWordbookEntriesFlow()
    }

    override suspend fun deleteNonDefaultWordbooks() {
        val removedIds = wordbooks.values.filter { !it.isDefault }.map { it.id }.toSet()
        removedIds.forEach { wordbooks.remove(it) }
        wordbookEntries.keys.removeAll { it.first in removedIds }
        refreshWordbooksFlow()
        refreshWordbookEntriesFlow()
    }

    override suspend fun isWordInWordbook(bookId: String, wordLower: String): Boolean =
        wordbookEntries.containsKey(bookId to wordLower)

    override suspend fun getWordbookWordLowers(bookId: String): List<String> =
        wordbookEntries.values
            .filter { it.bookId == bookId }
            .sortedWith(compareByDescending<WordbookEntryEntity> { it.addedMillis }.thenBy { it.wordLower })
            .map { it.wordLower }

    override fun observeWordbookWordLowers(bookId: String): Flow<List<String>> =
        wordbookEntriesFlow.map { list ->
            list.filter { it.bookId == bookId }
                .sortedWith(compareByDescending<WordbookEntryEntity> { it.addedMillis }.thenBy { it.wordLower })
                .map { it.wordLower }
        }

    override suspend fun getWordbookIdsForWord(wordLower: String): List<String> =
        wordbookEntries.values.filter { it.wordLower == wordLower }.map { it.bookId }

    override suspend fun getAllWordbookEntries(): List<WordbookEntryEntity> =
        wordbookEntries.values.sortedWith(
            compareBy<WordbookEntryEntity> { it.bookId }
                .thenByDescending { it.addedMillis }
                .thenBy { it.wordLower },
        )

    override fun observeAllWordbookEntries(): Flow<List<WordbookEntryEntity>> =
        wordbookEntriesFlow.map { list ->
            list.sortedWith(
                compareBy<WordbookEntryEntity> { it.bookId }
                    .thenByDescending { it.addedMillis }
                    .thenBy { it.wordLower },
            )
        }

    override suspend fun upsertWordbookEntry(entry: WordbookEntryEntity) {
        wordbookEntries[entry.bookId to entry.wordLower] = entry
        refreshWordbookEntriesFlow()
    }

    override suspend fun upsertWordbookEntriesIgnore(entries: List<WordbookEntryEntity>) {
        var changed = false
        for (entry in entries) {
            val key = entry.bookId to entry.wordLower
            if (!wordbookEntries.containsKey(key)) {
                wordbookEntries[key] = entry
                changed = true
            }
        }
        if (changed) refreshWordbookEntriesFlow()
    }

    override suspend fun deleteWordbookEntry(bookId: String, wordLower: String) {
        if (wordbookEntries.remove(bookId to wordLower) != null) {
            refreshWordbookEntriesFlow()
        }
    }

    override suspend fun deleteWordbookEntries(bookId: String) {
        if (wordbookEntries.keys.removeAll { it.first == bookId }) {
            refreshWordbookEntriesFlow()
        }
    }

    override suspend fun clearAllWordbookEntries() {
        wordbookEntries.clear()
        refreshWordbookEntriesFlow()
    }

    // 搜索历史
    private fun sortedHistory(limit: Int): List<SearchHistoryEntity> =
        searchHistory.values
            .sortedWith(compareByDescending<SearchHistoryEntity> { it.searchedMillis }.thenBy { it.wordLower })
            .take(limit)

    override fun observeSearchHistory(limit: Int): Flow<List<SearchHistoryEntity>> =
        searchHistoryFlow.map { list ->
            list.sortedWith(compareByDescending<SearchHistoryEntity> { it.searchedMillis }.thenBy { it.wordLower })
                .take(limit)
        }

    override suspend fun upsertSearchHistory(entry: SearchHistoryEntity) {
        searchHistory[entry.wordLower] = entry
        searchHistoryFlow.value = searchHistory.values.toList()
    }

    override suspend fun trimSearchHistory(limit: Int) {
        val keep = sortedHistory(limit).map { it.wordLower }.toHashSet()
        searchHistory.keys.retainAll(keep)
        searchHistoryFlow.value = searchHistory.values.toList()
    }

    override suspend fun clearSearchHistory() {
        searchHistory.clear()
        searchHistoryFlow.value = emptyList()
    }
}
