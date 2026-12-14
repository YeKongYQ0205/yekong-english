package io.github.wordbar.data

import io.github.wordbar.data.prefs.ReadingPlansJson
import io.github.wordbar.model.Accent
import io.github.wordbar.model.BarButtons
import io.github.wordbar.model.DailyStat
import io.github.wordbar.model.DisplayMode
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.ExamItem
import io.github.wordbar.model.PlayOrder
import io.github.wordbar.model.ReadingMode
import io.github.wordbar.model.SentenceItem
import io.github.wordbar.model.StatsCalculator
import io.github.wordbar.model.StudySessionMode
import io.github.wordbar.model.ThemeMode
import io.github.wordbar.model.ThemePreset
import io.github.wordbar.model.TransItem
import io.github.wordbar.model.WordAnimation
import io.github.wordbar.model.WordEntry
import io.github.wordbar.model.WordProgress
import io.github.wordbar.model.WordbookIds
import io.github.wordbar.model.WordbookMeta
import kotlinx.serialization.Serializable
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Required
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max

enum class RestoreMode {
    MERGE_LATEST,
    OVERWRITE,
}

data class CustomBookBundle(
    val dictKey: String,
    val name: String,
    val words: List<WordEntry>,
)

@Serializable
data class WordbookBackupItem(
    val id: String,
    val name: String,
    val isDefault: Boolean = false,
    val createdMillis: Long = 0L,
    val entries: List<WordbookBackupEntry> = emptyList(),
)

@Serializable
data class WordbookBackupEntry(
    val wordLower: String,
    val addedMillis: Long = 0L,
)

@Serializable
data class AssignedLegacyWord(val wordLower: String, val learnedDate: String)

@Serializable
data class BookLearning(
    @Required val progress: Map<String, List<WordProgress>> = emptyMap(),
    @Required val days: Map<String, List<DailyStat>> = emptyMap(),
    @Required val pending: List<WordProgress> = emptyList(),
    val assigned: List<AssignedLegacyWord> = emptyList(),
)

data class FullBackupData(
    val progress: List<WordProgress>,
    val dailyStats: List<DailyStat>,
    val settings: DisplaySettings? = null,
    val customBooks: List<CustomBookBundle> = emptyList(),
    val wordbooks: List<WordbookBackupItem> = emptyList(),
    val isLegacyWordbookFormat: Boolean = false,
    val learning: BookLearning? = null,
)

private fun WordProgress.normalized(): WordProgress? {
    val key = wordLower.trim().lowercase()
    if (key.isEmpty()) return null
    return copy(
        wordLower = key,
        learnedDate = learnedDate?.trim()?.takeIf { it.isNotEmpty() },
        learnedMillis = learnedMillis.coerceAtLeast(0L),
        lastReviewedMillis = lastReviewedMillis.coerceAtLeast(0L),
        seenCount = seenCount.coerceAtLeast(0),
    )
}

private fun DailyStat.normalized(): DailyStat? {
    val key = dateKey.trim()
    if (key.isEmpty()) return null
    return copy(
        dateKey = key,
        learnedCount = learnedCount.coerceAtLeast(0),
        reviewedCount = reviewedCount.coerceAtLeast(0),
        studySeconds = studySeconds.coerceAtLeast(0),
        shownCount = shownCount.coerceAtLeast(0),
    )
}

// 同一份记录可能在多台设备重复导入。保留较早的学习日期，累计计数取较大值，避免重复相加。
object BackupMerger {
    fun mergeProgress(
        local: List<WordProgress>,
        incoming: List<WordProgress>,
    ): List<WordProgress> {
        val merged = LinkedHashMap<String, WordProgress>(local.size + incoming.size)
        fun accept(raw: WordProgress) {
            val item = raw.normalized() ?: return
            val key = item.wordLower
            val existing = merged[key]
            if (existing == null) {
                merged[key] = item
            } else {
                val (winnerDate, winnerMillis) = pickEarlierLearned(
                    existing.learnedDate,
                    existing.learnedMillis,
                    item.learnedDate,
                    item.learnedMillis,
                )
                val mergedLastReviewed = max(existing.lastReviewedMillis, item.lastReviewedMillis)
                val mergedSeen = max(existing.seenCount, item.seenCount)
                merged[key] = WordProgress(
                    wordLower = key,
                    learnedDate = winnerDate,
                    learnedMillis = winnerMillis,
                    lastReviewedMillis = mergedLastReviewed,
                    seenCount = mergedSeen,
                )
            }
        }
        for (item in local) accept(item)
        for (item in incoming) accept(item)
        return merged.values.toList()
    }

    fun mergeDailyStats(
        local: List<DailyStat>,
        incoming: List<DailyStat>,
    ): List<DailyStat> {
        val merged = LinkedHashMap<String, DailyStat>(local.size + incoming.size)
        fun accept(raw: DailyStat) {
            val stat = raw.normalized() ?: return
            val key = stat.dateKey
            val existing = merged[key]
            merged[key] = if (existing == null) {
                stat
            } else {
                DailyStat(
                    dateKey = key,
                    learnedCount = max(existing.learnedCount, stat.learnedCount),
                    reviewedCount = max(existing.reviewedCount, stat.reviewedCount),
                    studySeconds = max(existing.studySeconds, stat.studySeconds),
                    shownCount = max(existing.shownCount, stat.shownCount),
                )
            }
        }
        for (stat in local) accept(stat)
        for (stat in incoming) accept(stat)
        return merged.values.sortedBy { it.dateKey }
    }

