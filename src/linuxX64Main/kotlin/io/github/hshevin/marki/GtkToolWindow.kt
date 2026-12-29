@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*

/**
 * Borrow a realized GtkWindow* or its top-level GdkWindow* on the GTK thread.
 * Coordinates are logical units. On Wayland call beginResize inside button-press-event
 * and read size from the subsequent configure/size-allocate callback. This overload leaves
 * the input region to the host and provides resizing only.
 */
fun gtkToolWindow(window: COpaquePointer): ToolWindow? =
    marki_gtk_tool_bind(window)?.let { ToolWindow(GtkToolPeer(it)) }

/**
 * Also lend control of the native input region. Pass null for GTK's normal full window,
 * or a valid non-empty cairo_region_t* describing the interactive shape in GDK units.
 * MarkI copies it during this call. Keep the region under one owner's control until close.
 */
fun gtkToolWindow(window: COpaquePointer, normalInputRegion: COpaquePointer?): ToolWindow? =
    marki_gtk_tool_bind(window)?.let {
        marki_gtk_tool_input(it, normalInputRegion)
        ToolWindow(GtkToolPeer(it))
    }

private class GtkToolPeer(private val window: COpaquePointer) : ToolPeer {
    override val live get() = marki_gtk_tool_live(window) != 0
    override val resizeMode get() = when (marki_gtk_tool_mode(window)) {
        1 -> ResizeMode.HOST
        2 -> ResizeMode.SYSTEM
        else -> ResizeMode.UNAVAILABLE
    }

    private fun frame(origin: Boolean): Rect? = memScoped {
        val out = alloc<KitDesktopFrame>()
        if (marki_gtk_tool_frame(window, out.ptr, if (origin) 1 else 0) == 0) null
        else Rect(out.x, out.y, out.width, out.height)
    }
    override val bounds get() = frame(true)
    override val size get() = frame(false)?.let { Pt(it.w, it.h) }

    override fun place(frame: Rect): Boolean {
        val r = frame.integerToolFrame() ?: return false
        return marki_gtk_tool_place(window, r.x.toInt(), r.y.toInt(), r.w.toInt(), r.h.toInt()) != 0
    }

    override fun requestResize(edge: ResizeEdge, button: Int, timestamp: UInt): Boolean =
        marki_gtk_tool_request(window, edge.dx, edge.dy, button, timestamp) != 0

    override val mousePassthrough get() = when (marki_gtk_tool_passthrough(window)) {
        0 -> false
        1 -> true
        else -> null
    }

    override fun applyMousePassthrough(enabled: Boolean) =
        marki_gtk_tool_set_passthrough(window, if (enabled) 1 else 0)

    override fun close() = marki_gtk_tool_release(window)
}
