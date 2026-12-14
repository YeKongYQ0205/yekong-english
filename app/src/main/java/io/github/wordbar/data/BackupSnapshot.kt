package io.github.wordbar.data

import io.github.wordbar.model.DisplaySettings

internal class BackupCapacityException(cause: IllegalArgumentException) : IllegalArgumentException(
    "数据合并后无法完整备份，本次未保存。请检查词书内容和容量。", cause,
)

// 导入前将候选词书计入快照，确保保存成功后仍能导出完整备份。
internal suspend fun WordRepository.snapshotJson(
    settings: DisplaySettings, local: Boolean = false, extraBook: CustomBookBundle? = null,
): String {
    val (books, entries) = getAllWordbookExportData()
    val custom = getAllCustomBookBundles()
    return DictImporterExporter.exportFullBackupJson(
        progress = getAllProgress(),
        learning = exportBookLearning(),
        dailyStats = getAllDailyStats(),
        settings = settings,
        customBooks = if (extraBook == null) custom else custom + extraBook,
        wordbooks = DictImporterExporter.buildWordbookBackupItems(books, entries),
        localSnapshot = local,
    )
}

// 使用与导出相同的序列化器和容量上限。
// 译文、例句和转义字符占用的 UTF-8 字节数无法从行数推算。
internal suspend fun WordRepository.checkBackupCapacity(
    settings: DisplaySettings, extraBook: CustomBookBundle? = null,
) {
    try {
        snapshotJson(settings, extraBook = extraBook)
    } catch (e: IllegalArgumentException) {
        throw BackupCapacityException(e)
    }
}

internal suspend fun WordRepository.importCustomBook(settings: DisplaySettings, book: CustomBookBundle) {
    checkBackupCapacity(settings, book)
    saveCustomBook(book.dictKey, book.name, book.words)
}
