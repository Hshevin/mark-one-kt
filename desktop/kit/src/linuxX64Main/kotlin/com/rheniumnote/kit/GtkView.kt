@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Pt
import com.rheniumnote.core.geometry.Rect
import com.rheniumnote.kit.system.*
import kotlinx.cinterop.*

private fun COpaquePointer?.view() = checkNotNull(this).asStableRef<GtkView>().get()

/**
 * A GTK 3 view for an existing application. Mount [widget] in its container. Forward key releases
 * even during [composing], but leave key presses to the IME until composition ends.
 * The Cairo context is borrowed only for the duration of [draw].
 * Call [close] before removing the widget. No GtkApplication or main loop is created here.
 */
class GtkView(
    content: SurfaceContent,
    private val requestFrame: () -> Unit,
    private val draw: (context: COpaquePointer, width: Double, height: Double, density: Double, dark: Boolean) -> Unit,
    private val intercept: (Pointer, Pt, Double, Double) -> Boolean = { _, _, _, _ -> false },
) {
    /** An overlay can consume the event before it reaches the underlying surface. */
    enum class Pointer { PRESS, MOVE, RELEASE, WHEEL, CANCEL }

    private var closing = false
    private val ref = StableRef.create(this)
    private var handle: COpaquePointer? = kit_gtk_create(ref.asCPointer(),
        staticCFunction { owner, cr, width, height, density, dark ->
            owner.view().draw(checkNotNull(cr), width, height, density, dark != 0)
        },
        staticCFunction { owner, kind, x, y, dx, dy, flags ->
            owner.view().pointer(kind, Pt(x, y), dx, dy, flags)
        },
        staticCFunction { owner, token, text ->
            owner.view().surface.changed(token, checkNotNull(text).toKString())
        },
    )

    val widget get() = checkNotNull(kit_gtk_widget(checkNotNull(handle)))
    val composing get() = handle?.let { kit_gtk_composing(it) != 0 } == true

    val surface = Surface(object : SurfacePeer {
        override fun redraw() = requestFrame()

        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            if (kit_edit(handle, token, field.label, field.text, if (field.multiline) 1 else 0) == 0) return false
            place(box, style)
            return true
        }

        override fun place(box: Rect, style: FieldStyle) = kit_gtk_place(handle, box.x, box.y, box.w, box.h,
            style.background.toArgb(), style.foreground.toArgb(), if (style.selectAll) 1 else 0)

        override fun showEditor(visible: Boolean) = kit_gtk_show_editor(handle, if (visible) 1 else 0)

        override fun endEdit(): String? {
            val text = kit_end_edit(handle) ?: return null
            return try { text.toKString() } finally { kit_dispose(text) }
        }

        override fun copy(text: String) = kit_copy(handle, text) != 0
    }, content)

    private fun pointer(kind: Int, at: Pt, dx: Double, dy: Double, flags: Int) {
        val action = when (kind) {
            KIT_PRESS -> Pointer.PRESS
            KIT_MOVE -> Pointer.MOVE
            KIT_RELEASE -> Pointer.RELEASE
            KIT_GTK_WHEEL -> Pointer.WHEEL
            KIT_CANCEL -> Pointer.CANCEL
            else -> return
        }
        if (surface.closed || intercept(action, at, dx, dy)) return
        val middle = flags and KIT_GTK_MIDDLE != 0
        when (action) {
            Pointer.PRESS -> surface.press(at, if (flags and KIT_GTK_DOUBLE != 0) 2 else 1,
                flags and KIT_SHIFT != 0, middle)
            Pointer.MOVE -> surface.move(at)
            Pointer.RELEASE -> surface.release(at, middle)
            Pointer.WHEEL -> surface.wheel(at, dx, dy, flags and KIT_CTRL != 0)
            Pointer.CANCEL -> surface.cancelPointer()
        }
    }

    fun queueDraw() { handle?.let { kit_invalidate(it) } }

    /** Restore the responder after selecting this page without restarting its editor. */
    fun resume() {
        if (surface.editing == null) handle?.let { kit_gtk_focus_canvas(it) } else surface.resume()
    }

    fun close() {
        if (closing) return
        val view = handle ?: return
        closing = true
        try {
            surface.close()
        } finally {
            handle = null
            kit_destroy(view)
            ref.dispose()
        }
    }
}