    fun mergeWordbooks(
        local: List<WordbookBackupItem>,
        incoming: List<WordbookBackupItem>,
    ): List<WordbookBackupItem> {
        val defaultEntries = LinkedHashMap<String, Long>()
        data class CustomAccumulator(
            val id: String,
            val name: String,
            var createdMillis: Long,
            val entries: LinkedHashMap<String, Long> = LinkedHashMap(),
        )
        val customBooks = mutableListOf<CustomAccumulator>()
        val byId = HashMap<String, CustomAccumulator>()
        val byNameLower = HashMap<String, CustomAccumulator>()

        fun mergeEntries(target: LinkedHashMap<String, Long>, entries: List<WordbookBackupEntry>) {
            for (raw in entries) {
                val key = raw.wordLower.trim().lowercase()
                if (key.isEmpty()) continue
                val added = raw.addedMillis.coerceAtLeast(0L)
                val prev = target[key]
                target[key] = if (prev == null) added else max(prev, added)
            }
        }

        fun accept(book: WordbookBackupItem) {
            val trimmedId = book.id.trim()
            if (book.isDefault || trimmedId == WordbookIds.DEFAULT_VOCAB) {
                mergeEntries(defaultEntries, book.entries)
                return
            }
            val trimmedName = book.name.trim()
            if (trimmedId.isEmpty() || trimmedName.isEmpty()) return
            val nameKey = trimmedName.lowercase()
            val existing = byId[trimmedId] ?: byNameLower[nameKey]
            if (existing != null) {
                val incomingCreated = book.createdMillis.coerceAtLeast(0L)
                if (incomingCreated > 0L && (existing.createdMillis == 0L || incomingCreated < existing.createdMillis)) {
                    existing.createdMillis = incomingCreated
                }
                mergeEntries(existing.entries, book.entries)
            } else {
                val acc = CustomAccumulator(
                    id = trimmedId,
                    name = trimmedName,
                    createdMillis = book.createdMillis.coerceAtLeast(0L),
                )
                mergeEntries(acc.entries, book.entries)
                customBooks.add(acc)
                byId[trimmedId] = acc
                byNameLower[nameKey] = acc
            }
        }

        for (book in local) accept(book)
        for (book in incoming) accept(book)

        val result = ArrayList<WordbookBackupItem>(1 + customBooks.size)
        result.add(
            WordbookBackupItem(
                id = WordbookIds.DEFAULT_VOCAB,
                name = WordbookIds.DEFAULT_VOCAB_NAME,
                isDefault = true,
                createdMillis = 0L,
                entries = defaultEntries.map { (word, added) -> WordbookBackupEntry(word, added) },
            ),
        )
        for (acc in customBooks) {
            result.add(
                WordbookBackupItem(
                    id = acc.id,
                    name = acc.name,
                    isDefault = false,
                    createdMillis = acc.createdMillis,
                    entries = acc.entries.map { (word, added) -> WordbookBackupEntry(word, added) },
                ),
            )
        }
        return result
    }

    private fun pickEarlierLearned(
        dateA: String?,
        millisA: Long,
        dateB: String?,
        millisB: Long,
    ): Pair<String?, Long> {
        val dA = dateA?.trim()?.takeIf { it.isNotEmpty() }
        val dB = dateB?.trim()?.takeIf { it.isNotEmpty() }
        val mA = millisA.coerceAtLeast(0L)
        val mB = millisB.coerceAtLeast(0L)
        return when {
            dA != null && dB == null -> dA to mA
            dA == null && dB != null -> dB to mB
            dA == null && dB == null -> null to 0L
            dA!! < dB!! -> dA to mA
            dB < dA -> dB to mB
            else -> {
                val winnerMillis = when {
                    mA > 0L && mB > 0L -> minOf(mA, mB)
                    else -> max(mA, mB)
                }
                dA to winnerMillis
            }
        }
    }
}

