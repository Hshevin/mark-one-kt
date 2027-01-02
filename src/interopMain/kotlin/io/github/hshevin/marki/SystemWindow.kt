@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*

private fun Boolean.flag() = if (this) 1 else 0
internal fun CPointer<ByteVar>?.takeString(): String? {
    val data = this ?: return null
    try { return data.toKString() } finally { marki_dispose(data) }
}

internal actual fun preferredLanguages() = marki_languages().takeString()?.split('\n').orEmpty()

private fun fontFlags(strong: Boolean, italic: Boolean) =
    (if (strong) MARKI_FONT_BOLD else 0) or (if (italic) MARKI_FONT_ITALIC else 0)

private open class SystemLayout(
    private val window: COpaquePointer? = null, private val drawing: COpaquePointer? = null,
) : Canvas by LayoutCanvas, TextMeasurementCanvas {
    override val textMeasurementKey get() = marki_text_epoch(window, drawing).takeIf { it != 0uL }
    override fun labelWidth(words: String, size: Double, strong: Boolean, italic: Boolean) =
        marki_measure(window, drawing, words, size, fontFlags(strong, italic), 0).takeIf { it >= 0.0 }
    override fun fixedWidth(words: String, size: Double, strong: Boolean, italic: Boolean) =
        marki_measure(window, drawing, words, size, fontFlags(strong, italic), 1).takeIf { it >= 0.0 }
    override fun labelWidth(words: String, size: Double, strong: Boolean) =
        marki_measure(window, drawing, words, size, strong.flag(), 0).takeIf { it >= 0.0 }
    override fun fixedWidth(words: String, size: Double) =
        marki_measure(window, drawing, words, size, 0, 1).takeIf { it >= 0.0 }
}

/** Borrow the canvas passed to a MarkI paint callback for this frame only.
 * On Linux this is a cairo_t*. Windows requires MarkI's private drawing context, never a raw render target. */
@ExperimentalForeignApi
fun systemCanvas(context: COpaquePointer): Canvas = SystemCanvas(context)

private class SystemCanvas(val context: COpaquePointer) : SystemLayout(drawing = context), DrawingCanvas {
    override fun concat(transform: Affine) = with(transform) { marki_concat(context, a, b, c, d, tx, ty) }
    override fun drawImage(image: RasterImage, region: ImageRegion) = context.image(image, region)
    override fun clipPath(path: VectorPath) = context.path(path, MARKI_PATH_CLIP)
    override fun fillGradient(box: Rect, gradient: Gradient) = context.gradient(box, gradient)
    override fun fillPath(path: VectorPath, color: Rgba) = context.path(path, MARKI_PATH_FILL, color.toArgb())
    override fun strokePath(path: VectorPath, color: Rgba, width: Double) =
        context.path(path, MARKI_PATH_STROKE, color.toArgb(), width)

    override fun save() = marki_save(context)
    override fun restore() = marki_restore(context)
    override fun translate(x: Double, y: Double) = marki_translate(context, x, y)
    override fun clip(box: Rect) = marki_clip(context, box.x, box.y, box.w, box.h)
    override fun fill(box: Rect, color: Rgba) = marki_fill(context, box.x, box.y, box.w, box.h, color.toArgb())
    override fun circle(center: Pt, radius: Double, color: Rgba) =
        marki_circle(context, center.x, center.y, radius, color.toArgb())
    override fun curve(from: Pt, c1: Pt, c2: Pt, to: Pt, width: Double, color: Rgba) =
        marki_curve(context, from.x, from.y, c1.x, c1.y, c2.x, c2.y, to.x, to.y, width, color.toArgb())
    override fun fixed(words: String, box: Rect, size: Double, color: Rgba, center: Boolean, strong: Boolean, italic: Boolean) =
        marki_text(context, box.x, box.y, box.w, box.h, words, size, color.toArgb(), fontFlags(strong, italic), center.flag(), 1)
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean, italic: Boolean) =
        marki_text(context, box.x, box.y, box.w, box.h, words, size, color.toArgb(), fontFlags(strong, italic), center.flag(), 0)
    override fun fixed(words: String, box: Rect, size: Double, color: Rgba, center: Boolean) =
        marki_text(context, box.x, box.y, box.w, box.h, words, size, color.toArgb(), 0, center.flag(), 1)
    override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) =
        marki_text(context, box.x, box.y, box.w, box.h, words, size, color.toArgb(), strong.flag(), center.flag(), 0)
}

private fun COpaquePointer?.window() = this!!.asStableRef<Window>().get()

