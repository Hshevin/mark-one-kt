package extensions

import io.github.hshevin.marki.design.*

/** Local to the application. All children, including multi-line labels, keep their own behavior. */
class Grid(private val cell: Double, private val gap: Double, private val maximum: Int = 3) : LayoutPolicy {
    init { require(cell.isFinite() && cell > 0 && gap.isFinite() && gap >= 0 && maximum > 0) }

    override fun intrinsic(children: LayoutChildren): LayoutWidth = with(children) {
        val columns = minOf(maximum, count)
        if (columns == 0) return LayoutWidth(0.0)
        val minimum = indices.maxOf { minimumWidth(it) }
        val preferred = maxOf(cell, indices.maxOf { preferredWidth(it) })
        LayoutWidth(preferred * columns + gap * (columns - 1), minimum)
    }

    override fun measure(scope: LayoutMeasure): LayoutResult {
        if (scope.count == 0) return LayoutResult(0.0) {}
        val minimum = maxOf(cell, scope.indices.maxOf { scope.minimumWidth(it) })
        val fit = ((scope.width + gap) / (minimum + gap)).toInt()
        val columns = fit.coerceIn(1, minOf(maximum, scope.count))
        val w = (scope.width - (columns - 1) * gap).coerceAtLeast(0.0) / columns
        val heights = DoubleArray((scope.count - 1) / columns + 1)
        for (i in scope.indices) {
            val row = i / columns
            heights[row] = maxOf(heights[row], scope.measure(i, w))
        }
        val height = heights.sum() + (heights.size - 1) * gap
        return LayoutResult(height) {
            var y = 0.0
            for (i in indices) {
                val column = i % columns
                val row = i / columns
                if (column == 0 && row > 0) y += heights[row - 1] + gap
                place(i, column * (w + gap), y, heights[row])
            }
        }
    }
}
