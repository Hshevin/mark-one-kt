@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Pt
import com.rheniumnote.kit.system.*

/**
 * An accessible GtkDrawingArea for a host that supplies its own drawing, events and native editors.
 * Mount [widget] once, call [show] after drawing the exposed panel and [close] before removal.
 */
class GtkAccess(private val requestFrame: () -> Unit, private val acceptsInput: () -> Boolean) : AccessibilitySource {
    val widget = checkNotNull(kit_gtk_area_create())
    private val link = AccessLink(this)
    private var panel: Controls? = null
    private var last = Semantics.EMPTY
    private var origin = Pt.ZERO
    private var queried = false
    private var closed = false

    init { kit_gtk_area_bind(widget, link.owner, link.callback) }

    override fun enableSemantics() {
        if (closed || queried) return
        queried = true
        panel?.enableSemantics()
    }

    override val semantics get() = last.translated(origin)
    override fun perform(serial: Long, act: Act, text: String?) =
        !closed && acceptsInput() && panel?.perform(serial, act, text) == true

    fun invalidate() { panel?.invalidateSemantics() }

    fun show(controls: Controls?, offset: Pt = Pt.ZERO) {
        if (closed) return
        if (panel !== controls) {
            // Serial numbers belong to a single Controls instance. Retire the old subtree even
            // when two successive panels happen to have the same revision or serial numbers.
            panel?.requestFrame = null
            if (last.nodes.isNotEmpty()) kit_gtk_area_update(widget, null, 0, 0L)
            last = Semantics.EMPTY
            panel = controls
            controls?.requestFrame = requestFrame
            if (queried) controls?.enableSemantics()
        }
        if (!queried || controls == null) return
        val next = controls.semantics
        if (last === next && offset == origin) return
        last = next
        origin = offset
        semantics.withNativeNodes { nodes, count, focus -> kit_gtk_area_update(widget, nodes, count, focus) }
    }

    fun close() {
        if (closed) return
        closed = true
        panel?.requestFrame = null
        panel = null
        last = Semantics.EMPTY
        kit_gtk_area_release(widget)
        link.close()
    }
}