internal fun Surface.exposingNative(context: COpaquePointer, draw: () -> Unit) = memScoped {
    val box = allocArray<DoubleVar>(4)
    val status = marki_paint_area(context, box)
    if (status < 0) return@memScoped unwritableExposure()
    val area = if (status == 0) null else Rect(box[0], box[1], box[2], box[3])
    exposing(area, status != 2, draw)
}

/** Both standalone hosts and a hosted GTK view use the same C event format. */
internal fun Surface.nativePointer(kind: Int, at: Pt, dx: Double, dy: Double, flags: Int) {
    val middle = flags and MARKI_MIDDLE != 0
    when (kind) {
        MARKI_PRESS -> press(at, if (flags and MARKI_DOUBLE != 0) 2 else 1, flags and MARKI_SHIFT != 0, middle)
        MARKI_MOVE -> move(at)
        MARKI_CURSOR -> cursor.refresh(at)
        MARKI_LEAVE -> pointerExited()
        MARKI_RELEASE -> release(at, middle)
        MARKI_CANCEL -> cancelPointer()
        MARKI_WHEEL -> wheel(at, dx, dy, zoom = flags and MARKI_CTRL != 0, steps = flags and MARKI_STEPS != 0)
    }
}

/** Shared editor bridge for both system windows and the hosted GTK view. */
internal abstract class SystemSurface : SurfacePeer {
    abstract val handle: COpaquePointer
    private var link: AccessLink? = null
    override val composing get() = marki_composing(handle) != 0

    fun connect(surface: Surface) {
        check(link == null)
        surface.nativeCallbacks = true
        surface.cursor.changed = { axis ->
            marki_resize_cursor(handle, when (axis) {
                Axis.HORIZONTAL -> MARKI_HORIZONTAL
                Axis.VERTICAL -> MARKI_VERTICAL
                null -> 0
            })
        }
        surface.installFrameClock(SystemFrameClock(handle))
        surface.installNativeViews { systemNativeContainer(window = handle) }
        val access = AccessLink(surface)
        link = access
        marki_access_bind(handle, access.owner, access.callback)
    }

    override fun semanticsChanged(old: Semantics, next: Semantics) {
        if (link != null) next.withNativeNodes { nodes, count, focus -> marki_access_update(handle, nodes, count, focus) }
    }

    override fun detachSemantics() {
        val access = link ?: return
        link = null
        marki_access_bind(handle, null, null)
        access.close()
    }

    override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
        if (marki_edit(handle, token, field.label, field.text, field.multiline.flag(), style.selectAll.flag(),
                field.readOnly.flag(), field.password.flag()) == 0) return false
        place(box, style)
        return true
    }
    override fun editorLabelChanged(label: String) = marki_editor_label(handle, label)
    override fun place(box: Rect, style: FieldStyle) = marki_place(handle, box.x, box.y, box.w, box.h,
        style.background.toArgb(), style.foreground.toArgb())
    override fun endEdit() = marki_end_edit(handle).takeString()
    override fun selectAllText() = marki_select_all(handle)
    override fun copy(text: String) = marki_copy(handle, text) != 0
}

internal class SystemWindow(options: WindowOptions, create: (Window) -> WindowContent) : SystemSurface(), WindowPeer, SystemDialogPeer {
    override val nativeCallbacks get() = true
    override lateinit var handle: COpaquePointer
    override val layoutCanvas: Canvas by lazy { SystemLayout(window = handle) }
    private val host = SystemDesktop(this)
    override val desktop get() = host.takeIf { ::handle.isInitialized && !disposed }
    private var disposed = false
    val window = Window(options, this, create)
    val ref = StableRef.create(window)

    fun dispose() {
        if (disposed) return
        disposed = true
        try {
            window.closed()
        } finally {
            try {
                host.dispose()
                if (::handle.isInitialized) marki_destroy(handle)
            } finally { ref.dispose() }
        }
    }

