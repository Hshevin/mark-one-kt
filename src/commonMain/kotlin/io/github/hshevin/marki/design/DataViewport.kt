package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.math.ceil

/** Prefix sums are independent of the viewport. No cell measurement or scan to find a column. */
internal class DataViewport(columns: List<DataColumn<*>>) {
    private val widths = DoubleArray(columns.size + 1)
    private val weights = DoubleArray(columns.size + 1)
    private var extra = 0.0

    init {
        for ((i, column) in columns.withIndex()) {
            widths[i + 1] = widths[i] + column.width
            weights[i + 1] = weights[i] + column.weight
        }
    }

    val vertical = ScrollState()
    val horizontal = ScrollState()
    var bounds = Rect(0.0, 0.0, 0.0, 0.0)
        private set
    var body = bounds
        private set
    var rowHeight = 0.0
        private set

    fun checkpoint(): () -> Unit {
        val area = bounds
        val content = body
        val height = rowHeight
        val surplus = extra
        val restoreX = horizontal.checkpoint()
        val restoreY = vertical.checkpoint()
        return {
            bounds = area
            body = content
            rowHeight = height
            extra = surplus
            restoreX()
            restoreY()
        }
    }

    fun layout(area: Rect, count: Int, height: Double, heading: Double) {
        bounds = area
        rowHeight = height
        val header = minOf(area.h, heading)
        val space = area.h - header
        val content = count * height
        val gutter = minOf(10.0, area.w / 3, space / 3)
        // Either bar can cause the other to become necessary. Reserve the corner just once.
        val side = if (content > space || widths.last() > area.w && content > space - gutter) gutter else 0.0
        val width = area.w - side
        val bottom = if (widths.last() > width) gutter else 0.0
        body = Rect(0.0, header, width, space - bottom)
        vertical.layout(content, body.h)
        horizontal.layout(widths.last(), width)
        extra = (width - widths.last()).coerceAtLeast(0.0)
    }

    private fun edge(i: Int) = widths[i] + if (weights.last() == 0.0) 0.0 else extra * (weights[i] / weights.last())

    fun cell(i: Int, y: Double, height: Double): Rect {
        val start = edge(i)
        return Rect(start - horizontal.offset, y, edge(i + 1) - start, height)
    }

    fun columns(): IntRange {
        var lo = 0
        var hi = widths.lastIndex
        while (lo < hi) {
            val mid = lo + (hi - lo) / 2
            if (edge(mid + 1) <= horizontal.offset) lo = mid + 1 else hi = mid
        }
        var end = lo
        val stop = horizontal.offset + body.w
        while (end < widths.lastIndex && edge(end) < stop) end++
        return lo until end
    }

    /** The outer design page may itself be scrolled. Intersect it before requesting any row. */
    fun rows(count: Int, page: Rect): IntRange {
        val at = body.translate(bounds.x, bounds.y)
        val visible = at.intersection(page) ?: return IntRange.EMPTY
        val start = vertical.offset + (visible.top - at.top)
        val first = (start / rowHeight).toInt().coerceIn(0, count)
        val end = ceil((start + visible.h) / rowHeight).toInt().coerceIn(first, count)
        return first until end
    }

    fun reveal(row: Int, column: Int) {
        if (row >= 0) vertical.reveal(row * rowHeight, (row + 1.0) * rowHeight)
        if (column >= 0) horizontal.reveal(edge(column), edge(column + 1))
    }

    fun bars(scene: Scene, id: String, name: String, at: Pt, invalidate: () -> Unit) {
        if (vertical.maximum > 0) {
            vertical.bar(scene, "$id.vertical", DesignStrings.vertical(name),
                Rect(at.x + body.right, at.y + body.y, bounds.w - body.right, body.h), id, invalidate)
        }
        if (horizontal.maximum > 0) {
            horizontal.bar(scene, "$id.horizontal", DesignStrings.horizontal(name),
                Rect(at.x, at.y + body.bottom, body.w, bounds.h - body.bottom), Axis.HORIZONTAL, invalidate)
        }
    }
}
