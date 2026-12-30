package io.github.hshevin.marki.design

import io.github.hshevin.marki.Axis

internal class Group(
    val policy: LayoutPolicy, val stretchedColumn: Boolean = false, val panel: Boolean = false,
) {
    var collection: ItemCollection? = null
    var scroll: ScrollPlan? = null

    constructor(
        axis: Axis, align: Align, gap: Double, padding: Double, wrap: Boolean = false, panel: Boolean = false,
    ) : this(
        if (axis == Axis.VERTICAL) ColumnPolicy(align, gap, padding) else RowPolicy(align, gap, padding, wrap),
        axis == Axis.VERTICAL && align == Align.STRETCH, panel,
    )
}

private fun LayoutChildren.gaps(gap: Double) = (count - 1).coerceAtLeast(0) * gap

private fun Align.offset(extra: Double) = when (this) {
    Align.START, Align.STRETCH -> 0.0
    Align.CENTER -> extra / 2
    Align.END -> extra
}

private class ColumnPolicy(val align: Align, val gap: Double, val padding: Double) : LayoutPolicy {
    override fun intrinsic(children: LayoutChildren): LayoutWidth {
        val widest = super.intrinsic(children)
        return LayoutWidth(widest.preferred + 2 * padding, widest.minimum + 2 * padding)
    }

    override fun measure(scope: LayoutMeasure): LayoutResult {
        val inner = (scope.width - 2 * padding).coerceAtLeast(0.0)
        val space = scope.gaps(gap) + 2 * padding
        var preferred = 0.0
        var minimum = 0.0
        for (i in scope.indices) {
            val w = if (align == Align.STRETCH) scope.size(i).width(inner) else scope.preferredWidth(i)
            preferred += scope.measure(i, minOf(inner, w))
            minimum += scope.minimumHeight(i)
        }
        return LayoutResult(space + preferred, space + minimum) {
            val available = (height - 2 * padding - gaps(gap)).coerceAtLeast(0.0)
            val heights = distribute(indices, available, ::childHeight, ::minimumHeight) { size(it).height ?: size(it).maxHeight }
            var top = padding
            for (i in indices) {
                place(i, padding + align.offset(inner - childWidth(i)), top, heights[i])
                top += heights[i] + gap
            }
        }
    }
}

private class RowPolicy(
    val align: Align, val gap: Double, val padding: Double, val wrap: Boolean,
) : LayoutPolicy {
    override fun intrinsic(children: LayoutChildren): LayoutWidth = with(children) {
        val minimum = if (!wrap) indices.sumOf(::minimumWidth) + gaps(gap)
            else indices.maxOfOrNull(::minimumWidth) ?: 0.0
        LayoutWidth(indices.sumOf(::preferredWidth) + gaps(gap) + 2 * padding, minimum + 2 * padding)
    }

    private class Line(val indices: IntRange, val gap: Double, val top: Double, val height: Double)

    override fun measure(scope: LayoutMeasure): LayoutResult {
        val inner = (scope.width - 2 * padding).coerceAtLeast(0.0)
        val lines = mutableListOf<Line>()
        var top = padding
        var start = 0
        while (start < scope.count) {
            var end = start + 1
            var used = scope.minimumWidth(start)
            var split = -1
            while (end < scope.count) {
                val next = used + gap + scope.minimumWidth(end)
                if (wrap && next > inner) {
                    // Keep the trailing group together, e.g. search and refresh in a toolbar.
                    if (split > start) end = split
                    break
                }
                if (scope.breaksAfter(end)) split = end + 1
                used = next
                end++
            }
            val indices = start until end
            val space = minOf(gap, inner / (end - start - 1).coerceAtLeast(1))
            val content = (inner - space * (end - start - 1)).coerceAtLeast(0.0)
            val widths = scope.distribute(indices, content, scope::preferredWidth, scope::minimumWidth) {
                scope.size(it).width ?: scope.size(it).maxWidth
            }
            var tall = 0.0
            for (i in indices) tall = maxOf(tall, scope.measure(i, widths[i - start]))
            lines += Line(indices, space, top, tall)
            top += tall
            start = end
            if (start < scope.count) top += gap
        }
        return LayoutResult(top + padding) {
            for (line in lines) {
                val row = if (lines.size == 1) (height - 2 * padding).coerceAtLeast(0.0) else line.height
                var left = padding
                for (i in line.indices) {
                    val h = minOf(row, if (align == Align.STRETCH) size(i).height(row) else childHeight(i))
                    place(i, left, line.top + align.offset(row - h), h)
                    left += childWidth(i) + line.gap
                }
            }
        }
    }
}

/** Only the master-detail template chooses a fixed side or stacks both columns. */
internal class MasterDetailPolicy(
    private val gap: Double, private val stackBelow: Double, private val sideWidth: Double,
) : LayoutPolicy {
    private val stacked = ColumnPolicy(Align.STRETCH, gap, 0.0)
    override fun intrinsic(children: LayoutChildren): LayoutWidth = with(children) {
        LayoutWidth(preferredWidth(0) + preferredWidth(1) + gap, maxOf(minimumWidth(0), minimumWidth(1)))
    }

    override fun measure(scope: LayoutMeasure): LayoutResult {
        if (scope.width < stackBelow) return stacked.measure(scope)
        val total = scope.width - gap
        val side = minOf(sideWidth, total)
        val tall = maxOf(scope.measure(0, side), scope.measure(1, total - side))
        return LayoutResult(tall) {
            place(0, 0.0, 0.0, height)
            place(1, side + gap, 0.0, height)
        }
    }
}

/** Shrink only the part above each minimum. Reassign surplus after a maximum is reached. */
private inline fun LayoutChildren.distribute(
    range: IntRange, available: Double, natural: (Int) -> Double, minimum: (Int) -> Double, limit: (Int) -> Double,
): DoubleArray {
    val result = DoubleArray(range.last + 1 - range.first) { natural(it + range.first) }
    val total = result.sum()
    if (total > available) {
        val floor = range.sumOf { minimum(it) }
        for (i in range) {
            val slot = i - range.first
            val min = minimum(i)
            result[slot] = if (floor >= available) {
                if (floor == 0.0) 0.0 else min * (available / floor)
            } else min + (result[slot] - min) * ((available - floor) / (total - floor))
        }
        return result
    }
    var remaining = available - total
    while (remaining > 0.0001) {
        val weight = range.sumOf { if (result[it - range.first] < limit(it)) size(it).weight else 0.0 }
        if (weight == 0.0) break
        val unit = remaining / weight
        val before = remaining
        for (i in range) {
            val slot = i - range.first
            val more = minOf(unit * size(i).weight, (limit(i) - result[slot]).coerceAtLeast(0.0))
            result[slot] += more
            remaining -= more
        }
        if (before - remaining < 0.0001) break
    }
    return result
}
