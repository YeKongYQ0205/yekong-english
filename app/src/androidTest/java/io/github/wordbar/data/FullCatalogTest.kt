package io.github.wordbar.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.wordbar.WordBarApplication
import io.github.wordbar.model.listeningMeanings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FullCatalogTest {
    @Test fun everyBundledWordSpeaksItsMarkedSenses() = runBlocking {
        val repo = ApplicationProvider.getApplicationContext<WordBarApplication>().container.wordRepository
        val books = repo.getAllDicts().filterNot { it.isCustom }
        assertEquals(
            mapOf("CET4" to 4550, "CET6" to 3992, "KaoYan" to 5047, "TOEFL" to 10367,
                "TOEIC" to 9657, "IELTS" to 5274, "GRE" to 9984),
            books.associate { it.key to it.totalCount },
        )
        // 通过实际安装的 Room 词库和播放器解析规则逐页验证，防止只检查源数据而遗漏打包差异。
        for (book in books) {
            for (offset in 0 until book.totalCount step 256) {
                val words = repo.getWordsForDict(book.key, 256, offset)
                assertEquals(minOf(256, book.totalCount - offset), words.size)
                for (word in words) {
                    val marked = word.trans.flatMap { it.focus }
                    val message = "${book.key}/${word.word}"
                    assertTrue(message, word.sentences.isEmpty() && word.exams.isEmpty())
                    assertTrue(message, marked.size in 1..2)
                    val meanings = word.listeningMeanings()
                    // 语音会去重，单独核对加粗区间才能发现重复高亮或漏标。
                    assertEquals(message, marked, meanings.focusRanges.map { meanings.text.substring(it) })
                    assertEquals(message, marked.joinToString("，"), meanings.spoken)
                }
            }
        }
    }
}