object DictImporterExporter {
    private const val FORMAT = "wordbar-android"
    private const val MAX_WORD_LENGTH = 512
    private val htmlTagRegex = Regex("<[^<>]+>")
    private val posOnlyRegex = Regex("^(n|v|vt|vi|adj|adv|prep|conj|pron|art|num|interj|aux|abbr)\\.?$", RegexOption.IGNORE_CASE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val compactBackup = Json(json) { encodeDefaults = false }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @Serializable
    private data class BackupPayload(
        @EncodeDefault val format: String = FORMAT,
        val version: Int = 3,
        val learning: BookLearning? = null,
        val exportedAtMillis: Long = 0L,
        @EncodeDefault val progress: List<WordProgress> = emptyList(),
        @EncodeDefault val dailyStats: List<DailyStat> = emptyList(),
        val settings: BackupSettingsItemV3? = null,
        @EncodeDefault val customBooks: List<BackupCustomBookItem> = emptyList(),
        @EncodeDefault val wordbooks: List<WordbookBackupItem> = emptyList(),
    )

    @Serializable
    private data class BackupSettingsItemV3(
        val dictKey: String = "CET4",
        val displayMode: String = DisplayMode.FOLLOW.name,
        val readingMode: String = ReadingMode.FULL.name,
        val plans: JsonElement? = null,
        val muted: Boolean? = null,
        val silentSec: Int? = null,
        val backgroundListening: Boolean = false,
        val dailyGoal: Int = 0,
        val afterReadHalf: Boolean = false,
        val animation: String = WordAnimation.DEFAULT.name,
        val animationMs: Int = 250,
        val delayMeaning: Boolean = false,
        val showProgress: Boolean = true,
        val highlightLetter: Boolean = true,
        val spellingRate: Float = 1f,
        val afterReadSec: Int = 1,
        val staySec: Int? = null,
        val scrollSpeedDp: Int = 55,
        val playOrder: String = PlayOrder.RAND.name,
        val autoSpeak: Boolean = false,
        val tapToSpeak: Boolean = false,
        val accent: String = Accent.US.name,
        val speechRate: Float = 0.92f,
        val hidePron: Boolean = false,
        val hideTrans: Boolean = false,
        val duckAudio: Boolean = true,
        val themeMode: String = ThemeMode.SYSTEM.name,
        val themePreset: String = ThemePreset.BLUE.name,
        val sessionMode: String = StudySessionMode.LEARN.name,
        val userNickname: String = "背单词",
        val fontSizeSp: Int = 15,
        val barOpacity: Float = 0.92f,
        val barWidthFraction: Float = 0.86f,
        val barButtonsMask: Int = BarButtons.DEFAULT.toMask(),
        val autoDockLandscape: Boolean = true,
        val lockPosition: Boolean = false,
        val bootReminder: Boolean = false,
    )

    @Serializable
    private data class BackupPayloadV2(
        val version: Int = 2,
        val exportedAtMillis: Long = 0L,
        val progress: List<BackupProgressItem> = emptyList(),
        val dailyStats: List<BackupDailyItem> = emptyList(),
        val settings: BackupSettingsItem? = null,
        val customBooks: List<BackupCustomBookItem> = emptyList(),
    )

    @Serializable
    private data class BackupProgressItem(
        val wordLower: String,
        val mastery: String,
        val isFavorite: Boolean = false,
        val seenCount: Int = 0,
        val unknownStreak: Int = 0,
        val lastUpdatedMillis: Long = 0L,
    )

    @Serializable
    private data class BackupDailyItem(
        val dateKey: String,
        val shownCount: Int = 0,
        val markedCount: Int = 0,
    )

    @Serializable
    private data class BackupSettingsItem(
        val dictKey: String = "CET4",
        val displayMode: String = DisplayMode.FOLLOW.name,
        val staySec: Int? = null,
        val scrollSpeedDp: Int = 55,
        val playOrder: String = PlayOrder.RAND.name,
        val autoSpeak: Boolean = false,
        val tapToSpeak: Boolean = false,
        val accent: String = Accent.US.name,
        val speechRate: Float = 0.92f,
        val hidePron: Boolean = false,
        val hideTrans: Boolean = false,
        val duckAudio: Boolean = true,
        val themePreset: String = ThemePreset.BLUE.name,
        val fontSizeSp: Int = 15,
        val barOpacity: Float = 0.92f,
        val barWidthFraction: Float = 0.86f,
        val barButtonsMask: Int = BarButtons.DEFAULT.toMask(),
        val autoDockLandscape: Boolean = true,
        val lockPosition: Boolean = false,
        val bootReminder: Boolean = false,
    )

    @Serializable
    private data class BackupCustomBookItem(
        val dictKey: String,
        val name: String,
        val words: List<ExportWordItem> = emptyList(),
    )

    @Serializable
    private data class ExportWordItem(
        val word: String,
        val us: String = "",
        val uk: String = "",
        val trans: List<TransItem> = emptyList(),
        val sentences: List<SentenceItem> = emptyList(),
        val exams: List<ExamItem> = emptyList(),
    )

    // 兼容多词性数组和单段释义。先确认有有效释义，再占用拼写去重名额。
    fun parseWordBookJson(raw: String, dictKey: String): List<WordEntry> {
        checkImportLimits(raw, backup = false)
        val cleanedRaw = raw.removePrefix("\uFEFF").trim()
        val root = json.parseToJsonElement(cleanedRaw)
        val arr = when (root) {
            is JsonArray -> root
            is JsonObject -> root["words"]?.jsonArray ?: throw IllegalArgumentException("JSON 缺少 words 数组")
            else -> throw IllegalArgumentException("不支持的词库 JSON 结构")
        }

        require(arr.size <= MAX_IMPORT_ROWS) { "词库条目过多" }
        val seen = HashSet<String>()
        val result = ArrayList<WordEntry>(arr.size)
        for (el in arr) {
            val obj = el as? JsonObject ?: continue
            val word = cleanText(obj["word"]?.jsonPrimitive?.contentOrNull)
            if (word.isEmpty()) continue
            val lower = word.lowercase()
            require(lower.length <= MAX_WORD_LENGTH) { "单词过长" }

            val transList = mutableListOf<TransItem>()
            val transEl = obj["trans"]
            if (transEl is JsonArray) {
                for (t in transEl) {
                    val tObj = t as? JsonObject ?: continue
                    val tran = cleanText(
                        tObj["tran"]?.jsonPrimitive?.contentOrNull
                            ?: tObj["tranCn"]?.jsonPrimitive?.contentOrNull,
                    )
                    if (tran.isNotEmpty()) {
                        transList.add(
                            TransItem(
                                pos = cleanText(tObj["pos"]?.jsonPrimitive?.contentOrNull),
                                tran = tran,
                                focus = (tObj["focus"] as? JsonArray).orEmpty().mapNotNull { value ->
                                    (value as? JsonPrimitive)?.takeIf { it.isString }
                                        ?.let { cleanText(it.content) }?.takeIf { it.isNotEmpty() }
                                }.distinct(),
                            ),
                        )
                    }
                }
            } else if (transEl is JsonPrimitive && transEl.isString) {
                val tran = cleanText(transEl.content)
                if (tran.isNotEmpty()) transList.add(TransItem(tran = tran))
            } else {
                val fallbackTran = cleanText(
                    obj["meaning"]?.jsonPrimitive?.contentOrNull
                        ?: obj["cn"]?.jsonPrimitive?.contentOrNull
                        ?: obj["definition"]?.jsonPrimitive?.contentOrNull,
                )
                if (fallbackTran.isNotEmpty()) transList.add(TransItem(tran = fallbackTran))
            }
            if (transList.isEmpty() || !seen.add(lower)) continue

            val sents = (obj["sentences"] as? JsonArray)?.mapNotNull { s ->
                val sObj = s as? JsonObject ?: return@mapNotNull null
                val en = cleanText(sObj["en"]?.jsonPrimitive?.contentOrNull)
                if (en.isEmpty()) return@mapNotNull null
                SentenceItem(en = en, cn = cleanText(sObj["cn"]?.jsonPrimitive?.contentOrNull))
            } ?: emptyList()

            val examsArr = (obj["exam"] as? JsonArray) ?: (obj["exams"] as? JsonArray)
            val exams = examsArr?.mapNotNull { ex ->
                val eObj = ex as? JsonObject ?: return@mapNotNull null
                val en = cleanText(eObj["en"]?.jsonPrimitive?.contentOrNull)
                if (en.isEmpty()) return@mapNotNull null
                ExamItem(en = en, src = cleanText(eObj["src"]?.jsonPrimitive?.contentOrNull))
            } ?: emptyList()

            checkWordDetails(transList, sents, exams)
            result.add(
                WordEntry(
                    id = 0L,
                    dictKey = dictKey,
                    word = word,
                    wordLower = lower,
                    usPhonetic = cleanPhonetic(obj["us"]?.jsonPrimitive?.contentOrNull),
                    ukPhonetic = cleanPhonetic(obj["uk"]?.jsonPrimitive?.contentOrNull),
                    trans = transList,
                    sentences = sents,
                    exams = exams,
                ),
            )
        }
        return result
    }

    fun parseWordBookCsv(raw: String, dictKey: String): List<WordEntry> {
        checkImportLimits(raw, backup = false, json = false)
        val cleaned = raw.removePrefix("\uFEFF")
        val lines = cleaned.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }

        val seen = HashSet<String>()
        val result = ArrayList<WordEntry>()
        lines.forEachIndexed { lineIdx, line ->
            require(lineIdx <= MAX_IMPORT_ROWS) { "词库条目过多" }
            // 行内有制表符时优先按制表符分列，保留字段值中的逗号。
            val fields = if ('\t' in line) {
                parseDelimitedLine(line, '\t')
            } else {
                parseDelimitedLine(line, ',')
            }
            if (fields.size < 2) return@forEachIndexed

            val firstLower = fields[0].trim().lowercase()
            if (lineIdx == 0 && (firstLower == "word" || firstLower == "english" || firstLower == "单词")) {
                return@forEachIndexed
            }

            val word = cleanText(fields[0])
            if (word.isEmpty()) return@forEachIndexed
            val lower = word.lowercase()
            require(lower.length <= MAX_WORD_LENGTH) { "单词过长" }

            val phonetic: String
            val pos: String
            val meaning: String
            val sentences = mutableListOf<SentenceItem>()

            when {
                fields.size >= 3 -> {
                    val col1 = cleanText(fields[1])
                    val col2 = cleanText(fields[2])
                    if (col1.isNotEmpty() && posOnlyRegex.matches(col1)) {
                        phonetic = ""
                        pos = col1.trimEnd('.')
                        meaning = col2
                    } else {
                        phonetic = cleanPhonetic(col1)
                        pos = ""
                        meaning = col2
                    }
                    if (fields.size >= 4) {
                        val exEn = cleanText(fields[3])
                        val exCn = if (fields.size >= 5) cleanText(fields[4]) else ""
                        if (exEn.isNotEmpty()) {
                            sentences.add(SentenceItem(en = exEn, cn = exCn))
                        }
                    }
                }
                else -> {
                    phonetic = ""
                    pos = ""
                    meaning = cleanText(fields[1])
                }
            }
            if (meaning.isEmpty() || !seen.add(lower)) return@forEachIndexed
            require(result.size < MAX_IMPORT_ROWS) { "词库条目过多" }

            result.add(
                WordEntry(
                    id = 0L,
                    dictKey = dictKey,
                    word = word,
                    wordLower = lower,
                    usPhonetic = phonetic,
                    ukPhonetic = "",
                    trans = listOf(TransItem(pos = pos, tran = meaning)),
                    sentences = sentences,
                    exams = emptyList(),
                ),
            )
        }
        return result
    }

