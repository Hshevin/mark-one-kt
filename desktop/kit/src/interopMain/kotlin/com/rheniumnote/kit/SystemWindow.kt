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
    override fun curve(from: Pt, c1: Pt, c2: Pt, to: Pt, width: Double, color: Rgba) =
        kit_curve(context, from.x, from.y, c1.x, c1.y, c2.x, c2.y, to.x, to.y, width, color.toArgb())
    override fun labelWidth(words: String, size: Double, strong: Boolean) =
        kit_label_width(context, words, size, strong.flag())
    override fun fixed(words: String, box: Rect, size: Double, color: Rgba, center: Boolean) =
        kit_text(context, box.x, box.y, box.w, box.h, words, size, color.toArgb(), 0, center.flag(), 1)
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) =
        kit_text(context, box.x, box.y, box.w, box.h, words, size, color.toArgb(), strong.flag(), center.flag(), 0)
}

private fun COpaquePointer?.window() = this!!.asStableRef<Window>().get()

/** Both standalone hosts and a hosted GTK view use the same C event format. */
internal fun Surface.nativePointer(kind: Int, at: Pt, dx: Double, dy: Double, flags: Int) {
    val middle = flags and KIT_MIDDLE != 0
    when (kind) {
        KIT_PRESS -> press(at, if (flags and KIT_DOUBLE != 0) 2 else 1, flags and KIT_SHIFT != 0, middle)
        KIT_MOVE -> move(at)
        KIT_RELEASE -> release(at, middle)
        KIT_CANCEL -> cancelPointer()
        KIT_WHEEL -> wheel(at, dx, dy, zoom = flags and KIT_CTRL != 0, steps = flags and KIT_STEPS != 0)
    }
}

/** Shared editor bridge for both system windows and the hosted GTK view. */
internal abstract class SystemSurface : SurfacePeer {
    abstract val handle: COpaquePointer
    private var link: AccessLink? = null
    override val composing get() = kit_composing(handle) != 0

    fun connect(surface: Surface) {
        check(link == null)
        val access = AccessLink(surface)
        link = access
        kit_access_bind(handle, access.owner, access.callback)
    }

    override fun semanticsChanged(old: Semantics, next: Semantics) {
        if (link != null) next.withNativeNodes { nodes, count, focus -> kit_access_update(handle, nodes, count, focus) }
    }

    override fun detachSemantics() {
        val access = link ?: return
        link = null
        kit_access_bind(handle, null, null)
        access.close()
    }

    override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
        if (kit_edit(handle, token, field.label, field.text, field.multiline.flag(), style.selectAll.flag(),
                field.readOnly.flag(), field.password.flag()) == 0) return false
        place(box, style)
        return true
    }
    override fun place(box: Rect, style: FieldStyle) = kit_place(handle, box.x, box.y, box.w, box.h,
        style.background.toArgb(), style.foreground.toArgb())
    override fun endEdit() = kit_end_edit(handle).takeString()
    override fun copy(text: String) = kit_copy(handle, text) != 0
}

private class SystemWindow : SystemSurface(), WindowPeer {
    override lateinit var handle: COpaquePointer
    fun destroy() { if (::handle.isInitialized) kit_destroy(handle) }

    override fun redraw() = kit_invalidate(handle)
    override fun paste() = kit_paste(handle).takeString()
    override fun chooseFile(title: String) = kit_choose(handle, title, 0).takeString()
    override fun chooseDirectory(title: String) = kit_choose(handle, title, 1).takeString()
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
            events.pointer = staticCFunction { target, kind, x, y, dx, dy, flags ->
                target.window().surface.nativePointer(kind, Pt(x, y), dx, dy, flags)
            }
            events.key = staticCFunction { target, name, flags ->
                val ctrl = flags and KIT_CTRL != 0
                val event = Key(name!!.toKString(), ctrl, flags and KIT_SHIFT != 0, ctrl, flags and KIT_ALT != 0)
                val surface = target.window().surface
                if (flags and KIT_KEY_UP != 0) {
                    surface.keyUp(event)
                    0 // Let the native control handle the release too.
                } else surface.key(event).flag()
            }
            events.blur = staticCFunction { target -> target.window().surface.blur() }
            events.change = staticCFunction { target, token, text -> target.window().surface.changed(token, text!!.toKString()) }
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
        peer.connect(window.surface)
        run(window, peer.handle)
    } finally {
        // The factory may already have posted callbacks, even when no native window was created.
        try { window.closed() } finally {
            try { peer.destroy() } finally { ref.dispose() }
        }
    }
}
