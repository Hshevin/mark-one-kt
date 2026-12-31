package io.github.hshevin.marki.design

import io.github.hshevin.marki.*

data class DocumentTab(val id: String, val title: String, val closable: Boolean = true) {
    init { require(id.isNotBlank() && title.isNotBlank()) }
}

enum class CloseVisibility { ALWAYS, SELECTED_OR_HOVERED }

/** Local close target, supplied to the painter only while its glyph is visible. */
class DocumentTabClose internal constructor(val bounds: Rect, val state: ControlState)

/** Pitch includes the trailing gap. The caption reservation is never part of a drop target. */
data class DocumentTabStyle(
    val minPitch: Double = 96.0, val maxPitch: Double = 200.0, val compactPitch: Double = 320.0,
    val gap: Double = 4.0, val closeWidth: Double = 28.0, val overflowWidth: Double = 36.0,
    val closeVisibility: CloseVisibility = CloseVisibility.ALWAYS,
) {
    init {
        require(minPitch > 0 && minPitch <= maxPitch && maxPitch.isFinite())
        require(compactPitch >= minPitch && compactPitch.isFinite() && gap >= 0 && gap < minPitch)
        require(closeWidth.isFinite() && closeWidth > 0 && overflowWidth.isFinite() && overflowWidth > 0)
    }
}

/** Snapshot shared by the declaration and the native caption hit test. */
class DocumentTabs(
    tabs: List<DocumentTab>, val selected: String?, val style: DocumentTabStyle = DocumentTabStyle(),
    val reserved: Double = 0.0, val forceCompact: Boolean = false, val insertion: Int? = null,
) {
    val items = tabs.toList()
    private val current = items.indexOfFirst { it.id == selected }
    init {
        require(insertion == null || insertion in 0..items.size)
        require(reserved.isFinite() && reserved >= 0)
        require(items.map { it.id }.toSet().size == items.size) { "Duplicate document ID" }
    }

    fun bounds(area: Rect): DocumentTabBounds {
        val width = (area.w - reserved).coerceAtLeast(0.0)
        val strip = area.copy(w = width)
        if (items.isEmpty() || width <= 0 || area.h <= 0 || !area.right.isFinite() || !area.bottom.isFinite())
            return DocumentTabBounds(strip, emptyList(), null, false, items.size, 0.0)
        val compact = forceCompact || items.size > 1 && width / items.size < style.minPitch
        val menu = compact && items.size > 1
        val more = if (menu) minOf(width, style.overflowWidth) else 0.0
        val pitch = when {
            menu && (current < 0 || width - more < style.minPitch) -> 0.0
            compact -> minOf(width - more, style.compactPitch)
            else -> minOf(width / items.size, style.maxPitch)
        }
        val gap = if (items.size == 1) minOf(style.gap, (pitch - style.closeWidth).coerceAtLeast(0.0)) else style.gap
        val visible = if (pitch <= 0) emptyList() else List(if (menu) 1 else items.size) { slot ->
            val index = if (menu) current else slot
            val tab = items[index]
            val left = area.x + slot * pitch
            val end = minOf(strip.right, area.x + (slot + 1) * pitch)
            val box = area.copy(x = left, w = (end - left - gap).coerceAtLeast(0.0))
            val close = if (tab.closable) minOf(style.closeWidth, box.w) else 0.0
            DocumentTabSlot(tab.id, index, box, if (close > 0) box.copy(x = box.right - close, w = close) else null)
        }
        return DocumentTabBounds(strip, visible, if (menu) area.copy(x = area.x + pitch, w = more) else null,
            compact, items.size, pitch)
    }
}

class DocumentTabSlot internal constructor(val id: String, val index: Int, val bounds: Rect, val close: Rect?)

class DocumentTabBounds internal constructor(
    private val strip: Rect, val visible: List<DocumentTabSlot>, val overflow: Rect?, val compact: Boolean,
    private val count: Int, private val pitch: Double,
) {
    fun tabAt(point: Pt) = visible.lastOrNull { strip.covers(point) && it.bounds.covers(point) }
    fun draggable(point: Pt) = strip.covers(point) && overflow?.covers(point) != true && tabAt(point) == null

    /** Index in the full list before inserting a document from another window. */
    fun insertionAt(point: Pt): Int? {
        if (!strip.covers(point)) return null
        for (slot in visible) {
            if (point.x < slot.bounds.left + pitch / 2) return slot.index
        }
        val current = visible.singleOrNull()
        return if (current != null && overflow != null && point.x < overflow.left) current.index + 1 else count
    }

    internal fun insertionLine(index: Int): Rect? {
        if (strip.w <= 0 || strip.h <= 0) return null
        val previous = visible.lastOrNull { it.index < index }
        val center = when {
            overflow != null && index == count && previous?.index != count - 1 -> overflow.right
            previous == null -> strip.left
            else -> (previous.bounds.right + previous.bounds.left + pitch) / 2
        }
        val width = minOf(2.0, strip.w)
        val x = (center - width / 2).coerceIn(strip.left, maxOf(strip.left, strip.right - width))
        return strip.copy(x = x, w = width)
    }

    private fun Rect.covers(p: Pt) = p.x >= left && p.x < right && p.y >= top && p.y < bottom
}

/** Surface coordinates during a drag or at release. A null target outside the row lets the host offer a new window. */
data class DocumentDrop(val id: String, val target: String?, val point: Pt, val outside: Boolean)
