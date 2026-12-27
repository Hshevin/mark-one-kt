package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

import kotlin.math.ceil

enum class Tone { NORMAL, MUTED, DANGER }

internal fun Scene.measure(words: String, style: TextStyle): Double =
    ceil(labelWidth(words, style.size, style.strong) ?: style.size * words.length)

/** 标题保留完整的读屏名称。可收缩标题默认允许尾部省略。 */
fun Ui.title(
    id: String, value: String, style: TextStyle = theme.type.title,
    overflow: Overflow = Overflow.ELLIPSIS, size: Size = Size.Natural,
) = copyText(id, "Title", value, style, Tone.NORMAL, overflow, size)

/** 正文按系统字体测量。允许省略的单行摘要需显式选择 ELLIPSIS。 */
fun Ui.text(
    id: String, value: String, style: TextStyle = theme.type.body, tone: Tone = Tone.NORMAL,
    overflow: Overflow = Overflow.WRAP, size: Size = Size.Natural,
) = copyText(id, "Text", value, style, tone, overflow, size)

private fun Ui.copyText(
    id: String, component: String, value: String, style: TextStyle, tone: Tone, overflow: Overflow, size: Size,
) {
    val paragraphs = value.lines()
    var lines = paragraphs
    add(Node(id, component, theme, size, measure = { scene ->
        val advance = paragraphs.maxOf { scene.measure(it, style) }
        Extent(advance, style.lineHeight, if (overflow == Overflow.ERROR) advance else minOf(advance, style.size * 3))
    }, heightAt = { scene, width ->
        lines = if (overflow == Overflow.WRAP) paragraphs.flatMap { scene.wrap(it, style, width) } else paragraphs
        lines.size * style.lineHeight
    }, draw = { _, box, background ->
        val ink = when (tone) {
            Tone.NORMAL -> theme.palette.text
            Tone.MUTED -> theme.palette.muted
            Tone.DANGER -> theme.palette.danger
        }
        for ((index, line) in lines.withIndex()) {
            val at = Rect(box.x, box.y + index * style.lineHeight, box.w, style.lineHeight)
            label(id, line, at, style, ink, background, overflow)
        }
        if (scene.describing && value.isNotEmpty()) scene.describe(ControlInfo(id, box, value, Role.TEXT))
    }))
}

// Break at whitespace or before a CJK base character, never in a UTF-16 pair or after a joiner.
// Leave an unbreakable word intact so the platform can ellipsize it and checks can flag it.
private fun Scene.wrap(line: String, style: TextStyle, width: Double): List<String> {
    if (line.isEmpty() || measure(line, style) <= width) return listOf(line)
    val breaks = mutableListOf<Int>()
    for (i in 1 until line.length) {
        val c = line[i]
        if (line[i - 1].isWhitespace() || line[i - 1] != '\u200d' &&
            (c in '\u3400'..'\u9fff' || c in '\u3041'..'\u3096' || c in '\u30a1'..'\u30fa' || c in '\uac00'..'\ud7a3')) {
            breaks += i
        }
    }
    breaks += line.length
    val result = mutableListOf<String>()
    var start = 0
    var index = 0
    while (index < breaks.size) {
        var lo = index
        var hi = breaks.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (measure(line.substring(start, breaks[mid]).trimEnd(), style) <= width) lo = mid else hi = mid - 1
        }
        result += line.substring(start, breaks[lo]).trimEnd()
        start = breaks[lo]
        index = lo + 1
    }
    return result
}
