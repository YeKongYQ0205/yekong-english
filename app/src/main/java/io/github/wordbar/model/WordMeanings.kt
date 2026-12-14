package io.github.wordbar.model

/** 区间相对于完整显示文本，含词性前缀和换行。语音只取这些区间中的原文。 */
internal data class WordMeanings(val text: String, val focusRanges: List<IntRange>) {
    val spoken: String
        get() = focusRanges.map { text.substring(it) }.distinct().joinToString("，")
}

internal fun TransItem.definition(): String =
    if (pos.isBlank()) tran.trim() else "${pos.trim().removeSuffix(".")}. ${tran.trim()}"

private val trailingNote = Regex("[（(][^（）()]+[）)]$")
private val inlinePos = Regex(
    """^(n|v|vt|vi|adj|a|adv|ad|prep|pron|conj|interj|int|num|art|aux|abbr|phr)\.\s*""",
    RegexOption.IGNORE_CASE,
)

// 旧词书可能把词性直接写在正文中。按原文位置切分，括号里的分号属于释义说明。
private inline fun String.forEachSense(initialPos: String, visit: (String, String, Int) -> Unit) {
    var pos = initialPos.trim().removeSuffix(".").lowercase()
    var depth = 0
    var start = 0
    for (i in 0..length) {
        if (i < length) {
            when (this[i]) {
                '（', '(', '[', '【' -> depth++
                '）', ')', ']', '】' -> depth = (depth - 1).coerceAtLeast(0)
            }
            if (depth != 0 || this[i] !in "；;\n") continue
        }
        while (start < i && this[start].isWhitespace()) start++
        val part = substring(start, i).trimEnd()
        val label = inlinePos.find(part)
        if (label != null) pos = label.groupValues[1].lowercase()
        val prefix = label?.value?.length ?: 0
        if (prefix < part.length) visit(pos, part.substring(prefix), start + prefix)
        start = i + 1
    }
}

internal fun WordEntry.listeningMeanings(): WordMeanings {
    val text = StringBuilder()
    val marked = mutableListOf<IntRange>()
    val fallback = mutableListOf<IntRange>()
    val seenByPos = mutableMapOf<String, MutableSet<String>>()
    // 格式相同的行只显示一次。后出现的重复行仍可能带有有效的重点标注。
    val lines = trans.filter { it.tran.isNotBlank() }.groupBy { it.definition() }
    for ((line, items) in lines) {
        if (text.isNotEmpty()) text.append('\n')
        text.append(line)
        // 旧词书可能把“n. ”直接写入释义。同一行有独立词性字段时，以它确定正文起点。
        val item = items.firstOrNull { it.pos.isNotBlank() } ?: items.first()
        val body = item.tran.trim()
        val offset = text.length - body.length
        val focus = items.flatMapTo(mutableSetOf()) { it.focus }
        body.forEachSense(item.pos) { pos, sense, index ->
            val start = offset + index
            val range = start until start + sense.length
            // 同一词性可跨行出现。先收集候选，直到检查完整词才知道是否需要它们。
            val seen = seenByPos.getOrPut(pos) { mutableSetOf() }
            if (seen.size < 2 && seen.add(sense)) fallback += range
            // 同一义项有时会在后面带括注重列。每个标注只加粗第一次命中的原文。
            if (focus.remove(sense)) {
                marked += range
            } else if (focus.isNotEmpty()) {
                // “钙（化学元素，符号 Ca）”可以只标“钙”。其他部分匹配仍然无效。
                val note = trailingNote.find(sense) ?: return@forEachSense
                val head = sense.take(note.range.first).trimEnd()
                if (head.isNotEmpty() && focus.remove(head)) marked += start until start + head.length
            }
        }
    }
    return WordMeanings(text.toString(), marked.ifEmpty { fallback })
}
