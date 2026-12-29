package io.github.hshevin.marki.design

import io.github.hshevin.marki.Rect

/** Natural and minimum widths in logical units before a parent distributes its space. */
data class LayoutWidth(val preferred: Double, val minimum: Double = preferred) {
    init { require(preferred.isFinite() && minimum in 0.0..preferred) }
}

/**
 * Read-only access to direct children during one layout callback. The order is declaration
 * order. The framework retains neither the measurement canvas nor a parent through this scope.
 */
open class LayoutChildren internal constructor(private var entries: List<Node>?) {
    private val nodes get() = checkNotNull(entries) { "Layout callback has ended" }
    val count get() = nodes.size
    val indices get() = nodes.indices
    fun size(index: Int) = nodes[index].size
    fun preferredWidth(index: Int) = nodes[index].preferred
    fun minimumWidth(index: Int) = nodes[index].minimum
    internal fun breaksAfter(index: Int) = nodes[index].wrapsAfter
    internal fun node(index: Int) = nodes[index]
    internal fun finish() { entries = null }
}

/** Measure every child exactly once at its allocated width. This pass can run again when
 * a scrollbar changes the available width. Measure and placement must be free of side effects. */
class LayoutMeasure internal constructor(
    children: List<Node>, val width: Double, private var flow: ((Node, Double) -> Unit)?,
) : LayoutChildren(children) {
    private val measured = BooleanArray(count)
    private var measuring = false

    fun measure(index: Int, width: Double): Double {
        val child = node(index)
        require(width.isFinite() && width >= 0 && width <= this.width + 1e-7) {
            "Child $index width $width outside 0..${this.width}"
        }
        require(!measured[index]) { "Child $index already measured" }
        check(!measuring) { "Cannot reenter a parent measurement from a child" }
        measuring = true
        try { checkNotNull(flow)(child, minOf(width, this.width)) } finally { measuring = false }
        measured[index] = true
        return child.height
    }

    fun minimumHeight(index: Int): Double {
        val child = node(index)
        check(measured[index]) { "Measure child $index before reading its height" }
        return child.minHeight
    }

    internal fun run(policy: LayoutPolicy): LayoutResult = try {
        policy.measure(this).also {
            require(measured.all { it }) { "Missing measurement for child ${measured.indexOf(false)}" }
        }
    } finally {
        flow = null
        finish()
    }
}

/** Place children relative to the final parent rectangle. Widths are already resolved.
 * The parent can assign more or less height than the measured preference. */
class LayoutPlacement internal constructor(
    children: List<Node>, private val box: Rect,
) : LayoutChildren(children) {
    val width get() = box.w
    val height get() = box.h
    private val placed = BooleanArray(count)
    private var placing = false
    fun childWidth(index: Int) = node(index).width
    fun childHeight(index: Int) = node(index).height
    fun minimumHeight(index: Int) = node(index).minHeight

    fun place(index: Int, x: Double, y: Double, height: Double = childHeight(index)) {
        val child = node(index)
        require(!placed[index]) { "Child $index already placed" }
        val at = Rect(box.x + x, box.y + y, child.width, height)
        require(at.x.isFinite() && at.y.isFinite() && at.right.isFinite() && at.bottom.isFinite() && height >= 0) {
            "Invalid placement for child $index"
        }
        check(!placing) { "Cannot reenter parent placement from a child" }
        placing = true
        try { child.arrange(at) } finally { placing = false }
        placed[index] = true
    }

    internal fun run(result: LayoutResult) {
        try {
            result.position(this)
            require(placed.all { it }) { "Missing placement for child ${placed.indexOf(false)}" }
        } finally { finish() }
    }
}

/** The placement lambda may be reused with a new outer height. Capture only geometry. */
class LayoutResult(
    val height: Double, val minimumHeight: Double = height,
    internal val position: LayoutPlacement.() -> Unit,
) {
    init { require(height.isFinite() && minimumHeight in 0.0..height) }
}

/** A stateless container policy. Intrinsic sizing defaults to the widest child. */
fun interface LayoutPolicy {
    fun intrinsic(children: LayoutChildren): LayoutWidth = with(children) {
        LayoutWidth(indices.maxOfOrNull(::preferredWidth) ?: 0.0, indices.maxOfOrNull(::minimumWidth) ?: 0.0)
    }
    fun measure(scope: LayoutMeasure): LayoutResult
}

/** 按自定义策略测量并放置真实子控件。坐标相对容器，内容、命中和读屏范围一起裁剪。 */
fun Ui.layout(
    id: String, policy: LayoutPolicy, size: Size = Size.Natural, content: Ui.() -> Unit,
) {
    val node = Node(ids[id], "Layout", theme, size, Group(policy))
    node.layer = GroupLayer(MotionPose.Identity)
    add(node)
    child(node).content()
}
