package io.github.wordbar.model

import io.github.wordbar.model.ReadingKind.CHINESE
import io.github.wordbar.model.ReadingKind.ENGLISH
import io.github.wordbar.model.ReadingKind.SPELL
import kotlinx.serialization.Serializable

@Serializable
enum class ReadingKind(val label: String) {
    ENGLISH("英文"), CHINESE("中文"), SPELL("拼读")
}

fun standardGapMs(from: ReadingKind, to: ReadingKind): Int = when {
    from == CHINESE -> 800
    to == CHINESE -> 1000
    else -> 500
}

private val templates = listOf(
    ReadingPlan("full", "完整跟读", listOf(ENGLISH, SPELL, ENGLISH, CHINESE)),
    ReadingPlan("pair", "英中对照", listOf(ENGLISH, CHINESE)),
    ReadingPlan("repeat", "重复跟读", listOf(ENGLISH, CHINESE, ENGLISH, CHINESE)),
)

private const val LEGACY_MAX_GAP_MS = 10_000

@Serializable
data class ReadingPlan(
    val id: String,
    val name: String,
    val steps: List<ReadingKind>,
    val gapsMs: List<Int> = steps.zipWithNext(::standardGapMs),
) {
    val builtIn: Boolean get() = templates.any { it.id == id }
    val summary: String get() = steps.joinToString(" → ") { it.label }

    internal fun valid(maxGapMs: Int = MAX_GAP_MS): Boolean {
        val template = templates.find { it.id == id }
        return id.isNotBlank() && name.isNotBlank() &&
            steps.size in 1..MAX_STEPS && steps.first() == ENGLISH &&
            gapsMs.size == steps.size - 1 && gapsMs.all { it in 0..maxGapMs && it % GAP_STEP_MS == 0 } &&
            (template == null || (template.name == name && template.steps == steps))
    }

    fun resetGaps() = copy(gapsMs = steps.zipWithNext(::standardGapMs))

    internal fun clampedGaps(): ReadingPlan =
        if (gapsMs.any { it !in 0..MAX_GAP_MS }) copy(gapsMs = gapsMs.map(::clampGapMs)) else this

    fun withGap(index: Int, ms: Int): ReadingPlan {
        if (index !in gapsMs.indices) return this
        val rounded = (clampGapMs(ms) + GAP_STEP_MS / 2) / GAP_STEP_MS * GAP_STEP_MS
        return copy(gapsMs = gapsMs.toMutableList().apply { this[index] = rounded })
    }

    fun add(kind: ReadingKind): ReadingPlan {
        if (builtIn || steps.size >= MAX_STEPS) return this
        return copy(steps = steps + kind, gapsMs = gapsMs + standardGapMs(steps.last(), kind))
    }

    fun replace(index: Int, kind: ReadingKind): ReadingPlan {
        if (builtIn || index !in 1..steps.lastIndex || steps[index] == kind) return this
        val changed = steps.toMutableList().apply { this[index] = kind }
        return copy(steps = changed, gapsMs = gapsMs.mapIndexed { i, old ->
            if (i == index || i + 1 == index) standardGapMs(changed[i], changed[i + 1]) else old
        })
    }

    fun remove(index: Int): ReadingPlan {
        if (builtIn || index !in 1..steps.lastIndex) return this
        return reorder(steps.indices.filterNot { it == index })
    }

    fun move(from: Int, to: Int): ReadingPlan {
        if (builtIn || from !in 1..steps.lastIndex || to !in 1..steps.lastIndex) return this
        return reorder(steps.indices.toMutableList().apply { add(to, removeAt(from)) })
    }

    // 重复步骤靠原始下标区分，只有原本相邻的步骤才能沿用自定义间隔。
    private fun reorder(order: List<Int>) = copy(
        steps = order.map { steps[it] },
        gapsMs = order.zipWithNext { left, right ->
            if (right == left + 1) gapsMs[left] else standardGapMs(steps[left], steps[right])
        },
    )

    companion object {
        const val MAX_STEPS = 6
        const val MAX_GAP_MS = 1_000
        const val GAP_STEP_MS = 100

        internal fun clampGapMs(ms: Int): Int = ms.coerceIn(0, MAX_GAP_MS)
    }
}

@Serializable
data class ReadingPlans(
    val all: List<ReadingPlan> = templates,
    val selectedId: String = templates.first().id,
) {
    val active: ReadingPlan get() = all.find { it.id == selectedId } ?: templates.first()

    fun select(id: String): ReadingPlans = if (all.any { it.id == id }) copy(selectedId = id) else this

    fun save(plan: ReadingPlan, activate: Boolean = true): ReadingPlans {
        val saved = plan.copy(name = plan.name.trim())
        require(saved.valid()) { "请检查方案名称、步骤和间隔" }
        val index = all.indexOfFirst { it.id == saved.id }
        val updated = if (index < 0) all + saved else all.toMutableList().apply { this[index] = saved }
        return ReadingPlans(updated, if (activate) saved.id else selectedId)
    }

    fun delete(id: String): ReadingPlans {
        if (all.none { it.id == id && !it.builtIn }) return this
        return ReadingPlans(all.filterNot { it.id == id }, if (selectedId == id) templates.first().id else selectedId)
    }

    internal fun validated(): ReadingPlans {
        val valid = all.filter { it.valid(maxGapMs = LEGACY_MAX_GAP_MS) }
            .distinctBy { it.id }
            .map(ReadingPlan::clampedGaps)
        val restored = templates.map { template -> valid.find { it.id == template.id } ?: template } +
            valid.filterNot { it.builtIn }
        return ReadingPlans(restored).select(selectedId)
    }

    companion object {
        fun fromLegacy(mode: ReadingMode): ReadingPlans = when (mode) {
            ReadingMode.FULL -> ReadingPlans()
            ReadingMode.WORD_MEANING -> ReadingPlans().select("pair")
            ReadingMode.WORD -> ReadingPlans().save(ReadingPlan("word", "仅英文", listOf(ENGLISH)))
            ReadingMode.SPELL -> ReadingPlans().save(ReadingPlan("spell", "英文拼读", listOf(ENGLISH, SPELL, ENGLISH)))
        }
    }
}
