package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

import kotlin.math.ceil

enum class Tone { NORMAL, MUTED, DANGER }

internal fun Scene.measure(words: String, style: TextStyle): Double =
    textMeasurements?.lookup(this, words, style)?.advance ?: directMeasure(words, style)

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

internal fun Ui.copyText(
    local: String, component: String, value: String, style: TextStyle, tone: Tone, overflow: Overflow, size: Size,
    role: Role = Role.TEXT, subject: String? = null,
) {
    val id = ids[local]
    val paragraphs = if ('\n' in value || '\r' in value) value.lines() else listOf(value)
    val cacheable = value.length <= TextMeasurements.MAX_LENGTH
    val unbounded = paragraphs.any { it.hasUnboundedInk() }
    var alwaysPaint: List<Int> = emptyList()
    val saved = rememberInk()
    var lines = paragraphs
    add(Node(id, component, theme, size, ink = InkBounds.text, unboundedInk = unbounded, measure = { scene ->
        val advance = paragraphs.maxOf {
            if (cacheable) scene.measure(it, style) else scene.directMeasure(it, style)
        }
        // Move a short unbreakable label (a version, file id or hex value) to the next row
        // instead of shrinking it as if it were wrappable prose.
        val flexible = overflow == Overflow.ELLIPSIS || overflow == Overflow.WRAP &&
            paragraphs.any { line -> (1 until line.length).any { line.breakBefore(it) } }
        Extent(advance, style.lineHeight, if (flexible) minOf(advance, style.size * 3) else advance)
    }, heightAt = { scene, width ->
        // A wrap may change without moving the outer box. Only the next real paint can
        // establish a reusable set of paragraph lines.
        if (overflow == Overflow.WRAP) saved?.record?.invalidate()
        lines = if (overflow == Overflow.WRAP) paragraphs.flatMap { scene.wrap(it, style, width, cacheable) } else paragraphs
        if (unbounded) alwaysPaint = lines.indices.filter { lines[it].hasUnboundedInk() }
        lines.size * style.lineHeight
    }, draw = { _, box, background ->
        if (inputs.describing && value.isNotEmpty()) inputs.describe(ControlInfo(id, box, value, role, subject = subject))
        ink {
            val ink = when (tone) {
                Tone.NORMAL -> theme.palette.text
                Tone.MUTED -> theme.palette.muted
                Tone.DANGER -> theme.palette.danger
            }
            paragraph(saved, id, lines, box, style, ink, background, overflow, alwaysPaint)
        }
    }))
}

private const val opening = "（《「『“‘〈【〔［｛〖〘〚([{"
private const val closing = "）》」』”’〉】〕］｝〗〙〛)]}、。，．：；？！"
private fun Char.cjkBase(): Boolean = this in '\u3400'..'\u9fff' || this in '\u3041'..'\u3096' ||
    this in '\u30a1'..'\u30fa' || this in '\uac00'..'\ud7a3'

// Keep a bracket with its contents, even across a run of spaces. Inspect each run only
// at the following non-space character. Never split UTF-16 pairs, joined emoji or Latin IDs.
internal fun String.breakBefore(i: Int): Boolean {
    val c = this[i]
    if (c.isWhitespace() || c in closing) return false
    var left = i - 1
    while (left >= 0 && this[left].isWhitespace()) left--
    if (left < 0 || this[left] in opening) return false
    if (left < i - 1) return true
    if (this[left] == '\u200d') return false
    return c.cjkBase() || c in opening && (c.code > 127 || this[left].cjkBase())
}

internal fun Scene.directMeasure(words: String, style: TextStyle): Double {
    val measured = labelWidth(words, style.size, style.strong, style.italic)
    if (measured == null || !measured.isFinite() || measured < 0.0) textMeasurements?.clear()
    return ceil(measured ?: style.size * words.length)
}

private fun Scene.wrap(line: String, style: TextStyle, width: Double, cacheable: Boolean): List<String> {
    if (line.isEmpty()) return listOf(line)
    val label = if (cacheable && width.isFinite()) textMeasurements?.lookup(this, line, style) else null
    if ((label?.advance ?: directMeasure(line, style)) <= width) return listOf(line)
    label?.breaks(width)?.let { ends ->
        var start = 0
        return ends.map { end -> line.substring(start, end).trimEnd().also { start = end } }
    }
    // Binary search probes are transient. A long document must never fill the cache with short fragments.
    val breaks = mutableListOf<Int>()
    for (i in 1 until line.length) if (line.breakBefore(i)) breaks += i
    breaks += line.length
    val result = mutableListOf<String>()
    val ends = if (label == null) null else IntArray(breaks.size)
    var start = 0
    var index = 0
    while (index < breaks.size) {
        var lo = index
        // Bound the search by the next line, not half of an arbitrarily long document.
        var hi = minOf(index + 1, breaks.lastIndex)
        while (hi < breaks.lastIndex && directMeasure(line.substring(start, breaks[hi]).trimEnd(), style) <= width) {
            lo = hi
            hi = minOf(hi + (hi - index), breaks.lastIndex)
        }
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (directMeasure(line.substring(start, breaks[mid]).trimEnd(), style) <= width) lo = mid else hi = mid - 1
        }
        if (ends != null) ends[result.size] = breaks[lo]
        result += line.substring(start, breaks[lo]).trimEnd()
        start = breaks[lo]
        index = lo + 1
    }
    if (ends != null) label?.remember(width, ends.copyOf(result.size))
    return result
}
