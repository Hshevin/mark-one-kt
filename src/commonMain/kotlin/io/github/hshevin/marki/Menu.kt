package io.github.hshevin.marki

import io.github.hshevin.marki.spi.FrameworkApi
import io.github.hshevin.marki.spi.MenuLayer

class MenuEntry(
    val id: String, label: String, val checked: Boolean = false, val enabled: Boolean = true,
    detail: String = "", val danger: Boolean = false, val swatch: Rgba? = null, val choose: () -> Unit,
) {
    private val originalLabel = label
    private val originalDetail = detail
    private var liveLabel: (() -> String)? = null
    private var liveDetail: (() -> String)? = null
    val label get() = liveLabel?.invoke() ?: originalLabel
    val detail get() = liveDetail?.invoke() ?: originalDetail

    /** Resolve localized names even while this entry belongs to an open menu. */
    fun withLabel(name: () -> String) = apply { liveLabel = name }
    fun withDetail(name: () -> String) = apply { liveDetail = name }

    internal var narrowLabel: (() -> Pair<String, String>)? = null
        private set

    /** A two-line visual alternative for narrow menus. Accessibility keeps the full label. */
    @FrameworkApi
    fun withNarrowLabel(lines: () -> Pair<String, String>) = apply { narrowLabel = lines }

    /** Keep the original seven positional arguments, including an action inside the parentheses. */
    constructor(id: String, label: String, checked: Boolean, enabled: Boolean, detail: String,
                danger: Boolean, choose: () -> Unit) : this(id, label, checked, enabled, detail, danger, null, choose)
}

