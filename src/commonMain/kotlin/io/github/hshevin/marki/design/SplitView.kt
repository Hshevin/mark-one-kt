package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** Axis is the direction of motion. Ratios exclude the gutter, even when the panes collapse. */
data class SplitLayout(
    val axis: Axis = Axis.HORIZONTAL, val divider: Double = 6.0,
    val minFirst: Double = 0.0, val minSecond: Double = 0.0, val reset: Double = .5,
    val maxFirst: Double = Double.POSITIVE_INFINITY,
) {
    init {
        require(divider.isFinite() && divider > 0 && reset in 0.0..1.0)
        require(minFirst >= 0 && maxFirst >= minFirst && minSecond >= 0 && (minFirst + minSecond).isFinite())
    }

    fun bounds(area: Rect, ratio: Double): SplitBounds {
        require(ratio in 0.0..1.0)
        val length = axis.length(area).coerceAtLeast(0.0)
        val gap = minOf(length, divider)
        val room = length - gap
        val total = minFirst + minSecond
        val locked = room <= total
        val low = if (!locked) minFirst / room else if (total > 0) minFirst / total else .5
        val high = if (locked) low else maxOf(low, minOf(maxFirst / room, 1 - minSecond / room))
        val value = ratio.coerceIn(low, high)
        val first = room * value
        return SplitBounds(axis.slice(area, 0.0, first), axis.slice(area, first, gap),
            axis.slice(area, first + gap, room - first), value, low, high)
    }
}

class SplitBounds internal constructor(
    val first: Rect, val divider: Rect, val second: Rect, val ratio: Double,
    internal val low: Double, internal val high: Double,
)

/** 两栏共用扣除分隔条后的空间。拖动调用 onPreview，取消时传回原比例，松开、双击复位和键盘调节调用 onCommit。 */
fun Ui.splitView(
    id: String, name: String, ratio: Double, layout: SplitLayout = SplitLayout(),
    subject: String? = null, size: Size = Size.Grow,
    onPreview: (Double) -> Unit, onCommit: (Double) -> Unit,
    first: Ui.() -> Unit, second: Ui.() -> Unit,
) {
    require(name.isNotBlank() && ratio in 0.0..1.0)
    val root = Node(ids[id], "SplitView", theme, size, Group(splitPolicy(layout, ratio)), draw = { node, at, _ ->
        ink {
            val boxes = layout.bounds(at, ratio)
            if (boxes.low == boxes.high) fill(boxes.divider, node.theme.palette.divider)
        }
    })
    root.layer = GroupLayer(MotionPose.Identity)
    add(root)
    child(root).idScope(id) {
        pane("first", first)
        pane("second", second)
        val axis = layout.axis
        val key = ids["divider"]
        val identity = "${axis.name}:${subject?.length}:$subject"
        val grip = Node(key, "Divider", theme, Size.Natural, draw = { node, box, _ ->
            val palette = node.theme.palette
            val adjustable = box.h > 0 && box.w > 0
            val status = control(key, adjustable, false, Role.SPLITTER, identity)
            ink {
                val color = when {
                    status.focused -> palette.focus
                    status.hovered || status.pressed -> palette.accent
                    else -> palette.divider
                }
                fill(box, color)
                if (adjustable && !status.hovered && !status.focused) {
                    val length = minOf(axis.other.length(box), node.theme.sizes.control)
                    val width = minOf(axis.length(box), node.theme.shape.focus)
                    val track = axis.slice(box, (axis.length(box) - width) / 2, width)
                    val handle = axis.other.slice(track, (axis.other.length(box) - length) / 2, length)
                    rounded(handle, palette.outline, width / 2)
                }
            }
        })
        grip.controls = ControlEntry(key, Role.SPLITTER, identity)
        grip.register = { _, _ ->
            val bounds = layout.bounds(root.bounds, ratio)
            if (bounds.low < bounds.high) {
                val owner = state
                registerDivider(identity, key, name, layout, bounds, ratio,
                    { onPreview(it); owner.invalidate() }, { onCommit(it); owner.invalidate() })
            }
        }
        add(grip)
    }
}

// Each pane clips independently, including when a child's minimum exceeds the allocation.
private fun Ui.pane(id: String, body: Ui.() -> Unit) {
    layout(id, LayoutPolicy { scope ->
        LayoutResult(scope.measure(0, scope.width), 0.0) { place(0, 0.0, 0.0, height) }
    }) { idScope(id) { column("content", content = body) } }
}

private fun splitPolicy(split: SplitLayout, ratio: Double) = LayoutPolicy { scope ->
    val columns = split.axis == Axis.HORIZONTAL
    val initial = split.bounds(Rect(0.0, 0.0, scope.width, 0.0), ratio)
    val a = scope.measure(0, initial.first.w)
    val b = scope.measure(1, initial.second.w)
    scope.measure(2, initial.divider.w)
    LayoutResult(if (columns) maxOf(a, b) else a + b + split.divider, 0.0) {
        val boxes = split.bounds(Rect(0.0, 0.0, width, height), ratio)
        fun put(index: Int, box: Rect) = place(index, box.x, box.y, box.h)
        put(0, boxes.first)
        put(1, boxes.second)
        // A locked separator has no action and must not claim a keyboard stop.
        if (boxes.low < boxes.high) put(2, boxes.divider)
        else place(2, boxes.divider.x, boxes.divider.y, 0.0)
    }
}

private fun ControlRegistration.registerDivider(
    subject: String, id: String, name: String, layout: SplitLayout, boxes: SplitBounds, original: Double,
    update: (Double) -> Unit, commit: (Double) -> Unit,
) {
    val axis = layout.axis
    val room = axis.length(boxes.first) + axis.length(boxes.second)
    var value = boxes.ratio
    var changed = false
    var start: Double? = null
    fun clamp(next: Double) = next.coerceIn(boxes.low, boxes.high)
    if (describing) {
        val range = ControlRange(boxes.low, boxes.high, value, minOf(.05, boxes.high - boxes.low), axis.other)
        splitter(id, name, boxes.divider, subject, range, { value }) {
            value = it
            commit(it)
        }
    }
    preview(id, name, boxes.divider, subject, cancel = { if (changed) update(original) },
        finish = { if (changed) commit(value) }, resizeAxis = axis, reset = { commit(clamp(layout.reset)) }) {
        val coordinate = axis.coordinate(it)
        val origin = start
        if (origin == null) start = coordinate
        else if (coordinate.isFinite()) {
            val next = clamp(boxes.ratio + (coordinate - origin) / room)
            if (value != next) {
                changed = true
                value = next
                update(next)
            }
        }
    }
}
