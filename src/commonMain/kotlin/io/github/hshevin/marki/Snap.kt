package io.github.hshevin.marki

import kotlin.math.abs
import kotlin.math.round

private fun Rect.finiteBounds() = left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() &&
    w >= 0.0 && h >= 0.0

/** A stationary reference in document coordinates. Use measure=false for an artboard or frame that
 * supplies alignment lines but should not participate in gap measurements. */
data class SnapTarget(val id: String, val bounds: Rect, val priority: Int = 0, val measure: Boolean = true) {
    init { require(id.isNotBlank() && bounds.finiteBounds()) }
}

data class SnapGrid(val step: Pt, val origin: Pt = Pt.ZERO) {
    constructor(step: Double, origin: Pt = Pt.ZERO) : this(Pt(step, step), origin)
    init {
        require(step.x > 0 && step.x.isFinite() && step.y > 0 && step.y.isFinite())
        require(origin.x.isFinite() && origin.y.isFinite())
    }
}

/** Thresholds and the priority tie window are in screen *logical* units, independent of backing DPI. */
data class SnapOptions(
    val enabled: Boolean = true,
    val edges: Boolean = true,
    val centers: Boolean = true,
    val equalSpacing: Boolean = true,
    val distances: Boolean = true,
    val grid: SnapGrid? = null,
    val enter: Double = 6.0,
    val leave: Double = 10.0,
    val tie: Double = 1.0,
) {
    init {
        require(enter.isFinite() && enter >= 0.0 && leave.isFinite() && leave >= enter)
        require(tie.isFinite() && tie >= 0.0)
    }
}

/** Default precedence for near ties, from highest to lowest. */
enum class SnapKind { EDGE, CENTER, SPACING, GRID }

data class SnapMatch(val kind: SnapKind, val delta: Double, val coordinate: Double, val targetIds: List<String>)

/** [axis] is the corrected direction. For example, an x adjustment has a vertical guide. */
data class SnapGuide(val axis: Axis, val from: Pt, val to: Pt, val kind: SnapKind)
data class SnapDistance(val axis: Axis, val from: Pt, val to: Pt, val equal: Boolean) {
    val value get() = abs(axis.coordinate(to) - axis.coordinate(from))
}

data class SnapResult(
    val bounds: Rect, val x: SnapMatch? = null, val y: SnapMatch? = null,
    val guides: List<SnapGuide> = emptyList(), val distances: List<SnapDistance> = emptyList(),
)

/** One gesture. Always pass the raw, unsnapped proposal. The two latches remember features, not
 * offsets, so moving or removing a reference does not leave a stale guide behind. */
class SnapSession(val options: SnapOptions = SnapOptions()) {
    private var horizontal: SnapKey? = null
    private var vertical: SnapKey? = null

    fun reset() {
        horizontal = null
        vertical = null
    }

    fun solve(
        raw: Rect, targets: List<SnapTarget>, zoom: Double = 1.0, movingId: String? = null, bypass: Boolean = false,
    ): SnapResult {
        require(raw.finiteBounds() && zoom.isFinite() && zoom > 0.0)
        if (bypass || !options.enabled) {
            reset()
            return SnapResult(raw)
        }
        val references = if (movingId == null) targets else targets.filterNot { it.id == movingId }
        val ids = mutableSetOf<String>()
        require(references.all { ids.add(it.id) }) { "Snap target ids must be unique" }
        val x = SnapAxis(Axis.HORIZONTAL, raw, references, options, zoom)
        val y = SnapAxis(Axis.VERTICAL, raw, references, options, zoom)
        val a = x.solve(horizontal)
        val b = y.solve(vertical)
        horizontal = a?.key
        vertical = b?.key
        val result = raw.copy(x = a?.position ?: raw.x, y = b?.position ?: raw.y)
        val guides = mutableListOf<SnapGuide>()
        val distances = mutableListOf<SnapDistance>()
        x.annotate(a, result, guides, distances)
        y.annotate(b, result, guides, distances)
        return SnapResult(result, a?.match(), b?.match(), guides, distances)
    }
}