    override fun showEditor(visible: Boolean) = marki_show_editor(handle, visible.flag())
    override fun redraw() {
        // The factory may enable accessibility before creation. Showing the window supplies
        // the initial full paint, so there is no native target to invalidate at that point.
        if (::handle.isInitialized && !disposed) marki_invalidate(handle)
    }
    override fun redrawArea(area: Rect) {
        if (::handle.isInitialized && !disposed) marki_invalidate_area(handle, area.x, area.y, area.w, area.h)
    }
    override val dialogOwner get() = checkNotNull(marki_dialog_parent(handle))
    override fun updateTitle(title: String) { if (::handle.isInitialized && !disposed) marki_title(handle, title) }
    override fun paste() = marki_paste(handle).takeString()
    override fun chooseFile(title: String) = choose(title)?.singleOrNull()
    override fun chooseFiles(title: String) = choose(title, multiple = true)
    override fun chooseDirectory(title: String) = choose(title, directory = true)?.singleOrNull()
    private fun choose(title: String, directory: Boolean = false, multiple: Boolean = false): List<String>? {
        val paths = marki_choose(handle, title, directory.flag(), multiple.flag(),
            MarkIStrings.cancel.text, MarkIStrings.open.text) ?: return null
        try {
            return buildList {
                while (true) add(paths[size]?.toKString() ?: break)
            }
        } finally {
            marki_dispose_paths(paths)
        }
    }
    override fun confirm(message: String, accept: String, cancel: String) = marki_confirm(handle, message, accept, cancel) != 0
    private var boundFiles = false
    override fun bindFiles() {
        if (boundFiles || !::handle.isInitialized || disposed) return
        boundFiles = true
        marki_files_bind(handle, staticCFunction { owner, paths, count, x, y ->
            val files = List(count) { index -> paths!![index]!!.toKString() }
            owner.window().dropFiles(files, Pt(x, y), direct = true).flag()
        })
    }

    override fun requestClose() = marki_close(handle, MARKI_CLOSE)
    override fun requestQuit() = marki_close(handle, MARKI_QUIT)
    override val focused get() = ::handle.isInitialized && !disposed && marki_window_focused(handle) != 0
    override fun hide() = marki_hide(handle)
    override fun restore(activate: Boolean) = marki_window_restore(handle, activate.flag())
}

actual fun runWindow(options: WindowOptions, create: (Window) -> WindowContent) =
    withSystemWindow(options, create) { window, handle -> marki_run_window(handle, window.visible.flag()) }

internal fun withSystemWindow(
    options: WindowOptions, create: (Window) -> WindowContent, run: (Window, COpaquePointer) -> Unit,
) {
    marki_prepare_window()
    val peer = checkNotNull(createSystemWindow(options, create)) { "Cannot create a desktop window" }
    try { run(peer.window, peer.handle) } finally { peer.dispose() }
}

internal fun createSystemWindow(options: WindowOptions, create: (Window) -> WindowContent): SystemWindow? {
    val peer = SystemWindow(options, create)
    var ready = false
    try {
        peer.handle = memScoped {
            val events = alloc<KitEvents>()
            events.owner = peer.ref.asCPointer()
            events.paint = staticCFunction { target, ctx, width, height, density, dark ->
                val window = target.window()
                window.frameRecovery.guard {
                    val drawing = checkNotNull(ctx)
                    window.surface.exposingNative(drawing) {
                        window.paint(SystemCanvas(drawing), Rect(0.0, 0.0, width, height), density, dark != 0)
                    }
                }
                Unit
            }
            events.pointer = staticCFunction { target, kind, x, y, dx, dy, flags ->
                target.window().surface.nativePointer(kind, Pt(x, y), dx, dy, flags)
            }
            events.key = staticCFunction { target, name, flags ->
                val ctrl = flags and MARKI_CTRL != 0
                val event = Key(name!!.toKString(), ctrl, flags and MARKI_SHIFT != 0, ctrl, flags and MARKI_ALT != 0)
                val surface = target.window().surface
                if (flags and MARKI_KEY_UP != 0) {
                    surface.keyUp(event)
                    0 // Let the native control handle the release too.
                } else surface.key(event).flag()
            }
            events.blur = staticCFunction { target -> target.window().surface.blur() }
            events.change = staticCFunction { target, token, text -> target.window().surface.changed(token, text!!.toKString()) }
            events.allow = staticCFunction { target, reason ->
                target.window().mayClose(when (reason) {
                    MARKI_QUIT -> CloseReason.QUIT
                    MARKI_SESSION_END -> CloseReason.SESSION_END
                    else -> CloseReason.WINDOW
                }).flag()
            }
            marki_create(events.ptr, options.id, options.title, options.width, options.height,
                options.minWidth, options.minHeight)
        } ?: return null
        marki_context_bind(peer.handle, staticCFunction { owner, x, y ->
            owner.window().surface.context(Pt(x, y)).flag()
        })
        if (peer.window.acceptsFiles) peer.bindFiles()
        peer.connect(peer.window.surface)
        ready = true
        return peer
    } finally {
        // A factory can post work before the system creates its window.
        if (!ready) peer.dispose()
    }
}