    fun exportWordsToCsv(words: List<WordEntry>): String {
        val sb = StringBuilder()
        sb.appendLine("word,phonetic,meaning,example,example_cn")
        for (w in words) {
            val ph = w.primaryPhonetic()
            val mean = w.summaryTrans()
            val firstSent = w.sentences.firstOrNull()
            sb.append(csvEscape(w.word))
            sb.append(',')
            sb.append(csvEscape(ph))
            sb.append(',')
            sb.append(csvEscape(mean))
            if (firstSent != null) {
                sb.append(',')
                sb.append(csvEscape(firstSent.en))
                if (firstSent.cn.isNotBlank()) {
                    sb.append(',')
                    sb.append(csvEscape(firstSent.cn))
                }
            }
            sb.appendLine()
        }
        return sb.toString()
    }

    private fun WordEntry.exportItem() = ExportWordItem(word, usPhonetic, ukPhonetic, trans, sentences, exams)

    fun exportWordsToJson(words: List<WordEntry>): String = json.encodeToString(words.map { it.exportItem() })

    fun buildWordbookBackupItems(
        books: List<WordbookMeta>,
        entriesByBook: Map<String, List<Pair<String, Long>>>,
    ): List<WordbookBackupItem> {
        return books.mapNotNull { book ->
            normalizeWordbookBackupItem(
                id = book.id,
                name = book.name,
                isDefault = book.isDefault,
                createdMillis = book.createdMillis,
                rawEntries = entriesByBook[book.id].orEmpty(),
            )
        }
    }

    fun exportBackupJson(
        progress: List<WordProgress>,
        dailyStats: List<DailyStat>,
        nowMillis: Long = System.currentTimeMillis(),
    ): String = exportFullBackupJson(progress, dailyStats, nowMillis = nowMillis)

    fun exportFullBackupJson(
        progress: List<WordProgress>,
        dailyStats: List<DailyStat>,
        settings: DisplaySettings? = null,
        customBooks: List<CustomBookBundle> = emptyList(),
        wordbooks: List<WordbookBackupItem> = emptyList(),
        nowMillis: Long = System.currentTimeMillis(),
        learning: BookLearning = BookLearning(),
        localSnapshot: Boolean = false,
    ): String {
        val rows = if (localSnapshot) MAX_LOCAL_ROWS else MAX_BACKUP_ROWS
        require(progress.size <= rows && dailyStats.size <= rows &&
            customBooks.sumOf { it.words.size.toLong() } <= rows &&
            wordbooks.sumOf { it.entries.size.toLong() } <= rows) { "备份条目过多" }
        val payload = BackupPayload(
            version = 4,
            learning = learning,
            exportedAtMillis = nowMillis,
            progress = progress.map { requireNotNull(it.normalized()) { "无效的学习记录" } },
            dailyStats = dailyStats.map { requireNotNull(it.normalized()) { "无效的日期" } },
            settings = settings?.toBackupItemV3(),
            customBooks = customBooks.map { book ->
                BackupCustomBookItem(book.dictKey, book.name, book.words.map { it.exportItem() })
            },
            wordbooks = wordbooks.map { requireNotNull(it.normalized()) { "无效的词本" } },
        )
        return compactBackup.encodeToString(payload).also {
            parseBackup(it, forRestore = true, local = localSnapshot)
        }
    }

