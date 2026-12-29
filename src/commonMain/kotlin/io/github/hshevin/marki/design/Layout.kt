package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

/** The cross axis of a row or column. */
enum class Align { START, CENTER, END, STRETCH }

/** Surplus follows [weight] along the parent axis. A fixed dimension never grows. */
data class Size(
    val width: Double? = null, val height: Double? = null,
    val minWidth: Double = 0.0, val maxWidth: Double = Double.POSITIVE_INFINITY,
    val minHeight: Double = 0.0, val maxHeight: Double = Double.POSITIVE_INFINITY,
    val weight: Double = 0.0,
) {
    init {
        require(minWidth.isFinite() && minWidth >= 0 && maxWidth >= minWidth)
        require(minHeight.isFinite() && minHeight >= 0 && maxHeight >= minHeight)
        require(width == null || width.isFinite() && width in minWidth..maxWidth)
        require(height == null || height.isFinite() && height in minHeight..maxHeight)
        require(weight.isFinite() && weight >= 0)
    }

    internal fun width(value: Double) = width ?: value.coerceIn(minWidth, maxWidth)
    internal fun height(value: Double) = height ?: value.coerceIn(minHeight, maxHeight)

    companion object {
        val Natural = Size()
        val Grow = Size(weight = 1.0)
    }
}

enum class Overflow { WRAP, ELLIPSIS, ERROR }

/** Optional one-frame observations. No callbacks, field values or Scene references are retained. */
data class Placement(
    val id: String, val parent: String?, val component: String,
    val bounds: Rect, val viewport: Rect, val minimumWidth: Double, val minimumHeight: Double,
    val layer: Layer = Layer.CONTENT,
)

enum class Layer { CONTENT, SCROLL, OVERLAY, CUSTOM }

data class LabelMetrics(
    val id: String, val bounds: Rect, val advance: Double?, val style: TextStyle,
    val foreground: Rgba, val background: Rgba, val overflow: Overflow, val enabled: Boolean,
)

interface LayoutObserver {
    fun placed(item: Placement)
    fun label(item: LabelMetrics) {}
}

internal data class Extent(val width: Double, val height: Double, val minimum: Double = width)

internal class Group(
    val axis: Axis, val align: Align, val gap: Double, val padding: Double,
    val wrap: Boolean = false, val stackBelow: Double = 0.0, val sideWidth: Double = 0.0,
    val panel: Boolean = false,
)

/** Only explicit regions have a memo. A scrollbar probe needs aggregate sizes only. The live
 * children (including wrapped lines in text declarations) belong to exactly one width. */
internal class RegionLayout(private val nested: List<RegionLayout>) {
    class Flow(val width: Double, val height: Double, val minHeight: Double, val reads: StateReads)

    val intrinsic = StateReads()
    var measured = false
    var current: Flow? = null
    var probe: Flow? = null
    var arranged: Rect? = null
    var changed = false

    fun valid() = intrinsic.current() && current?.reads?.current() != false &&
        (probe === current || probe?.reads?.current() != false)

    /** The previous content width can become the next full width. Reuse the corresponding
     * subtree reads before the narrower pass replaces them, even across ordinary containers. */
    fun probeCurrent() {
        if (probe === current) return
        changed = true
        probe = current
        for (child in nested) child.probeCurrent()
    }

    fun subscribe(area: Rect?) {
        intrinsic.subscribe(area)
        current?.reads?.subscribe(area)
        if (probe !== current) probe?.reads?.subscribe(area)
    }

    fun discardFlow() {
        changed = true
        current = null
        arranged = null
    }
}

/** Row breaks are computed from measured minima before distributing width. Height is resolved
 * afterwards, including wrapped text. Only an explicit [Ui.region] can outlive a paint. */
