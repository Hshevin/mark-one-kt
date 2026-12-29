package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

import kotlin.math.ceil

class ListRow(
    val id: String, val name: String, val enabled: Boolean = true, val hint: String? = null,
    val subject: String? = null, val choose: () -> Unit,
)

class ListView(val scroll: ScrollState = ScrollState()) {
    private var pendingReveal = -1

    /** A paint can consume a reveal requested before the list had a viewport. Roll back both
     * the viewport and that one-shot request if a later sibling aborts the frame. */
    @FrameworkApi fun checkpoint(): () -> Unit {
        val reveal = pendingReveal
        val restore = scroll.checkpoint()
        return {
            restore()
            pendingReveal = reveal
        }
    }

    fun key(event: Key, count: Int, rowHeight: Double, selected: Int, row: (Int) -> ListRow): Boolean {
        if (event.command || event.control || event.alt || event.shift || count <= 0) return false
        require(rowHeight > 0 && rowHeight.isFinite())
        val last = count - 1
        val page = (scroll.viewport / rowHeight).toInt().coerceIn(1, count)
        val step = when (event.name) {
            "home", "down", "pageDown" -> 1
            "end", "up", "pageUp" -> -1
            "enter", "space" -> 0
            else -> return false
        }
        val target = when {
            step == 0 -> selected
            event.name == "home" -> 0
            event.name == "end" -> last
            selected !in 0..last -> if (step > 0) 0 else last
            event.name == "pageUp" -> maxOf(0, selected - page)
            event.name == "pageDown" -> selected + minOf(last - selected, page)
            else -> selected + step
        }
        fun choose(i: Int): Boolean {
            val entry = row(i)
            if (!entry.enabled) return false
            pendingReveal = if (scroll.viewport == 0.0) i else -1
            scroll.layout(count * rowHeight, scroll.viewport)
            scroll.reveal(i * rowHeight, (i + 1) * rowHeight)
            entry.choose()
            return true
        }
        var i = target
        while (i in 0..last) {
            if (choose(i) || step == 0) return true
            i += step
        }
        if ((event.name == "pageUp" || event.name == "pageDown") && selected in 0..last) {
            i = target
            while (i != selected) {
                i -= step
                if (i != selected && choose(i)) break
            }
        }
        return true
    }

    fun paint(
        scene: Scene, id: String, name: String, area: Rect, count: Int, rowHeight: Double, selected: Int,
        row: (Int) -> ListRow, invalidate: () -> Unit, draw: Scene.(Int, Rect) -> Unit,
    ) {
        require(count >= 0 && rowHeight > 0 && rowHeight.isFinite())
        scroll.layout(count * rowHeight, area.h)
        if (pendingReveal >= 0 && scroll.viewport > 0) {
            if (pendingReveal == selected && selected < count) scroll.reveal(selected * rowHeight, (selected + 1) * rowHeight)
            pendingReveal = -1
        }
        scene.inside(area) {
            if (scene.describing) scene.describe(ControlInfo(id, Rect(0.0, 0.0, area.w, area.h), name, Role.LIST, count = count))
            val bar = if (scroll.maximum > 0) minOf(10.0, area.w / 2) else 0.0
            val width = area.w - bar
            scroll.rows(count, rowHeight, scene.describing) { i, y, visible ->
                val entry = row(i)
                val at = Rect(0.0, y, width, rowHeight)
                if (visible) {
                    val onFocus: (() -> Unit)? = if (!scene.describing) null else ({
                        if (scroll.reveal(i * rowHeight, (i + 1) * rowHeight)) invalidate()
                    })
                    scene.item(entry.id, at, entry.name, i == selected, entry.enabled, id, i, count,
                        entry.subject, hint = entry.hint, onFocus = onFocus, action = entry.choose)
                    scene.draw(i, at)
                } else {
                    scroll.neighbor(scene, ControlInfo(entry.id, at, entry.name, Role.ITEM, entry.enabled, i == selected,
                        parent = id, index = i, count = count, hint = entry.hint, subject = entry.subject), rowHeight, invalidate)
                }
            }
            if (bar > 0) scroll.bar(scene, "$id-scroll", MarkIStrings.scrollBar(name), Rect(width, 0.0, bar, area.h), id, invalidate)
        }
    }
}

/** Reuse the live scroll object for pointer capture, including a drag spanning multiple frames. */
@FrameworkApi fun ScrollState.checkpoint(): () -> Unit {
    val position = offset
    val height = viewport
    val content = maximum + height
    return {
        layout(content, height)
        scrollTo(position)
    }
}

internal inline fun ScrollState.rows(
    count: Int, height: Double, describing: Boolean, gap: Double = 0.0, visit: (Int, Double, Boolean) -> Unit,
) {
    if (count == 0 || viewport <= 0) return
    val first = ((offset + gap) / height).toInt().coerceAtMost(count)
    val end = ceil((offset + viewport) / height).toInt().coerceAtMost(count)
    if (describing && first > 0) visit(first - 1, (first - 1) * height - offset, false)
    for (i in first until end) visit(i, i * height - offset, true)
    if (describing && end < count) visit(end, end * height - offset, false)
}

internal fun ScrollState.neighbor(scene: Scene, info: ControlInfo, height: Double, invalidate: () -> Unit) {
    val top = info.index * height
    scene.describe(info.copy(offscreen = true, acts = setOf(Act.REVEAL))) { act, _ ->
        val changed = act == Act.REVEAL && reveal(top, top + height)
        if (changed) invalidate()
        changed
    }
}
