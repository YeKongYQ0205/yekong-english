package io.github.wordbar.ui.settings

import io.github.wordbar.model.ReadingPlan
import io.github.wordbar.model.standardGapMs
import kotlin.math.abs

// 按实际行中心判断放置位置以适应字号与换行，固定的英文首步不参与排序。
internal fun dropTarget(centers: List<Float>, index: Int, offset: Float): Int {
    val y = centers[index] + offset
    return (1..centers.lastIndex).minBy { abs(centers[it] - y) }
}

internal fun gapFraction(ms: Int): Float = ms.toFloat() / ReadingPlan.MAX_GAP_MS

internal fun seconds(ms: Int): String = "${ms / 1000}.${ms % 1000 / 100} 秒"

internal fun ReadingPlan.changesSince(saved: ReadingPlan): String = buildList {
    if (name.trim() != saved.name.trim()) add("已修改方案名称")
    if (steps != saved.steps) add("朗读顺序改为 $summary")
    gapsMs.forEachIndexed { i, ms ->
        val old = saved.gapsMs.getOrNull(i)
        val samePair = saved.steps.getOrNull(i) == steps[i] && saved.steps.getOrNull(i + 1) == steps[i + 1]
        if (!samePair || old != ms) {
            val before = if (samePair && old != null) "${seconds(old)} → " else ""
            val mark = if (ms == standardGapMs(steps[i], steps[i + 1])) "（标准）" else ""
            add("间隔 ${i + 1}　$before${seconds(ms)}$mark")
        }
    }
}.joinToString("\n")
