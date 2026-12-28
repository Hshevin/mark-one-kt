@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*

/**
 * An accessible GtkDrawingArea for a host that supplies its own drawing, events and native editors.
 * Mount [widget] once, call [show] or [showRegions] after drawing, and [close] before removal.
 */
class GtkAccess(private val requestFrame: () -> Unit, private val acceptsInput: () -> Boolean) : AccessibilitySource {
    val widget = checkNotNull(marki_gtk_area_create())
    private val link = AccessLink(this)
    private var panel: AccessibilitySource? = null
    private var lifetime = AccessLifetime()
    private var current = false
    private var last = Semantics.EMPTY
    private var origin = Pt.ZERO
    private var queried = false
    private var closed = false

    init { marki_gtk_area_bind(widget, link.owner, link.callback) }

    override fun enableSemantics() {
        if (closed || queried) return
        queried = true
        panel?.enableSemantics()
        // Already-enabled regions may have a complete tree and no reason to request a new paint.
        if (!closed && panel is AccessRegions) requestFrame()
    }

    override val semantics get() = last.translated(origin)
    override fun perform(serial: Long, act: Act, text: String?): Boolean {
        val source = panel ?: return false
        val token = lifetime
        if (!current || !acceptsInput()) return false
        // An exclusive panel may have opened and closed while checking input ownership.
        return current && source.performWhileActive(serial, act, text, token)
    }

    /** Block actions until the next publication. The host schedules the repaint. */
    fun invalidate() {
        current = false
        (panel as? Controls)?.invalidateSemantics()
    }

    fun show(controls: Controls?, offset: Pt = Pt.ZERO) = publish(controls, offset)

    /** Each child keeps its own frame callback. Supply offsets in [AccessRegion.origin]. */
    fun showRegions(source: AccessRegions) = publish(source, Pt.ZERO)

    private fun publish(source: AccessibilitySource?, offset: Pt) {
        if (closed) return
        if (panel !== source) {
            // Serial numbers are local to a source. Retire ATK objects before changing owners.
            lifetime.retire()
            val token = AccessLifetime()
            lifetime = token
            current = false
            (panel as? Controls)?.requestFrame = null
            if (last.nodes.isNotEmpty()) marki_gtk_area_update(widget, null, 0, 0L)
            if (!token()) return
            last = Semantics.EMPTY
            panel = source
            (source as? Controls)?.requestFrame = requestFrame
            if (queried) source?.enableSemantics()
        }
        if (!queried || source == null || panel !== source) return
        val token = lifetime
        val next = source.semantics
        if (!token()) return
        current = true
        if (last === next && offset == origin) return
        last = next
        origin = offset
        semantics.withNativeNodes { nodes, count, focus -> marki_gtk_area_update(widget, nodes, count, focus) }
    }

    fun close() {
        if (closed) return
        closed = true
        lifetime.retire()
        current = false
        (panel as? Controls)?.requestFrame = null
        panel = null
        last = Semantics.EMPTY
        marki_gtk_area_release(widget)
        link.close()
    }
}