internal class Node(
    val id: String, val component: String, val theme: Theme, val size: Size,
    val group: Group? = null, val measure: (Scene) -> Extent = { Extent(0.0, 0.0) },
    val heightAt: ((Scene, Double) -> Double)? = null,
    val unboundedInk: Boolean = false,
    val ink: InkBounds? = null,
    val wrapsAfter: Boolean = false,
    val customDrawing: Boolean = false,
    val draw: Frame.(Node, Rect, Rgba) -> Unit = { _, _, _ -> },
) {
    val children = mutableListOf<Node>()
    var layoutMotion: LayoutMotion? = null
    var layer: GroupLayer? = null
    var field: TextField? = null
    var form: FormAction? = null
    var regionLayout: RegionLayout? = null

    fun fieldBox(target: TextField): Rect? = if (field === target) bounds
        else children.firstNotNullOfOrNull { it.fieldBox(target) }

    fun ownsEditor(editor: TextField, state: UiState): Boolean =
        field === editor || state.data[id]?.owns(editor) == true || children.any { it.ownsEditor(editor, state) }
    var preferred = 0.0
        private set
    var minimum = 0.0
        private set
    var height = 0.0
        private set
    var minHeight = 0.0
        private set
    private var measured = 0.0
    private var contentHeight = 0.0
    private var x = 0.0
    private var y = 0.0
    private var width = 0.0
    private var rowHeight = 0.0
    private var vertical = false
    var bounds = Rect(0.0, 0.0, 0.0, 0.0)
        private set
    var paintBounds: Rect? = null
    var paintIndex: PaintIndex? = null

    fun measureTree(scene: Scene) {
        val layout = regionLayout ?: return measureContent(scene)
        if (layout.measured) return
        layout.intrinsic.collect { measureContent(scene) }
        layout.measured = true
    }

    private fun measureContent(scene: Scene) {
        val g = group
        if (g == null) {
            val content = measure(scene)
            measured = content.height
            preferred = size.width(content.width)
            minimum = size.width(content.minimum).coerceAtMost(preferred)
            return
        }
        children.forEach { it.measureTree(scene) }
        val row = g.axis == Axis.HORIZONTAL
        val gaps = gaps(g.gap)
        val min = if (row && !g.wrap && g.stackBelow == 0.0) children.sumOf { it.minimum } + gaps
            else children.maxOfOrNull { it.minimum } ?: 0.0
        val ideal = if (row) children.sumOf { it.preferred } + gaps
            else children.maxOfOrNull { it.preferred } ?: 0.0
        minimum = size.width(min + 2 * g.padding)
        preferred = size.width(ideal + 2 * g.padding).coerceAtLeast(minimum)
    }

    private fun gaps(gap: Double) = (children.size - 1).coerceAtLeast(0) * gap

    /** Each scroll owner chooses its final width independently. Only nodes that borrowed
     * aggregate heights from a different width can need materialization after that choice. */
    fun measurePage(scene: Scene, available: Double, viewport: Double): Double {
        measureTree(scene)
        val deferred = mutableListOf<Node>()
        reflow(scene, available, deferred)
        val bar = if (minHeight > viewport) minOf(10.0, available / 4) else 0.0
        if (bar > 0) reflow(scene, available - bar)
        for (node in deferred) {
            if (node.regionLayout?.current?.width != node.width) node.reflow(scene, node.width)
        }
        return bar
    }

    fun reflow(scene: Scene, available: Double) = reflow(scene, available, null)

    private fun reflow(scene: Scene, available: Double, probe: MutableList<Node>?) {
        width = available
        val layout = regionLayout ?: return flowContent(scene, probe)
        val known = if (layout.current?.width == available) layout.current else if (probe != null) layout.probe else null
        if (known?.width == available) {
            height = known.height
            minHeight = known.minHeight
            if (probe != null) {
                if (known === layout.current) layout.probeCurrent() else probe.add(this)
            }
            return
        }
        layout.discardFlow()
        val reads = StateReads()
        reads.collect { flowContent(scene, probe) }
        layout.current = RegionLayout.Flow(width, height, minHeight, reads)
        if (probe != null || layout.probe?.width == available) layout.probe = layout.current
    }

    private fun flowContent(scene: Scene, probe: MutableList<Node>?) {
        val g = group
        if (g == null) {
            contentHeight = heightAt?.invoke(scene, width) ?: measured
            height = size.height(contentHeight)
            minHeight = if (size.weight > 0) size.height(0.0) else height
            return
        }
        val inner = (width - 2 * g.padding).coerceAtLeast(0.0)
        vertical = g.axis == Axis.VERTICAL || inner < g.stackBelow
        if (vertical) {
            for (child in children) {
                val stretch = g.align == Align.STRETCH || g.stackBelow > 0
                val w = minOf(inner, if (stretch) child.size.width(inner) else child.preferred)
                child.x = g.padding + g.align.offset(inner - w)
                child.reflow(scene, w, probe)
            }
            val space = gaps(g.gap) + 2 * g.padding
            height = size.height(space + children.sumOf { it.height })
            minHeight = size.height(space + children.sumOf { it.minHeight })
        } else {
            var top = g.padding
            var start = 0
            while (start < children.size) {
                var end = start + 1
                var used = children[start].minimum
                var split = -1
                while (end < children.size) {
                    val next = used + g.gap + children[end].minimum
                    if (g.wrap && next > inner) {
                        // Keep the trailing group together, e.g. search and refresh in a toolbar.
                        if (split > start) end = split
                        break
                    }
                    if (children[end].wrapsAfter) split = end + 1
                    used = next
                    end++
                }
                val line = children.subList(start, end)
                val gap = minOf(g.gap, inner / (line.size - 1).coerceAtLeast(1))
                val content = (inner - gap * (line.size - 1)).coerceAtLeast(0.0)
                val widths = if (g.stackBelow > 0.0) {
                    val side = minOf(g.sideWidth, content)
                    doubleArrayOf(side, content - side)
                } else line.distribute(content, true)
                var left = g.padding
                for ((i, child) in line.withIndex()) {
                    child.x = left
                    child.y = top
                    child.reflow(scene, widths[i], probe)
                    left += widths[i] + gap
                }
                val tall = line.maxOf { it.height }
                for (child in line) child.rowHeight = tall
                top += tall
                start = end
                if (start < children.size) top += g.gap
            }
            height = size.height(top + g.padding)
            minHeight = height
        }
    }

    fun arrange(at: Rect) {
        if (regionLayout?.arranged == at) return
        regionLayout?.changed = true
        regionLayout?.arranged = null
        bounds = at
        arrangeChildren(at)
        indexPaint(measured, contentHeight)
        regionLayout?.arranged = at
    }

    private fun arrangeChildren(at: Rect) {
        val g = group ?: return
        if (children.isEmpty()) return
        if (vertical) {
            val available = (at.h - 2 * g.padding - gaps(g.gap)).coerceAtLeast(0.0)
            val heights = children.distribute(available, false)
            var top = at.y + g.padding
            for ((i, child) in children.withIndex()) {
                child.arrange(Rect(at.x + child.x, top, child.width, heights[i]))
                top += heights[i] + g.gap
            }
        } else {
            val single = children.last().y == g.padding
            for (child in children) {
                val row = if (single) (at.h - 2 * g.padding).coerceAtLeast(0.0) else child.rowHeight
                val h = minOf(row, if (g.align == Align.STRETCH) child.size.height(row) else child.height)
                val top = child.y + g.align.offset(row - h)
                child.arrange(Rect(at.x + child.x, at.y + top, child.width, h))
            }
        }
    }
}