private enum class Feature { START, END, CENTER, BETWEEN, BEFORE, AFTER, GRID }

private data class SnapKey(
    val source: Feature, val target: Feature, val first: String?, val second: String?, val grid: Double?,
)

private class Candidate(
    val kind: SnapKind, val key: SnapKey, val coordinate: Double, val position: Double, val delta: Double,
    val first: SnapTarget?, val second: SnapTarget?,
) {
    val priority = if (second == null) first?.priority ?: 0 else maxOf(first!!.priority, second.priority)
    fun match() = SnapMatch(kind, delta, coordinate, listOfNotNull(key.first, key.second))

    companion object {
        val order = compareByDescending<Candidate> { it.priority }
            .thenBy { it.kind }
            .thenBy { abs(it.delta) }
            .thenBy { it.key.first }
            .thenBy { it.key.second }
            .thenBy { it.key.source }
            .thenBy { it.key.target }
    }
}

private class SnapAxis(
    private val axis: Axis, private val raw: Rect, private val targets: List<SnapTarget>,
    private val options: SnapOptions, private val zoom: Double,
) {
    private val candidates = mutableListOf<Candidate>()
    private fun start(box: Rect) = if (axis == Axis.HORIZONTAL) box.x else box.y
    private fun end(box: Rect) = start(box) + axis.length(box)
    private fun low(box: Rect) = if (axis == Axis.HORIZONTAL) box.y else box.x
    private fun high(box: Rect) = low(box) + axis.other.length(box)
    private fun point(at: Double, cross: Double) = if (axis == Axis.HORIZONTAL) Pt(at, cross) else Pt(cross, at)

    private fun offer(
        kind: SnapKind, source: Feature, target: Feature, coordinate: Double,
        first: SnapTarget? = null, second: SnapTarget? = null,
    ) {
        val position = when (source) {
            Feature.END -> coordinate - axis.length(raw)
            Feature.CENTER -> coordinate - axis.length(raw) / 2
            else -> coordinate
        }
        val delta = position - start(raw)
        if (!delta.isFinite() || abs(delta) * zoom > options.leave) return
        val key = SnapKey(source, target, first?.id, second?.id, coordinate.takeIf { kind == SnapKind.GRID })
        candidates += Candidate(kind, key, coordinate, position, delta, first, second)
    }

    fun solve(held: SnapKey?): Candidate? {
        for (target in targets) {
            val box = target.bounds
            if (options.edges) {
                offer(SnapKind.EDGE, Feature.START, Feature.START, start(box), target)
                offer(SnapKind.EDGE, Feature.START, Feature.END, end(box), target)
                offer(SnapKind.EDGE, Feature.END, Feature.START, start(box), target)
                offer(SnapKind.EDGE, Feature.END, Feature.END, end(box), target)
            }
            if (options.centers) offer(SnapKind.CENTER, Feature.CENTER, Feature.CENTER, axis.coordinate(box.center), target)
        }
        options.grid?.let {
            val pitch = axis.coordinate(it.step)
            val offset = axis.coordinate(it.origin)
            val at = offset + round((start(raw) - offset) / pitch) * pitch
            offer(SnapKind.GRID, Feature.GRID, Feature.GRID, at)
            // The previous line may no longer be the nearest on a fine grid.
            held?.grid?.let { old -> offer(SnapKind.GRID, Feature.GRID, Feature.GRID, old) }
        }
        if (options.equalSpacing) spacing()
        if (held != null) candidates.firstOrNull { it.key == held }?.let { return it }

        // Establish the nearest band before comparing priorities. Pairwise fuzzy comparators can
        // be non-transitive and produce a different result when the application reorders targets.
        val nearest = candidates.minOfOrNull { abs(it.delta) * zoom } ?: return null
        val within = minOf(options.enter, nearest + options.tie)
        return candidates.asSequence().filter { abs(it.delta) * zoom <= within }.minWithOrNull(Candidate.order)
    }

    private fun crosses(a: Rect, b: Rect) = minOf(high(a), high(b)) > maxOf(low(a), low(b))

    /** Only immediate neighbors sharing a row/column can delimit a gap. A bounded number of
     * linear passes also handles extending an existing rhythm on either side of the selection. */
    private fun neighbor(box: Rect, before: Boolean, inRow: Rect = box): SnapTarget? {
        var found: SnapTarget? = null
        var best = Double.POSITIVE_INFINITY
        for (target in targets) {
            val other = target.bounds
            if (!target.measure || !crosses(other, box) || !crosses(other, inRow)) continue
            val gap = if (before) start(box) - end(other) else start(other) - end(box)
            if (gap < 0.0 || gap > best || gap == best && found != null && target.id >= found.id) continue
            best = gap
            found = target
        }
        return found
    }

    private fun spacing() {
        val left = neighbor(raw, true)
        val right = neighbor(raw, false)
        val length = axis.length(raw)
        if (left != null && right != null && crosses(left.bounds, right.bounds)) {
            val at = end(left.bounds) + (start(right.bounds) - end(left.bounds) - length) / 2
            offer(SnapKind.SPACING, Feature.BETWEEN, Feature.BETWEEN, at, left, right)
        }
        if (left != null) {
            neighbor(left.bounds, true, raw)?.let { prev ->
                val gap = start(left.bounds) - end(prev.bounds)
                val at = end(left.bounds) + gap
                if (gap > 0 && (right == null || at + length <= start(right.bounds)))
                    offer(SnapKind.SPACING, Feature.AFTER, Feature.AFTER, at, prev, left)
            }
        }
        if (right != null) {
            neighbor(right.bounds, false, raw)?.let { next ->
                val gap = start(next.bounds) - end(right.bounds)
                val at = start(right.bounds) - gap - length
                if (gap > 0 && (left == null || at >= end(left.bounds)))
                    offer(SnapKind.SPACING, Feature.BEFORE, Feature.BEFORE, at, right, next)
            }
        }
    }

    fun annotate(
        winner: Candidate?, box: Rect, guides: MutableList<SnapGuide>, distances: MutableList<SnapDistance>,
    ) {
        if (winner != null && winner.kind != SnapKind.SPACING) {
            val at = winner.coordinate
            val target = winner.first?.bounds
            val from = if (target == null) low(box) else minOf(low(box), low(target))
            val to = if (target == null) high(box) else maxOf(high(box), high(target))
            guides += SnapGuide(axis, point(at, from), point(at, to), winner.kind)
        }

        fun gap(left: Rect, right: Rect, equal: Boolean) {
            val from = end(left)
            val to = start(right)
            if (to <= from) return
            val cross = (maxOf(low(left), low(right)) + minOf(high(left), high(right))) / 2
            val a = point(from, cross)
            val b = point(to, cross)
            if (equal) guides += SnapGuide(axis, a, b, SnapKind.SPACING)
            if (options.distances) distances += SnapDistance(axis, a, b, equal)
        }

        if (winner?.kind == SnapKind.SPACING) {
            val a = checkNotNull(winner.first).bounds
            val b = checkNotNull(winner.second).bounds
            when (winner.key.source) {
                Feature.BETWEEN -> { gap(a, box, true); gap(box, b, true) }
                Feature.AFTER -> { gap(a, b, true); gap(b, box, true) }
                Feature.BEFORE -> { gap(box, a, true); gap(a, b, true) }
                else -> error("Invalid spacing feature")
            }
        } else if (options.distances) {
            neighbor(box, true)?.let { gap(it.bounds, box, false) }
            neighbor(box, false)?.let { gap(box, it.bounds, false) }
        }
    }
}