    fun parseBackupJson(raw: String): Pair<List<WordProgress>, List<DailyStat>> {
        val full = parseFullBackupJson(raw)
        return Pair(full.progress, full.dailyStats)
    }

    fun parseFullBackupJson(raw: String) = parseBackup(raw, forRestore = false)

    // 迁移设置允许缺少部分字段，实际恢复可能覆盖本地数据，必须先校验快照。
    fun parseBackupForRestore(raw: String) = parseBackup(raw, forRestore = true)

    internal fun parseLocalSnapshot(raw: String) = parseBackup(raw, forRestore = true, local = true)

    private fun parseBackup(raw: String, forRestore: Boolean, local: Boolean = false): FullBackupData {
        val shape = checkImportLimits(raw, backup = true, local = local)
        val cleaned = raw.removePrefix("\uFEFF").trim()
        val marked = "format" in shape.keys
        require("words" !in shape.keys) { "备份格式错误" }
        val data = if (shape.version4) {
            // 直接解析为目标类型，避免为大型词表再分配一棵 JsonElement 树。
            require("progress" in shape.keys && "dailyStats" in shape.keys) { "备份缺少学习记录或每日统计" }
            require(!(forRestore || marked) || "wordbooks" in shape.keys) { "备份缺少词本" }
            require(!marked || "customBooks" in shape.keys) { "备份缺少词库" }
            val payload = json.decodeFromString<BackupPayload>(cleaned)
            require(payload.version == 4 && payload.format == FORMAT) { "备份格式不匹配" }
            parseCurrentPayload(payload).also {
                require(it.progress.size == payload.progress.size && it.dailyStats.size == payload.dailyStats.size &&
                    it.wordbooks.size == payload.wordbooks.size) { "备份包含无效记录" }
            }
        } else parseOlderBackup(cleaned, forRestore, shape.keys)
        validateBackup(data, forRestore, marked, local)
        return data
    }

    private fun parseOlderBackup(cleaned: String, forRestore: Boolean, keys: Set<String>): FullBackupData {
        val root = json.parseToJsonElement(cleaned) as? JsonObject ?: errorInvalidBackup()
        require(root.keys == keys) { "备份格式错误或字段重复" }
        val marked = "format" in root
        val version = root["version"] as? JsonPrimitive
        val data = if ("version" in root) {
            require(version != null && !version.isString) { "无效的备份版本" }
            val v = version.intOrNull
            require(!marked || (root["format"] == JsonPrimitive(FORMAT) && v == 3)) { "备份格式不匹配" }
            val settingsOnly = !forRestore && !marked && root.size == 2 && root["settings"] is JsonObject
            require(settingsOnly || (root["progress"] is JsonArray && root["dailyStats"] is JsonArray)) {
                "备份缺少学习记录或每日统计"
            }
            if (forRestore || marked) {
                require(v != 3 || root["wordbooks"] is JsonArray) { "备份缺少词本" }
                require(!marked || root["customBooks"] is JsonArray) { "备份缺少词库" }
            }
            when (v) {
                3 -> parseCurrentPayload(json.decodeFromJsonElement<BackupPayload>(root))
                1, 2 -> parseLegacyV2Payload(json.decodeFromJsonElement<BackupPayloadV2>(root))
                else -> throw IllegalArgumentException("不支持的备份版本: $version")
            }
        } else {
            require(!marked) { "备份缺少版本" }
            parseLegacyPcConfig(root)
        }
        if ((forRestore || marked) && version != null) {
            require(data.dailyStats.size == root.getValue("dailyStats").jsonArray.size) { "无效的日期" }
            if (version.intOrNull == 3) {
                require(data.progress.size == root.getValue("progress").jsonArray.size &&
                    data.wordbooks.size == root.getValue("wordbooks").jsonArray.size) { "备份包含无效的学习记录或词本" }
            }
        }
        return data
    }

    // 恢复前核对分书记录与全局记录的对应关系，防止只恢复了部分学习进度。
    private fun validateBackup(data: FullBackupData, forRestore: Boolean, marked: Boolean, local: Boolean) {
        val maxRows = if (local) MAX_LOCAL_ROWS else MAX_BACKUP_ROWS
        require(data.progress.size <= maxRows && data.dailyStats.size <= maxRows &&
            (local || data.customBooks.all { it.words.size <= MAX_IMPORT_ROWS }) &&
            data.customBooks.sumOf { it.words.size.toLong() } <= maxRows &&
            data.wordbooks.sumOf { it.entries.size.toLong() } <= maxRows) { "备份条目过多" }
        data.learning?.let { scoped ->
            require(scoped.progress.values.sumOf { it.size.toLong() } <= maxRows &&
                scoped.days.values.sumOf { it.size.toLong() } <= maxRows &&
                scoped.pending.size <= maxRows) { "分书记录过多" }
            require((scoped.progress.keys + scoped.days.keys).all { it.isNotBlank() && it.length <= MAX_WORD_LENGTH }) {
                "无效的词书标识"
            }
            val global = data.progress.associateBy { it.wordLower }
            require(scoped.assigned.size <= maxRows && scoped.assigned.distinct().size == scoped.assigned.size) {
                "旧记录关联信息无效"
            }
            for (entry in scoped.assigned) {
                checkDate(entry.learnedDate)
                require(global[entry.wordLower]?.isLearned == true) { "旧记录关联缺少全局进度" }
            }
            for (rows in scoped.progress.values + listOf(scoped.pending)) {
                require(rows.distinctBy { it.wordLower }.size == rows.size) { "重复的词书记录" }
                for (row in rows) {
                    val original = global[row.wordLower]
                    require(row.normalized() == row && original != null && (!row.isLearned || original.isLearned)) {
                        "分书记录与全局进度不一致"
                    }
                    row.learnedDate?.let(::checkDate)
                }
            }
            scoped.days.values.forEach { rows ->
                require(rows.distinctBy { it.dateKey }.size == rows.size) { "重复的分书日期" }
                rows.forEach { checkDate(it.dateKey); require(it.normalized() == it) }
            }
        }
        data.dailyStats.forEach { checkDate(it.dateKey) }
        data.progress.forEach { it.learnedDate?.let(::checkDate) }
        if (forRestore || marked) {
            require(data.progress.all { it.isLearned || it.seenCount > 0 || it.lastReviewedMillis > 0 }) {
                "学习记录缺少学习状态"
            }
            require(data.progress.all { it.wordLower.length <= MAX_WORD_LENGTH }) { "单词过长" }
            require(data.wordbooks.map { it.id }.distinct().size == data.wordbooks.size) { "词本标识重复" }
            require(data.customBooks.map { it.dictKey }.distinct().size == data.customBooks.size) { "词库标识重复" }
        }
        val hasData = data.progress.isNotEmpty() || data.dailyStats.isNotEmpty() ||
            data.wordbooks.isNotEmpty() || data.customBooks.isNotEmpty()
        require(hasData || marked || (!forRestore && data.settings != null)) { "未找到有效的备份数据" }
    }

