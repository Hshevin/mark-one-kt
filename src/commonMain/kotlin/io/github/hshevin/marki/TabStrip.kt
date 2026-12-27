package io.github.hshevin.marki

/** One tab in the host's current order. Titles may repeat. The id must stay with its document. */
data class TabItem(val id: String, val title: String, val closable: Boolean = true) {
    init { require(id.isNotBlank()) }
}

/** Logical units. Pitch is the distance between tab origins, including the trailing [gap].
 * [closeInset] separates the close button from both the label and the trailing edge. */
data class TabStripStyle(
    val minPitch: Double = 72.0,
    val maxPitch: Double = 160.0,
    val compactMaxPitch: Double = maxPitch,
    val gap: Double = 0.0,
    val labelInset: Double = 8.0,
    val closeSize: Double = 18.0,
    val closeInset: Double = 4.0,
    val overflowWidth: Double = 32.0,
) {
    init {
        require(minPitch.isFinite() && minPitch > 0)
        require(maxPitch.isFinite() && maxPitch >= minPitch)
        require(compactMaxPitch.isFinite() && compactMaxPitch >= minPitch)
        require(gap >= 0 && gap < minPitch)
        require(labelInset.isFinite() && labelInset >= 0)
        require(closeSize.isFinite() && closeSize > 0)
        require(closeInset.isFinite() && closeInset >= 0)
        require(overflowWidth.isFinite() && overflowWidth > 0)
    }
}

/** [bounds] excludes the gap. [label] leaves room for [close] when present. */
data class TabSlot(val item: TabItem, val selected: Boolean, val bounds: Rect, val label: Rect, val close: Rect?)

sealed interface TabHit {
    data class Body(val id: String) : TabHit
    data class Close(val id: String) : TabHit
    data object Overflow : TabHit
}

/**
 * A read-only layout for one frame, in the coordinate system of [bounds]. Rebuild when the
 * host changes its tabs, selection or available space. The host owns all actions and gestures.
 * With multiple tabs, compact mode reserves a list button and shows only the selected tab.
 * If the selection is missing or even one minimum pitch won't fit, only the list remains.
 */
class TabStrip(
    private val bounds: Rect, tabs: List<TabItem>, selectedId: String?,
    style: TabStripStyle = TabStripStyle(), forceCompact: Boolean = false,
) {
    val compact: Boolean
    /** Zero when there is no visible tab. */
    val pitch: Double
    val visible: List<TabSlot>
    /** Hit area for a host-provided list of all tabs, including the current one. */
    val overflow: Rect?

    init {
        val ids = HashSet<String>(tabs.size)
        var selected: TabItem? = null
        for (item in tabs) {
            require(ids.add(item.id)) { "Duplicate tab id: ${item.id}" }
            if (item.id == selectedId) selected = item
        }
        val usable = tabs.isNotEmpty() && bounds.w > 0 && bounds.h > 0 &&
            bounds.right.isFinite() && bounds.bottom.isFinite()
        val equal = if (usable) bounds.w / tabs.size else 0.0
        compact = usable && (forceCompact || tabs.size > 1 && equal < style.minPitch)
        val needsList = compact && tabs.size > 1
        val listWidth = if (needsList) minOf(bounds.w, style.overflowWidth) else 0.0
        val room = bounds.w - listWidth
        pitch = when {
            !usable -> 0.0
            !compact -> minOf(style.maxPitch, equal)
            needsList && (selected == null || room < style.minPitch) -> 0.0
            else -> minOf(style.compactMaxPitch, room)
        }
        overflow = if (needsList) Rect(bounds.x + pitch, bounds.y, listWidth, bounds.h) else null
        val shown = if (needsList) listOfNotNull(selected) else tabs
        // A lone tab can give up its gap to keep the close button reachable.
        val gap = if (tabs.size == 1) minOf(style.gap, (pitch - style.closeSize).coerceAtLeast(0.0)) else style.gap
        visible = if (pitch <= 0) emptyList() else buildList(shown.size) {
            shown.forEachIndexed { index, item ->
                // Compute both edges from the same origin, even for a fractional pitch.
                val x = bounds.x + index * pitch
                val next = minOf(bounds.right, bounds.x + (index + 1) * pitch)
                val box = Rect(x, bounds.y, (next - x - gap).coerceAtLeast(0.0), bounds.h)
                add(slot(item, item.id == selectedId, box, style))
            }
        }
    }

    /** Close wins over the tab body. Right and bottom edges, gaps and trailing space are excluded. */
    fun hit(at: Pt): TabHit? {
        if (!bounds.covers(at)) return null
        if (overflow?.covers(at) == true) return TabHit.Overflow
        val tab = visible.lastOrNull { it.bounds.covers(at) } ?: return null
        return if (tab.close?.covers(at) == true) TabHit.Close(tab.item.id) else TabHit.Body(tab.item.id)
    }

    private fun Rect.covers(p: Pt) = p.x >= left && p.x < right && p.y >= top && p.y < bottom

    private fun slot(item: TabItem, selected: Boolean, box: Rect, style: TabStripStyle): TabSlot {
        val size = minOf(style.closeSize, box.h, box.w)
        val inset = minOf(style.closeInset, (box.w - size) / 2)
        val close = if (item.closable) Rect(box.right - inset - size, box.centerY - size / 2, size, size) else null
        val end = if (close == null) box.right - style.labelInset else close.left - inset
        val start = minOf(box.left + style.labelInset, end.coerceAtLeast(box.left))
        val label = Rect(start, box.top, (end - start).coerceAtLeast(0.0), box.h)
        return TabSlot(item, selected, box, label, close)
    }
}
