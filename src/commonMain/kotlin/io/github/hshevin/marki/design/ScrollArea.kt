package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*
import kotlin.math.ceil
import kotlin.math.floor

/** The usable rectangle in page coordinates, excluding the scroll bar gutter.
 * [offset] is the logical distance from the beginning of the content. */
class ScrollViewport internal constructor(val bounds: Rect, val offset: Double) {
    val width get() = bounds.w
    val height get() = bounds.h

    /** Variable heights. Rows must be ordered by both top and bottom. The lookup
     * uses only y and h and visits logarithmically many positions. */
    fun rows(count: Int, extra: Int = 0, rowBounds: (Int) -> Rect): IntRange {
        require(count >= 0 && extra >= 0)
        if (count == 0 || width <= 0 || height <= 0) return IntRange.EMPTY
        val y = minOf(offset, maxOf(0.0, rowBounds(count - 1).bottom - height))
        val first = firstRow(count) { rowBounds(it).bottom > y }
        val end = firstRow(count) { rowBounds(it).top >= y + height }
        return maxOf(0, first - extra) until (end + minOf(count - end, extra))
    }

    /** Intersect uniform rows with the viewport. [count] counts rows, not cells.
     * Use extra = 1 for a reader's preceding and following rows. */
    fun rows(count: Int, rowHeight: Double, gap: Double = 0.0, top: Double = 0.0, extra: Int = 0): IntRange {
        require(count >= 0 && rowHeight.isFinite() && rowHeight > 0.0 && gap.isFinite() && gap >= 0.0)
        require(extra >= 0 && top.isFinite() && (rowHeight + gap).isFinite())
        if (count == 0 || width <= 0 || height <= 0) return IntRange.EMPTY
        val stride = rowHeight + gap
        // A shorter data set can arrive while the old offset is still at its end.
        val y = minOf(offset, maxOf(0.0, top + count * stride - gap - height))
        val first = floor((y - top + gap) / stride).toInt().coerceIn(0, count)
        val end = ceil((y - top + height) / stride).toInt().coerceIn(first, count)
        return maxOf(0, first - extra) until (end + minOf(count - end, extra))
    }
}

internal inline fun firstRow(count: Int, past: (Int) -> Boolean): Int {
    var lo = 0
    var hi = count
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (past(mid)) hi = mid else lo = mid + 1
    }
    return lo
}

/** 在页内建立纵向滚动区。按最终可用宽高声明内容，保留子项 ID。每个区域单独持有 ScrollState。只读宿主可转交 UiState.key 和 wheel 并主动重画。 */
fun Ui.scrollArea(
    id: String, name: String, scroll: ScrollState, size: Size = Size.Grow, content: Ui.(ScrollViewport) -> Unit,
) {
    require(name.isNotBlank())
    val key = ids[id]
    val group = Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0)
    val node = Node(key, "ScrollArea", theme, size, group)
    add(node)
    reserve("$key.scroll", "ScrollBar")
    registry.recording?.restrict(RegionPolicy.REDECLARE)
    val plan = ScrollPlan(node, name, scroll)
    reserve(plan.content.id, "ScrollContent")
    group.scroll = plan
    checkNotNull(node.controls).apply {
        this.scroll = plan.scroll
        append(checkNotNull(plan.content.controls))
    }
    node.register = { _, at -> bind(key, at, ScrollInput(state, key, scroll)) }
    registry.deferScroll(scroll) { scene, state ->
        require(scroll !== state.scroll) { "The page already owns this ScrollState" }
        val at = node.bounds
        val width = at.w - minOf(10.0, at.w / 4)
        val view = ScrollViewport(at.copy(w = width), scroll.offset)
        val root = plan.content
        child(root, stable = false).content(view)
        root.measureTree(scene)
        root.reflow(scene, width)
        val height = maxOf(at.h, root.minHeight)
        state.onRollback(scroll.checkpoint())
        scroll.layout(height, at.h)
        root.arrange(Rect(at.x, at.y - scroll.offset, width, height))
    }
}

/** Declare once after the parent's width probes. Nested viewports see
 * the child's final placement from the same layout pass. */
internal class ScrollPlan(
    val node: Node, val name: String, val scroll: ScrollState,
    val barId: String = "${node.id}.scroll",
    val content: Node = Node("${node.id}.content", "ScrollContent", node.theme, Size.Natural,
        Group(Axis.VERTICAL, Align.STRETCH, 0.0, 0.0)),
)

/** Value coordinates and scroll states only. Reveal from the inside out, subtracting
 * each actual movement before deciding what its parent still needs to reveal. */
internal class ScrollPort(
    val scroll: ScrollState, val box: Rect, val outer: ScrollPort? = null, val contentId: String? = null,
    private val offset: Double = scroll.offset,
) {
    val scrollable: Boolean get() = scroll.maximum > 0 || outer?.scrollable == true

    fun side(at: Rect): Int = when {
        at.bottom <= box.top -> -1
        at.top >= box.bottom -> 1
        else -> outer?.side(at.intersection(box) ?: box) ?: 0
    }

    val availableHeight: Double get() = minOf(box.h, outer?.availableHeight ?: box.h)

    fun reveal(top: Double, bottom: Double): Boolean {
        val moved = scroll.reveal(top - box.y + offset, bottom - box.y + offset)
        val delta = scroll.offset - offset
        val parent = outer ?: return moved
        return parent.reveal(maxOf(box.y, top - delta), minOf(box.bottom, bottom - delta)) || moved
    }
}

internal class ScrollInput(
    private val state: UiState, private val id: String, private val scroll: ScrollState,
) : InputTarget {
    override val identity get() = scroll
    override val keyboard get() = true
    override val pageFallback get() = scroll.maximum > 0
    override val scrollable get() = true
    override fun wheel(dx: Double, dy: Double): Boolean {
        if (!scroll.scroll(dy)) return false
        state.input.activate(id)
        return true
    }

    override fun key(event: Key, focus: KeyFocus): Boolean {
        if (event.alt || event.command || event.control || event.shift) return false
        if (!scroll.movePage(event)) return false
        state.input.activate(id)
        state.invalidate()
        return true
    }
}

internal val pageKeys = setOf("pageUp", "pageDown", "home", "end", "up", "down")

internal fun ScrollState.movePage(event: Key): Boolean = when (event.name) {
    "pageUp" -> scroll(-viewport * 0.85)
    "pageDown" -> scroll(viewport * 0.85)
    "home" -> scrollTo(0.0)
    "end" -> scrollTo(maximum)
    "up" -> scroll(-36.0)
    "down" -> scroll(36.0)
    else -> false
}
