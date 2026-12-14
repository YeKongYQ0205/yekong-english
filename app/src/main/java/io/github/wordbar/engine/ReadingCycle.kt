package io.github.wordbar.engine

import io.github.wordbar.model.DisplayMode
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.ReadingKind
import io.github.wordbar.model.WordEntry
import io.github.wordbar.model.listeningMeanings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

enum class ReadingStage { WORD, SPELL, REPEAT, MEANING, REST }

data class ReadingProgress(
    val stage: ReadingStage = ReadingStage.WORD,
    val letter: Int? = null,
    val revealed: Boolean = false,
    val fraction: Float = 0f,
    val segments: Int = 1,
    val stepIndex: Int = 0,
)

internal data class ReadingFrame(val revision: Long, val progress: ReadingProgress)

internal data class ReadingStep(
    val text: String,
    val stage: ReadingStage,
    val letter: Int? = null,
    val overlayText: String = text,
) {
    val chinese get() = stage == ReadingStage.MEANING

    // 在每次开口前选择文本，切换前后台时无需重建朗读轮次或重置倒计时。
    fun textFor(overlayVisible: Boolean) = if (overlayVisible) overlayText else text
}

private data class Segment(val index: Int, val gapMs: Long, val utterances: List<ReadingStep>)

private fun sequenceFor(word: WordEntry, settings: DisplaySettings): List<Segment> {
    if (!settings.autoSpeak || word.word.isBlank()) return emptyList()
    val plan = settings.plans.active
    // 同一方案可能多次读中文。首次用到时才解析，重复步骤复用同一份标注。
    val chinese by lazy {
        val focus = word.listeningMeanings().spoken
        val all = word.trans.map { it.tran.trim() }.filter { it.isNotEmpty() }.joinToString("，")
        ReadingStep(focus, ReadingStage.MEANING, overlayText = all)
    }
    return plan.steps.mapIndexedNotNull { index, kind ->
        val utterances = when (kind) {
            ReadingKind.ENGLISH -> listOf(ReadingStep(word.word, if (index == 0) ReadingStage.WORD else ReadingStage.REPEAT))
            ReadingKind.SPELL -> word.word.mapIndexedNotNull { offset, c ->
                if (c in 'a'..'z' || c in 'A'..'Z') ReadingStep(c.uppercase(), ReadingStage.SPELL, offset) else null
            }
            ReadingKind.CHINESE -> {
                if (settings.hideTrans || chinese.text.isEmpty()) return@mapIndexedNotNull null
                listOf(chinese)
            }
        }
        // 跳过某个步骤时，一并跳过进入该步骤前的等待。
        if (utterances.isEmpty()) null else Segment(index, plan.gapsMs.getOrNull(index - 1)?.toLong() ?: 0L, utterances)
    }
}

/**
 * 每次展示一个词对应一个朗读轮次。取消时保留朗读和计时位置及剩余等待时间，
 * 恢复时只需重读被打断的那一段。
 */