    private fun errorInvalidBackup(): Nothing = throw IllegalArgumentException("备份格式错误")

    private fun checkDate(key: String) {
        require(key.length == 10 && runCatching { LocalDate.parse(key) }.isSuccess) { "无效的日期" }
    }

    private fun parseCurrentPayload(payload: BackupPayload) = FullBackupData(
        learning = if (payload.version == 4) requireNotNull(payload.learning) { "缺少分书记录" } else null,
        progress = payload.progress.mapNotNull { it.normalized() },
        dailyStats = payload.dailyStats.mapNotNull { it.normalized() },
        settings = payload.settings?.toDisplaySettings(),
        customBooks = decodeCustomBooks(payload.customBooks),
        wordbooks = payload.wordbooks.mapNotNull { it.normalized() },
        isLegacyWordbookFormat = false,
    )

    private fun WordbookBackupItem.normalized() =
        normalizeWordbookBackupItem(id, name, isDefault, createdMillis, entries.map { it.wordLower to it.addedMillis })

    private fun normalizeWordbookBackupItem(
        id: String,
        name: String,
        isDefault: Boolean,
        createdMillis: Long,
        rawEntries: List<Pair<String, Long>>,
    ): WordbookBackupItem? {
        val defaultBook = isDefault || id.trim() == WordbookIds.DEFAULT_VOCAB
        val cleanId = if (defaultBook) WordbookIds.DEFAULT_VOCAB else id.trim()
        val cleanName = if (defaultBook) WordbookIds.DEFAULT_VOCAB_NAME else name.trim()
        if (cleanId.isEmpty() || cleanName.isEmpty()) return null
        val dedupEntries = LinkedHashMap<String, Long>()
        for ((rawWord, rawAdded) in rawEntries) {
            val lower = rawWord.trim().lowercase()
            require(lower.length in 1..MAX_WORD_LENGTH) { "无效的词本条目" }
            val added = rawAdded.coerceAtLeast(0L)
            val prev = dedupEntries[lower]
            dedupEntries[lower] = if (prev == null) added else max(prev, added)
        }
        return WordbookBackupItem(
            id = cleanId,
            name = cleanName,
            isDefault = defaultBook,
            createdMillis = if (defaultBook) 0L else createdMillis.coerceAtLeast(0L),
            entries = dedupEntries.map { (wordLower, addedMillis) ->
                WordbookBackupEntry(wordLower = wordLower, addedMillis = addedMillis)
            },
        )
    }

    private fun parseLegacyV2Payload(payload: BackupPayloadV2): FullBackupData {
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val progressList = mutableListOf<WordProgress>()
        val favEntries = LinkedHashMap<String, Long>()

        for (item in payload.progress) {
            val lower = item.wordLower.trim().lowercase()
            require(lower.isNotEmpty()) { "无效的学习记录" }
            val ts = item.lastUpdatedMillis.coerceAtLeast(0L)
            val seen = item.seenCount.coerceAtLeast(0)
            val mastery = item.mastery.trim().uppercase()
            require(mastery == "NEW" || mastery == "KNOWN" || mastery == "UNKNOWN") { "无效的学习状态" }

            if (item.isFavorite) {
                val prev = favEntries[lower]
                favEntries[lower] = if (prev == null) ts else max(prev, ts)
            }

            when (mastery) {
                "KNOWN" -> {
                    progressList.add(
                        WordProgress(
                            wordLower = lower,
                            learnedDate = epochMillisToDateKey(ts, today, zone),
                            learnedMillis = ts,
                            lastReviewedMillis = 0L,
                            seenCount = seen,
                        ),
                    )
                }
                "UNKNOWN" -> {
                    if (seen > 0 || ts > 0L) {
                        progressList.add(
                            WordProgress(
                                wordLower = lower,
                                learnedDate = null,
                                learnedMillis = 0L,
                                lastReviewedMillis = ts,
                                seenCount = seen,
                            ),
                        )
                    }
                }
                else -> {
                    if (!item.isFavorite && seen > 0) {
                        progressList.add(
                            WordProgress(
                                wordLower = lower,
                                learnedDate = null,
                                learnedMillis = 0L,
                                lastReviewedMillis = 0L,
                                seenCount = seen,
                            ),
                        )
                    }
                }
            }
        }

        val daily = payload.dailyStats.mapNotNull { item ->
            val key = item.dateKey.trim()
            if (key.isEmpty()) return@mapNotNull null
            DailyStat(
                dateKey = key,
                shownCount = item.shownCount.coerceAtLeast(0),
                learnedCount = item.markedCount.coerceAtLeast(0),
                reviewedCount = 0,
                studySeconds = 0,
            )
        }

        return FullBackupData(
            progress = progressList,
            dailyStats = daily,
            settings = payload.settings?.toDisplaySettings(),
            customBooks = decodeCustomBooks(payload.customBooks),
            wordbooks = buildDefaultVocabWordbooks(favEntries),
            isLegacyWordbookFormat = true,
        )
    }