internal class MenuSession(
    private val entries: List<MenuEntry>, private val onChoose: ((MenuEntry) -> Unit)? = null,
) : MenuLayer {
    private val scroll = ScrollState()
    private val subject = "menu-${++serial}"
    private var cursor = -1
    private var closed = false
    private val closeFocused get() = cursor == entries.size
    private val rowFocused get() = cursor in entries.indices && (scroll.maximum == 0.0 ||
        cursor * ROW < scroll.offset + scroll.viewport && (cursor + 1) * ROW - 1 > scroll.offset)

    override fun scroll(by: Double) = !closed && scroll.scroll(by)

    private fun close(dismiss: () -> Unit, invalidate: () -> Unit, entry: MenuEntry? = null) {
        if (closed || entry?.enabled == false) return
        closed = true
        try {
            if (entry != null && onChoose != null) onChoose(entry)
            else {
                dismiss()
                entry?.choose?.invoke()
            }
        } finally { invalidate() }
    }

    private fun focus(index: Int, invalidate: () -> Unit) {
        if (closed) return
        val changed = cursor != index
        cursor = index
        val moved = !closeFocused && scroll.reveal(index * ROW, (index + 1) * ROW)
        if (moved || changed) invalidate()
    }

    override fun key(event: Key, dismiss: () -> Unit, invalidate: () -> Unit): Boolean {
        if (closed) return false
        val key = event.name
        when {
            key == "escape" -> close(dismiss, invalidate)
            event.command -> return false
            key == "pageUp" || key == "pageDown" -> {
                if (scroll(if (key == "pageUp") -scroll.viewport else scroll.viewport)) invalidate()
            }
            key == "enter" || key == "space" -> {
                if (closeFocused) close(dismiss, invalidate)
                else if (rowFocused) close(dismiss, invalidate, entries[cursor])
            }
            key == "up" || key == "down" || key == "home" || key == "end" || key == "tab" -> {
                val back = key == "up" || key == "end" || key == "tab" && event.shift
                val step = if (back) -1 else 1
                var i = when {
                    key == "home" || key == "end" || cursor !in entries.indices -> if (back) entries.lastIndex else 0
                    else -> cursor + step
                }
                repeat(entries.size) {
                    i = i.mod(entries.size)
                    if (entries[i].enabled) {
                        focus(i, invalidate)
                        return true
                    }
                    i += step
                }
            }
        }
        return true
    }

    /** The popup box in the same coordinates as [anchor] and [bounds], without laying out the
     * scroll state or registering controls. A closed menu or empty host has no area. */
    override fun frame(anchor: Rect, bounds: Rect): Rect {
        if (closed || bounds.w <= 0 || bounds.h <= 0) return Rect(bounds.x, bounds.y, 0.0, 0.0)
        val width = minOf(252.0, (bounds.w - 16).coerceAtLeast(bounds.w / 2))
        val viewport = minOf(entries.size * ROW, (bounds.h - 72).coerceIn(0.0, 396.0))
        val height = minOf(viewport + ROW_INSETS, bounds.h)
        val left = bounds.x + minOf(8.0, (bounds.w - width) / 2)
        val top = bounds.y + minOf(8.0, (bounds.h - height) / 2)
        val x = anchor.x.coerceIn(left, maxOf(left, bounds.right - width - 8))
        val below = anchor.bottom + height + 12 <= bounds.bottom || anchor.centerY < bounds.centerY
        val y = (if (below) anchor.bottom + 4 else anchor.top - height - 4)
            .coerceIn(top, maxOf(top, bounds.bottom - height - 8))
        return Rect(x, y, width, height)
    }

    override fun paint(
        scene: Scene, id: String, title: String, anchor: Rect, bounds: Rect,
        dismiss: () -> Unit, invalidate: () -> Unit,
    ) {
        if (closed) return
        scene.modal()
        val box = frame(anchor, bounds)
        val width = box.w
        val height = box.h
        if (width <= 0 || height <= 0) return
        val viewport = (height - ROW_INSETS).coerceAtLeast(0.0)
        val resized = scroll.viewport != viewport
        scroll.layout(entries.size * ROW, viewport)
        if (resized && cursor in entries.indices) scroll.reveal(cursor * ROW, (cursor + 1) * ROW)
        scene.scope(subject) {
            scene.shield("$id-shade", bounds) { close(dismiss, invalidate) }
            scene.shield("$id-box", box)
            if (scene.describing) {
                scene.describe(ControlInfo(id, box, title, Role.MENU, count = entries.size, focused = !closeFocused && !rowFocused,
                    acts = setOf(Act.DISMISS))) { act, _ ->
                    if (act != Act.DISMISS || closed) false else {
                        close(dismiss, invalidate)
                        true
                    }
                }
            }
            scene.inside(box) {
                val closeAt = Rect(width - 39, 4.0, 30.0, 29.0)
                if (!scene.layoutOnly || scene.paintTrace != null) {
                    val local = Rect(0.0, 0.0, width, height)
                    scene.rounded(local, scene.colors.outline, 9.0)
                    scene.rounded(local.outset(-1.0), scene.colors.surface, 8.0)
                    scene.label(title, Rect(14.0, 3.0, width - 58, 32.0), strong = true)
                    if (scene.active("$id-close") || closeFocused) scene.rounded(closeAt, scene.colors.hover)
                    scene.label("×", closeAt, center = true)
                    scene.line(9.0, 37.0, width - 18)
                }
                scene.item("$id-close", closeAt, MarkIStrings.closeMenu.text, parent = id, role = Role.BUTTON, focused = closeFocused,
                    onFocus = { focus(entries.size, invalidate) }) { close(dismiss, invalidate) }
                scene.inside(Rect(5.0, 40.0, width - 10, viewport)) {
                    paintRows(scene, id, title, width - 10, dismiss, invalidate)
                }
            }
        }
    }

    private fun paintRows(
        scene: Scene, id: String, title: String, width: Double, dismiss: () -> Unit, invalidate: () -> Unit,
    ) {
        val bar = if (scroll.maximum > 0) minOf(10.0, width / 2) else 0.0
        val rowWidth = width - 7 - bar
        if (rowWidth <= 0) return
        val detail = if (scene.layoutOnly && scene.paintTrace == null) 0.0 else detailWidth(scene, rowWidth)
        scroll.rows(entries.size, ROW, scene.describing, gap = 1.0) { index, y, visible ->
            val entry = entries[index]
            val at = Rect(1.0, y, rowWidth, ROW - 1)
            val hint = entry.detail.ifEmpty { null }
            if (visible) {
                if (!scene.layoutOnly || scene.paintTrace != null) drawEntry(scene, at, entry, cursor == index, detail)
                scene.item(entry.id, at, entry.label, entry.checked, entry.enabled, id, index, entries.size,
                    role = Role.MENU_ITEM, focused = cursor == index, hint = hint,
                    onFocus = if (scene.describing) ({ focus(index, invalidate) }) else null) {
                    close(dismiss, invalidate, entry)
                }
            } else {
                scroll.neighbor(scene, ControlInfo(entry.id, at, entry.label, Role.MENU_ITEM,
                    entry.enabled, entry.checked, parent = id, index = index, count = entries.size,
                    hint = hint), ROW, invalidate)
            }
        }
        if (bar > 0) scroll.bar(scene, "$id-scroll", MarkIStrings.scrollBar(title),
            Rect(width - bar, 0.0, bar, scroll.viewport), id, invalidate)
    }

    /** One column for all rows. Long shortcuts widen it up to two fifths of the row. */
    private fun detailWidth(scene: Scene, width: Double): Double {
        val widest = entries.maxOfOrNull {
            if (it.detail.isEmpty()) 0.0 else scene.canvas.labelWidth(it.detail, 12.0, false) ?: 0.0
        } ?: 0.0
        return maxOf(minOf(58.0, width / 3), minOf(widest + 2, width * .4))
    }

    private fun drawEntry(scene: Scene, at: Rect, entry: MenuEntry, focused: Boolean, column: Double) = with(scene) {
        val highlighted = entry.enabled && (active(entry.id) || focused)
        if (highlighted) rounded(at, colors.hover)
        val ink = when {
            !entry.enabled -> colors.disabled
            entry.danger -> colors.danger
            else -> colors.text
        }
        if (entry.checked) label("✓", Rect(6.0, at.y, 20.0, at.h), color = ink, center = true, strong = true)
        val detail = if (entry.detail.isEmpty()) 0.0 else column
        val swatch = entry.swatch
        val start = if (swatch != null && at.w - detail >= 56.0) {
            val center = Pt(35.0, at.centerY)
            circle(center, 7.0, colors.outline)
            if (swatch.a < 255) circle(center, 6.0, if (highlighted) colors.hover else colors.surface)
            circle(center, 6.0, swatch)
            47.0
        } else 29.0
        val box = Rect(start, at.y, at.w - start - 5 - detail, at.h)
        val narrow = entry.narrowLabel
        val text = entry.label
        if (narrow != null && (canvas.labelWidth(text, 13.0, false) ?: Double.MAX_VALUE) > box.w) {
            val (action, target) = narrow()
            label(action, box.copy(h = at.h / 2), 12.0, ink)
            label(target, box.copy(y = at.centerY, h = at.h / 2), 12.0, ink, strong = true)
        } else label(text, box, color = ink)
        if (detail > 0) label(entry.detail, Rect(at.right - detail, at.y, detail, at.h), 12.0,
            if (entry.enabled) colors.muted else colors.disabled)
    }

    private companion object {
        const val ROW = 33.0
        const val ROW_INSETS = 48.0 // title and space below the last row
        var serial = 0L
    }
}