internal class ReadingCycle(
    word: WordEntry,
    private val settings: DisplaySettings,
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private val segments = sequenceFor(word, settings)
    private val timed = settings.displayMode == DisplayMode.FLASH
    private val manual = settings.displayMode == DisplayMode.MANUAL
    var silent = segments.isEmpty()
        private set
    var manualCompleted = false
        private set
    private var meaningSpoken = false
    private var segment = 0
    private var utterance = 0
    private val gap = Wait(0L)
    private val minimum = Wait(settings.staySec * 1000L)
    private val rest = Wait(
        if (timed) 0L else settings.afterReadSec * 1000L + (if (settings.afterReadHalf) 500L else 0L),
    )
    private var progress = ReadingProgress(
        revealed = !settings.hideTrans && !settings.delayMeaning,
        segments = if (timed || silent) 1 else segments.size,
    )

    private inner class Wait(var remaining: Long) {
        suspend fun await(keepWaiting: () -> Boolean = { true }, tick: (() -> Unit)? = null) {
            val initial = remaining
            val started = clock.markNow()
            while (remaining > 0 && keepWaiting()) {
                // 恢复时沿用原来的 100 毫秒计时节奏，以便按时揭晓释义。
                val duration = if (tick == null) remaining else (remaining - 1L) % 100L + 1L
                val tickStart = clock.markNow()
                try {
                    delay(duration)
                } catch (cancelled: CancellationException) {
                    remaining -= tickStart.elapsedNow().inWholeMilliseconds.coerceIn(0L, duration)
                    throw cancelled
                }
                // 两次计时之间的渲染耗时也计入已用时间，避免误差累积。
                remaining = minOf(remaining - duration, initial - started.elapsedNow().inWholeMilliseconds).coerceAtLeast(0L)
                tick?.invoke()
            }
        }
    }

    suspend fun run(
        render: (ReadingProgress) -> Unit,
        requireAudio: () -> Boolean = { false },
        speak: suspend (ReadingStep) -> Boolean,
    ): Boolean = coroutineScope {
        fun update(value: ReadingProgress) {
            progress = value
            render(value)
        }
        suspend fun countdown(wait: Wait, seconds: Int) {
            val duration = seconds * 1000L
            wait.await(keepWaiting = { !silent || !requireAudio() }) {
                update(progress.copy(
                    fraction = 1f - wait.remaining.toFloat() / duration,
                    revealed = progress.revealed || (settings.delayMeaning && silent && wait.remaining <= duration / 2),
                ))
            }
        }

        // 取消无声展示后，下一次恢复仍应尝试发音。
        // 即使处于手动模式，也要把游标留在发音失败的步骤。
        if (silent && segments.isNotEmpty()) {
            silent = false
            progress = progress.copy(segments = if (timed) 1 else segments.size)
        }
        render(progress)
        // 单词不可见时，无法靠无声倒计时完成学习。
        if (silent && requireAudio()) return@coroutineScope false
        // 定时模式需同时满足最短显示时长和全部朗读完成两个条件。
        val timer = if (timed && !silent) launch { countdown(minimum, settings.staySec) } else null
        while (!silent && segment < segments.size) {
            gap.await()
            ensureActive()
            val current = segments[segment]
            val step = current.utterances[utterance]
            val partial = utterance.toFloat() / current.utterances.size
            update(progress.copy(
                stage = step.stage,
                stepIndex = current.index,
                letter = step.letter,
                revealed = progress.revealed || step.chinese,
                fraction = if (timed) progress.fraction else (segment + partial) / segments.size,
            ))
            // 只有朗读返回后才推进游标。中途取消时，恢复播放会从被打断的这一段开始。
            val spoken = speak(step)
            ensureActive()
            if (!spoken && !step.chinese) {
                timer?.cancelAndJoin()
                // 停在失败的语句上，以便点击播放时重试。
                if (requireAudio()) return@coroutineScope false
                // 等待语音引擎启动时，原定时长可能已经耗尽。
                // 改为无声展示时重新给足显示时间，并保留中途揭晓的机会。
                minimum.remaining = settings.staySec * 1000L
                silent = true
                update(ReadingProgress(revealed = progress.revealed))
                break
            }
            if (step.chinese && spoken) meaningSpoken = true
            if (++utterance == current.utterances.size) {
                utterance = 0
                segment += 1
                gap.remaining = segments.getOrNull(segment)?.gapMs ?: 0L
                update(progress.copy(
                    letter = null,
                    fraction = if (timed) progress.fraction else segment.toFloat() / segments.size,
                ))
            }
        }
        if (!silent && progress.stage != ReadingStage.REST) {
            // 即使中文语音不可用，也要给延迟揭晓的释义留出阅读时间。
            if (settings.delayMeaning && !meaningSpoken) rest.remaining = maxOf(rest.remaining, 1000L)
            update(progress.copy(stage = ReadingStage.REST, revealed = !settings.hideTrans))
        }
        if (manual) {
            manualCompleted = !silent
            return@coroutineScope false
        }
        if (silent) countdown(minimum, settings.staySec) else rest.await()
        timer?.join()
        !silent || !requireAudio()
    }
}
