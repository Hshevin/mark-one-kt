package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

// Grow probes only up to the next visual line. Unlike prose, an unbroken token must
// still wrap. Never put editor content or transient probes in the label cache.
internal fun Scene.areaLineEnd(value: String, start: Int, width: Double, style: TextStyle): Int {
    val ends = mutableListOf(start)
    var fit = 0
    var end = start
    while (true) {
        val target = maxOf(8, fit * 2)
        while (ends.size <= target && end < value.length && value[end] != '\n') {
            end = value.nextCluster(end)
            ends += end
        }
        if (end == start) return start
        if (directMeasure(value.substring(start, end), style) > width) break
        if (end == value.length || value[end] == '\n') return end
        fit = ends.lastIndex
    }
    var high = ends.lastIndex
    while (fit + 1 < high) {
        val mid = (fit + high) / 2
        if (directMeasure(value.substring(start, ends[mid]), style) <= width) fit = mid else high = mid
    }
    val limit = ends[maxOf(1, fit)]
    if (limit == value.length || value[limit] == '\n') return limit
    val probe = value.substring(start, ends[high])
    for (i in fit downTo 1) {
        if (probe.breakBefore(ends[i] - start)) return ends[i]
    }
    return limit
}

// Keep combining marks, flags, skin tones and joined emoji together at hard wraps.
private fun String.nextCluster(start: Int): Int {
    fun scalar(at: Int): Int {
        val first = this[at]
        if (!first.isHighSurrogate() || at + 1 >= length || !this[at + 1].isLowSurrogate()) return first.code
        return 0x10000 + ((first.code - 0xd800) shl 10) + this[at + 1].code - 0xdc00
    }
    val first = scalar(start)
    var i = start + if (first > 0xffff) 2 else 1
    if (first in 0x1f1e6..0x1f1ff && i < length && scalar(i) in 0x1f1e6..0x1f1ff) i += 2
    while (i < length && this[i] != '\n') {
        val c = scalar(i)
        if (c != 0x200d && this[i - 1] != '\u200d' && c !in 0x1f3fb..0x1f3ff && c !in 0xe0020..0xe007f &&
            c !in 0xe0100..0xe01ef && this[i].category != CharCategory.NON_SPACING_MARK &&
            this[i].category != CharCategory.COMBINING_SPACING_MARK && this[i].category != CharCategory.ENCLOSING_MARK) break
        i += if (c > 0xffff) 2 else 1
    }
    return i
}
