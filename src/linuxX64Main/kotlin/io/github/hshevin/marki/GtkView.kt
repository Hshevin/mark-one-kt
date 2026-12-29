@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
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

    /** Optional region-aware scheduler. Forward the logical area to [queueDraw] when ready.
     * The original requestFrame callback continues to own full redraws. */
    var requestArea: ((Rect) -> Unit)? = null

    private var closing = false
    private val ref = StableRef.create(this)
    private var handle: COpaquePointer? = marki_gtk_create(ref.asCPointer(),
        staticCFunction { owner, cr, width, height, density, dark ->
            val view = owner.view()
            view.surface.frameRecovery.guard {
                val drawing = checkNotNull(cr)
                view.surface.exposingNative(drawing) {
                    view.draw(drawing, width, height, density, dark != 0)
                }
            }
            Unit
        },
        staticCFunction { owner, kind, x, y, dx, dy, flags ->
            owner.view().pointer(kind, Pt(x, y), dx, dy, flags)
        },
        staticCFunction { owner, token, text ->
            owner.view().surface.changed(token, checkNotNull(text).toKString())
        },
    )

    val widget get() = checkNotNull(marki_gtk_widget(checkNotNull(handle)))
    val composing get() = handle?.let { marki_composing(it) != 0 } == true

    private val peer = object : SystemSurface() {
        override val handle get() = checkNotNull(this@GtkView.handle)
        override fun redraw() = requestFrame()
        override fun redrawArea(area: Rect) = requestArea?.invoke(area) ?: requestFrame()
        override fun showEditor(visible: Boolean) = marki_gtk_show_editor(handle, if (visible) 1 else 0)
    }
    val surface = Surface(peer, content).also(peer::connect)

    init {
        surface.refreshForInput = { if (!closing) handle?.let { marki_gtk_refresh_input(it) } }
        marki_context_bind(handle, staticCFunction { owner, x, y ->
            if (owner.view().surface.context(Pt(x, y))) 1 else 0
        })
    }

    private fun pointer(kind: Int, at: Pt, dx: Double, dy: Double, flags: Int) {
        val action = when (kind) {
            MARKI_PRESS -> Pointer.PRESS
            MARKI_MOVE, MARKI_LEAVE -> Pointer.MOVE
            MARKI_CURSOR -> return surface.cursor.refresh(at)
            MARKI_RELEASE -> Pointer.RELEASE
            MARKI_WHEEL -> Pointer.WHEEL
            MARKI_CANCEL -> Pointer.CANCEL
            else -> return
        }
        if (surface.closed) return
        if (intercept(action, at, dx, dy)) {
            if (!surface.pressed) surface.cursor.refresh(null)
            return
        }
        surface.nativePointer(kind, at, dx, dy, flags)
    }

    fun queueDraw() { handle?.let { marki_invalidate(it) } }
    fun queueDrawArea(area: Rect) { handle?.let { marki_invalidate_area(it, area.x, area.y, area.w, area.h) } }

    /** Restore the responder after selecting this page without restarting its editor. */
    fun resume() {
        if (surface.editing == null) handle?.let { marki_gtk_focus_canvas(it) } else surface.resume()
    }

    fun close() {
        if (closing) return
        val view = handle ?: return
        closing = true
        try {
            surface.close()
        } finally {
            handle = null
            requestArea = null
            marki_destroy(view)
            ref.dispose()
        }
    }
}