    private fun parseLegacyPcConfig(root: JsonObject): FullBackupData {
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val progressList = mutableListOf<WordProgress>()
        val favEntries = LinkedHashMap<String, Long>()

        val progressObj = root["progress"]?.let { it as? JsonObject ?: errorInvalidBackup() }
        if (progressObj != null) {
            for ((word, value) in progressObj) {
                val lower = word.trim().lowercase()
                require(lower.isNotEmpty()) { "无效的学习记录" }
                val pObj = value as? JsonObject ?: errorInvalidBackup()
                val s = pObj["s"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().lowercase()
                require(s == "known" || s == "unknown" || s == "fav") { "无效的学习状态" }
                val seen = (pObj["n"]?.let { it.jsonPrimitive.intOrNull ?: errorInvalidBackup() } ?: 0).coerceAtLeast(0)
                val ts = (pObj["t"]?.let { it.jsonPrimitive.longOrNull ?: errorInvalidBackup() } ?: 0L).coerceAtLeast(0L)

                when (s) {
                    "known" -> {
                        progressList.add(
                            WordProgress(
                                wordLower = lower,
                                learnedDate = epochMillisToDateKey(ts, today, zone),
                                learnedMillis = ts,
                                lastReviewedMillis = 0L,
                                seenCount = seen,
                            ),
                        )
                    }
                    "unknown" -> {
                        if (seen > 0 || ts > 0L) {
                            progressList.add(
                                WordProgress(
                                    wordLower = lower,
                                    learnedDate = null,
                                    learnedMillis = 0L,
                                    lastReviewedMillis = ts,
                                    seenCount = seen,
                                ),
                            )
                        }
                    }
                    "fav" -> {
                        val prev = favEntries[lower]
                        favEntries[lower] = if (prev == null) ts else max(prev, ts)
                    }
                }
            }
        }

        val dailyList = mutableListOf<DailyStat>()
        val statsObj = root["stats"]?.let { it as? JsonObject ?: errorInvalidBackup() }
        val byDayObj = statsObj?.get("byDay")?.let { it as? JsonObject ?: errorInvalidBackup() }
        if (byDayObj != null) {
            for ((dateKey, value) in byDayObj) {
                val key = dateKey.trim()
                val dObj = value as? JsonObject ?: errorInvalidBackup()
                require("shown" in dObj || "marked" in dObj) { "无效的每日统计" }
                dailyList.add(
                    DailyStat(
                        dateKey = key,
                        shownCount = (dObj["shown"]?.let { it.jsonPrimitive.intOrNull ?: errorInvalidBackup() } ?: 0).coerceAtLeast(0),
                        learnedCount = (dObj["marked"]?.let { it.jsonPrimitive.intOrNull ?: errorInvalidBackup() } ?: 0).coerceAtLeast(0),
                        reviewedCount = 0,
                        studySeconds = 0,
                    ),
                )
            }
        }

        return FullBackupData(
            progress = progressList,
            dailyStats = dailyList.sortedBy { it.dateKey },
            settings = null,
            customBooks = emptyList(),
            wordbooks = buildDefaultVocabWordbooks(favEntries),
            isLegacyWordbookFormat = true,
        )
    }

    private fun buildDefaultVocabWordbooks(favEntries: Map<String, Long>): List<WordbookBackupItem> {
        if (favEntries.isEmpty()) return emptyList()
        return listOf(
            WordbookBackupItem(
                id = WordbookIds.DEFAULT_VOCAB,
                name = WordbookIds.DEFAULT_VOCAB_NAME,
                isDefault = true,
                createdMillis = 0L,
                entries = favEntries.map { (wordLower, addedMillis) ->
                    WordbookBackupEntry(wordLower = wordLower, addedMillis = addedMillis)
                },
            ),
        )
    }

    private fun decodeCustomBooks(items: List<BackupCustomBookItem>): List<CustomBookBundle> {
        return items.map { b ->
            require(b.dictKey.startsWith(WordRepository.CUSTOM_BOOK_PREFIX) &&
                b.dictKey.length <= MAX_WORD_LENGTH && b.words.isNotEmpty()) { "无效的自定义词库" }
            val entries = b.words.map { item ->
                val w = cleanText(item.word)
                require(w.lowercase().length in 1..MAX_WORD_LENGTH && item.trans.any { it.tran.isNotBlank() }) {
                    "无效的自定义词条"
                }
                checkWordDetails(item.trans, item.sentences, item.exams)
                WordEntry(
                    id = 0L,
                    dictKey = b.dictKey,
                    word = w,
                    wordLower = w.lowercase(),
                    usPhonetic = cleanPhonetic(item.us),
                    ukPhonetic = cleanPhonetic(item.uk),
                    trans = item.trans,
                    sentences = item.sentences,
                    exams = item.exams,
                )
            }
            CustomBookBundle(b.dictKey, b.name.ifBlank { "自定义词库" }, entries)
        }
    }

    // 三组内容会写入同一行。备份中的空标注也占用 JSON 分隔符，因此同时限制个数和文本长度。
    private fun checkWordDetails(trans: List<TransItem>, sentences: List<SentenceItem>, exams: List<ExamItem>) {
        require(trans.size + sentences.size + exams.size <= 256 &&
            trans.sumOf { it.focus.size } <= 256 &&
            trans.sumOf { it.pos.length + it.tran.length + it.focus.sumOf(String::length) } +
            sentences.sumOf { it.en.length + it.cn.length } +
            exams.sumOf { it.en.length + it.src.length } <= 65_536) { "单个词条内容过长" }
    }

    private fun epochMillisToDateKey(
        millis: Long,
        today: LocalDate,
        zone: ZoneId,
    ): String {
        val date = if (millis > 0L) {
            Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        } else {
            today
        }
        return StatsCalculator.formatDate(date)
    }

    private fun DisplaySettings.toBackupItemV3(): BackupSettingsItemV3 = BackupSettingsItemV3(
        dictKey = dictKey,
        displayMode = displayMode.name,
        readingMode = readingMode.name,
        plans = ReadingPlansJson.encode(plans),
        muted = false, // 兼容旧版读取逻辑，避免把隐藏音标误解为静音。
        backgroundListening = backgroundListening,
        dailyGoal = dailyGoal,
        afterReadHalf = afterReadHalf,
        animation = animation.name,
        animationMs = animationMs,
        delayMeaning = delayMeaning,
        showProgress = showProgress,
        highlightLetter = highlightLetter,
        spellingRate = spellingRate,
        afterReadSec = afterReadSec,
        staySec = staySec,
        scrollSpeedDp = scrollSpeedDp,
        playOrder = playOrder.name,
        autoSpeak = autoSpeak,
        tapToSpeak = tapToSpeak,
        accent = accent.name,
        speechRate = speechRate,
        hidePron = hidePron,
        hideTrans = hideTrans,
        duckAudio = duckAudio,
        themeMode = themeMode.name,
        themePreset = themePreset.name,
        sessionMode = sessionMode.name,
        userNickname = userNickname,
        fontSizeSp = fontSizeSp,
        barOpacity = barOpacity,
        barWidthFraction = barWidthFraction,
        barButtonsMask = barButtons.toMask(),
        autoDockLandscape = autoDockLandscape,
        lockPosition = lockPosition,
        bootReminder = bootReminder,
    )

    private fun BackupSettingsItemV3.toDisplaySettings(): DisplaySettings {
        val d = DisplaySettings()
        val legacyMode = enumOrDefault(readingMode, d.readingMode)
        return DisplaySettings(
            dictKey = dictKey.ifBlank { d.dictKey },
            displayMode = DisplayMode.fromStored(displayMode),
            readingMode = legacyMode,
            plans = ReadingPlansJson.decode(plans, legacyMode),
            backgroundListening = backgroundListening,
            dailyGoal = dailyGoal,
            afterReadHalf = afterReadHalf,
            animation = enumOrDefault(animation, d.animation),
            animationMs = animationMs,
            delayMeaning = delayMeaning,
            showProgress = showProgress,
            highlightLetter = highlightLetter,
            spellingRate = spellingRate,
            afterReadSec = afterReadSec,
            staySec = staySec ?: silentSec ?: d.staySec,
            scrollSpeedDp = scrollSpeedDp,
            playOrder = enumOrDefault(playOrder, d.playOrder),
            sessionMode = enumOrDefault(sessionMode, d.sessionMode),
            autoSpeak = autoSpeak && !(muted ?: hidePron),
            tapToSpeak = tapToSpeak,
            accent = enumOrDefault(accent, d.accent),
            speechRate = speechRate,
            hidePron = hidePron,
            hideTrans = hideTrans,
            duckAudio = duckAudio,
            themeMode = enumOrDefault(themeMode, d.themeMode),
            themePreset = enumOrDefault(themePreset, d.themePreset),
            userNickname = userNickname.ifBlank { d.userNickname },
            fontSizeSp = fontSizeSp,
            barOpacity = barOpacity,
            barWidthFraction = barWidthFraction,
            barButtons = BarButtons.fromMask(barButtonsMask),
            autoDockLandscape = autoDockLandscape,
            lockPosition = lockPosition,
            bootReminder = bootReminder,
        ).clamped()
    }

    private fun BackupSettingsItem.toDisplaySettings(): DisplaySettings {
        val d = DisplaySettings()
        return DisplaySettings(
            dictKey = dictKey.ifBlank { d.dictKey },
            displayMode = DisplayMode.fromStored(displayMode),
            staySec = staySec ?: d.staySec,
            scrollSpeedDp = scrollSpeedDp,
            playOrder = enumOrDefault(playOrder, d.playOrder),
            autoSpeak = autoSpeak && !hidePron,
            tapToSpeak = tapToSpeak,
            accent = enumOrDefault(accent, d.accent),
            speechRate = speechRate,
            hidePron = hidePron,
            hideTrans = hideTrans,
            duckAudio = duckAudio,
            themePreset = enumOrDefault(themePreset, d.themePreset),
            fontSizeSp = fontSizeSp,
            barOpacity = barOpacity,
            barWidthFraction = barWidthFraction,
            barButtons = BarButtons.fromMask(barButtonsMask),
            autoDockLandscape = autoDockLandscape,
            lockPosition = lockPosition,
            bootReminder = bootReminder,
        ).clamped()
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String, fallback: T): T {
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
    }

    private fun cleanText(value: String?): String {
        if (value.isNullOrBlank()) return ""
        val unescaped = value
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        return htmlTagRegex.replace(unescaped, "").trim()
    }

    private fun cleanPhonetic(value: String?): String {
        val text = cleanText(value)
        if (text.length >= 2 && ((text.startsWith("/") && text.endsWith("/")) || (text.startsWith("[") && text.endsWith("]")))) {
            return text.substring(1, text.length - 1).trim()
        }
        return text
    }

    private fun csvEscape(value: String): String {
        return if (value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }
    }

    private fun parseDelimitedLine(line: String, delimiter: Char): List<String> {
        val fields = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == delimiter && !inQuotes -> {
                    require(fields.size < 31) { "CSV 列数过多" }
                    fields.add(current.toString().trim())
                    current.setLength(0)
                }
                else -> current.append(ch)
            }
            require(current.length <= MAX_FIELD_LENGTH) { "CSV 字段过长" }
            i++
        }
        fields.add(current.toString().trim())
        return fields
    }
}
