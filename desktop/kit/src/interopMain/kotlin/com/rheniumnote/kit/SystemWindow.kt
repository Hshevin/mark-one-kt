@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Pt
import com.rheniumnote.core.geometry.Rect
import com.rheniumnote.core.model.Rgba
import com.rheniumnote.kit.system.*
import kotlinx.cinterop.*

private fun Boolean.flag() = if (this) 1 else 0
private fun CPointer<ByteVar>?.takeString(): String? {
    val data = this ?: return null
    try { return data.toKString() } finally { kit_dispose(data) }
}

private class SystemCanvas(val context: COpaquePointer) : Canvas {
    override fun save() = kit_save(context)
    override fun restore() = kit_restore(context)
    override fun translate(x: Double, y: Double) = kit_translate(context, x, y)
    override fun clip(box: Rect) = kit_clip(context, box.x, box.y, box.w, box.h)
    override fun fill(box: Rect, color: Rgba) = kit_fill(context, box.x, box.y, box.w, box.h, color.toArgb())
    override fun circle(center: Pt, radius: Double, color: Rgba) =
        kit_circle(context, center.x, center.y, radius, color.toArgb())
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) =
        kit_text(context, box.x, box.y, box.w, box.h, words, size, color.toArgb(), strong.flag(), center.flag())
}

private fun COpaquePointer?.window() = this!!.asStableRef<Window>().get()

private class SystemWindow : WindowPeer {
    lateinit var handle: COpaquePointer
    fun destroy() { if (::handle.isInitialized) kit_destroy(handle) }

    override fun redraw() = kit_invalidate(handle)
    override fun edit(token: Int, field: TextField, box: Rect, dark: Boolean): Boolean {
        if (kit_edit(handle, token, field.label, field.text, field.multiline.flag()) == 0) return false
        place(box, dark)
        return true
    }
    override fun place(box: Rect, dark: Boolean) = kit_place(handle, box.x, box.y, box.w, box.h, dark.flag())
    override fun endEdit() = kit_end_edit(handle).takeString()
    override fun copy(text: String) = kit_copy(handle, text) != 0
    override fun paste() = kit_paste(handle).takeString()
    override fun chooseFile(title: String) = kit_choose(handle, title).takeString()
    override fun confirm(message: String, accept: String, cancel: String) = kit_confirm(handle, message, accept, cancel) != 0
    override fun requestClose() = kit_close(handle)
}

actual fun runWindow(options: WindowOptions, create: (Window) -> WindowContent) =
    withSystemWindow(options, create) { _, handle -> kit_run(handle) }

internal fun withSystemWindow(
    options: WindowOptions, create: (Window) -> WindowContent, run: (Window, COpaquePointer) -> Unit,
) {
    kit_prepare_window()
    val peer = SystemWindow()
    val window = Window(options, peer, create)
    val ref = StableRef.create(window)
    try {
        peer.handle = memScoped {
            val events = alloc<KitEvents>()
            events.owner = ref.asCPointer()
            events.paint = staticCFunction { target, ctx, width, height, density, dark ->
                target.window().paint(SystemCanvas(ctx!!), Rect(0.0, 0.0, width, height), density, dark != 0)
            }
            events.pointer = staticCFunction { target, kind, x, y ->
                val owner = target.window()
                when (kind) {
                    KIT_PRESS -> owner.press(Pt(x, y))
                    KIT_MOVE -> owner.move(Pt(x, y))
                    KIT_RELEASE -> owner.release(Pt(x, y))
                    KIT_CANCEL -> owner.cancelPointer()
                }
            }
            events.wheel = staticCFunction { target, x, y, dx, dy, steps ->
                target.window().scroll(Pt(x, y), Pt(dx, dy), steps != 0)
            }
            events.key = staticCFunction { target, name, flags ->
                val ctrl = flags and KIT_CTRL != 0
                val event = Key(name!!.toKString(), ctrl, flags and KIT_SHIFT != 0, ctrl, flags and KIT_ALT != 0)
                val window = target.window()
                if (flags and KIT_KEY_UP != 0) {
                    window.surface.keyUp(event)
                    0 // Let the native control handle the release too.
                } else window.key(event, false).flag()
            }
            events.blur = staticCFunction { target -> target.window().surface.blur() }
            events.change = staticCFunction { target, token, text -> target.window().changed(token, text!!.toKString()) }
            events.allow = staticCFunction { target, reason ->
                target.window().mayClose(when (reason) {
                    KIT_QUIT -> CloseReason.QUIT
                    KIT_SESSION_END -> CloseReason.SESSION_END
                    else -> CloseReason.WINDOW
                }).flag()
            }
            checkNotNull(kit_create(events.ptr, options.id, options.title, options.width, options.height,
                options.minWidth, options.minHeight)) { "Cannot create a desktop window" }
        }
        run(window, peer.handle)
    } finally {
        // The factory may already have posted callbacks, even when no native window was created.
        try { window.closed() } finally {
            try { peer.destroy() } finally { ref.dispose() }
        }
    }
}