private fun Align.offset(extra: Double) = when (this) {
    Align.START, Align.STRETCH -> 0.0
    Align.CENTER -> extra / 2
    Align.END -> extra
}

/** Shrink only the part above each minimum. When no solution exists, keep boxes disjoint
 * and expose the shortfall to the observer. Reassign surplus after a maximum is reached. */
private fun List<Node>.distribute(available: Double, horizontal: Boolean): DoubleArray {
    val result = DoubleArray(size) { if (horizontal) get(it).preferred else get(it).height }
    val total = result.sum()
    if (total > available) {
        val floor = sumOf { if (horizontal) it.minimum else it.minHeight }
        for ((i, child) in withIndex()) {
            val min = if (horizontal) child.minimum else child.minHeight
            result[i] = if (floor >= available) {
                if (floor == 0.0) 0.0 else min * (available / floor)
            } else min + (result[i] - min) * ((available - floor) / (total - floor))
        }
        return result
    }
    var remaining = available - total
    fun limit(i: Int) = with(get(i).size) {
        if (horizontal) width ?: maxWidth else height ?: maxHeight
    }
    while (remaining > 0.0001) {
        val weight = indices.sumOf { if (result[it] < limit(it)) get(it).size.weight else 0.0 }
        if (weight == 0.0) break
        val unit = remaining / weight
        val before = remaining
        for ((i, child) in withIndex()) {
            val more = minOf(unit * child.size.weight, (limit(i) - result[i]).coerceAtLeast(0.0))
            result[i] += more
            remaining -= more
        }
        if (before - remaining < 0.0001) break
    }
    return result
}
