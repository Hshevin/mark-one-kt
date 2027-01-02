package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

class WindowOptions(
    val id: String,
    title: String,
    val width: Int = 840,
    val height: Int = 600,
    val minWidth: Int = 380,
    val minHeight: Int = 300,
    val colors: (dark: Boolean) -> SceneStyle = { if (it) SceneStyle.dark else SceneStyle.light },
) {
    private val originalTitle = title
    internal var liveTitle: (() -> String)? = null
        private set
    val title: String get() = liveTitle?.invoke() ?: originalTitle

    internal var initiallyHidden = false
        private set

    /** Run the event loop without presenting the window until show or activate. */
    fun startHidden() = apply { initiallyHidden = true }

    /** Set a pure title provider before opening the window. */
    fun withTitle(name: () -> String) = apply { liveTitle = name }

    init {
        require(id.isNotBlank() && title.isNotBlank())
        require(minWidth in 1..width && minHeight in 1..height)
    }
}

enum class Appearance { SYSTEM, LIGHT, DARK }
enum class CloseReason { WINDOW, QUIT, SESSION_END }
/**
 * [command] is the primary shortcut modifier, Command on Mac and Control on Windows and Linux.
 * [control] always reports the physical Control key. Space has the logical name "space".
 */
data class Key(
    val name: String, val command: Boolean = false, val shift: Boolean = false,
    val control: Boolean = false, val alt: Boolean = false,
)

interface WindowContent : SurfaceContent {
    /** Declare the layout and draw it. This can also run to refresh input targets before a frame. */
    fun paint(scene: Scene, bounds: Rect)
    fun scroll(at: Pt, by: Pt) {}
    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = scroll(at, Pt(dx, dy))
    /** Called after ending text input and cancelling gestures. A session end can still be withdrawn. */
    fun mayClose(reason: CloseReason): Boolean = true
    fun closed() {}
}

/**
 * Opt into local file drops in a standalone window and Finder open events on macOS.
 * Called on the UI thread, possibly before the first paint. The list contains absolute
 * local paths in source order. Return true when the application accepts the batch.
 * The host decides which files it can open and performs any expensive I/O separately.
 */
interface FileWindowContent : WindowContent {
    fun openFiles(paths: List<String>): Boolean
    val acceptsOwnFileDrags: Boolean get() = false
    fun fileDragEntered(paths: List<String>, at: Pt): Boolean = fileDragMoved(paths, at)
    fun fileDragMoved(paths: List<String>, at: Pt): Boolean = true
    fun filePromiseMoved(info: IncomingFileInfo, at: Pt): Boolean = false
    fun dropIncomingFiles(files: IncomingFiles, at: Pt): Boolean = false
    fun fileDragExited() {}
    fun dropFiles(paths: List<String>, at: Pt): Boolean = openFiles(paths)
}

/** Call on the main thread. The system event loop runs until this window closes. */
expect fun runWindow(options: WindowOptions, create: (Window) -> WindowContent)

internal interface WindowPeer : SurfacePeer, DialogPeer {
    val nativeCallbacks: Boolean get() = false
    val desktop: DesktopWindow? get() = null
    // A pre-paint input pass has no drawing context but must lay out the same hit targets.
    val layoutCanvas: Canvas get() = LayoutCanvas
    fun updateTitle(title: String) {}
    fun paste(): String?
    fun chooseFile(title: String): String?
    fun chooseFiles(title: String): List<String>? = null
    fun chooseDirectory(title: String): String? = null
    fun confirm(message: String, accept: String, cancel: String): Boolean
    fun requestClose()
    fun requestQuit() = requestClose()
    fun bindFiles() {}
    val focused: Boolean get() = false
    fun hide() {}
    fun restore(activate: Boolean) {}
}

@FrameworkApi fun normalizeFieldText(value: String, multiline: Boolean): String {
    val lines = value.replace("\r\n", "\n").replace('\r', '\n')
    return if (multiline) lines else lines.replace('\n', ' ').replace('\u2028', ' ').replace('\u2029', ' ')
}

/** Retain one instance per field across frames. [onChange] receives confirmed text with LF line endings. */
class TextField(
    val id: String,
    label: String,
    initial: String = "",
    val multiline: Boolean = false,
    val onEnd: () -> Unit = {},
    val onSubmit: () -> Unit = {},
    val readOnly: Boolean = false,
    val password: Boolean = false,
    val onChange: (String) -> Unit = {},
) {
    init { require(!password || !multiline) { "Password fields must use a single line" } }

    private val originalLabel = label
    private var liveLabel: (() -> String)? = null
    val label: String get() = liveLabel?.invoke() ?: originalLabel

    /** Supply a pure, localized name for this persistent field. */
    fun withLabel(name: () -> String) = apply { liveLabel = name }

    var text: String = normalizeFieldText(initial, multiline)
        private set

    /** The caller already knows this value, so [onChange] is not called. */
    internal fun assign(value: String): Boolean {
        val next = normalizeFieldText(value, multiline)
        if (text == next) return false
        text = next
        return true
    }

    @FrameworkApi fun update(value: String): Boolean {
        if (readOnly) return false
        val next = normalizeFieldText(value, multiline)
        if (text == next) return false
        text = next
        onChange(next)
        return true
    }
}

class Window internal constructor(
    internal val options: WindowOptions, private val peer: WindowPeer, create: (Window) -> WindowContent,
) {
    private enum class State { STARTING, OPEN, ASKING, ACCEPTED, CLOSED }
    private var state = State.STARTING
    private val dialogs = NativeDialogs(peer) { open }
    private var wanted = !options.initiallyHidden
    private var presented = wanted
    private var parent: Window? = null
    private val children = mutableSetOf<Window>()
    private var confirming = false
    private var changingVisibility = false

    /** Presentation state, independent of minimization, occlusion and application focus. */
    val visible get() = presented

    /** This window currently receives keyboard input. Another window or a system panel makes it false. */
    val focused get() = visible && state != State.CLOSED && peer.focused

    private var lastBounds: Rect? = null
    private var scale = 1.0
    val isEditing get() = surface.editing != null
    /** Recover from a rejected native display or input-layout callback on this window. */
    val frameRecovery get() = surface.frameRecovery
    /** Disable to reserve F6 and initial Tab traversal for an application command. */
    var keyboardNavigation: Boolean
        get() = surface.keyboardNavigation
        set(value) { surface.keyboardNavigation = value }
    var dark = false
        private set
    var appearance = Appearance.SYSTEM
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    // Content may schedule its first update from inside the factory.
    internal val surface = Surface(peer)
    internal val desktop get() = if (surface.closed) null else peer.desktop
    private val content: WindowContent

    init {
        surface.frames.suspended = !visible
        try {
            content = create(this)
        } catch (failure: Throwable) {
            surface.close()
            throw failure
        }
        surface.attach(content)
        if (options.liveTitle != null) surface.languageChanged = { peer.updateTitle(options.title) }
        surface.nativeCallbacks = peer.nativeCallbacks
        surface.relayout = { lastBounds?.let { render(peer.layoutCanvas, it, layoutOnly = true) } }
        state = State.OPEN
        surface.acceptingInput = visible
    }

    private val open get() = state == State.OPEN
    private var openingFiles = false
    internal val acceptsFiles get() = open && content is FileWindowContent && !openingFiles

    internal val fileContent get() = content as? FileWindowContent

    internal fun dropFiles(
        paths: List<String>, at: Pt, direct: Boolean = false, promises: FilePromises? = null,
    ): Boolean {
        if (!open || !visible || openingFiles) return false
        openingFiles = true
        return try { surface.files.perform(paths, at, fileContent, direct, promises) } finally { openingFiles = false }
    }

    internal fun receiveFiles(paths: List<String>): Boolean {
        if (!acceptsFiles || paths.isEmpty()) return false
        openingFiles = true
        return try {
            val accepted = (content as FileWindowContent).openFiles(paths)
            if (accepted) invalidate()
            accepted
        } catch (_: Exception) {
            // Never unwind a file handler through the native event loop.
            false
        } finally {
            openingFiles = false
        }
    }

    /** Request a frame and stop using the previous content's controls for new input. */
    fun invalidate() { if (open) surface.invalidate() }
    /** Include the old and new logical bounds of changed content. The host may enlarge this area. */
    fun invalidateArea(area: Rect) { if (open) surface.invalidateArea(area) }
    fun copy(text: String) = open && surface.copy(text)
    fun startFileDrag(paths: List<String>, image: RasterImage? = null, ended: (Boolean) -> Unit = {}) =
        open && surface.startFileDrag(paths, image, ended)
    fun paste(): String? = if (open) peer.paste() else null

    /** Synchronous entry points for callers outside system action callbacks. */
    fun chooseFile(title: String): String? = dialogs.pick { peer.chooseFile(title) }
    /** Absolute paths in panel order, or null if cancelled or unavailable. */
    fun chooseFiles(title: String): List<String>? = dialogs.pick { peer.chooseFiles(title) }
    fun chooseSaveFile(options: SaveFileOptions): String? = chooseSaveDestination(options)?.path
    fun chooseSaveDestination(options: SaveFileOptions): SaveFileSelection? =
        dialogs.pick { peer.chooseSaveDestination(options) }
    fun chooseDirectory(title: String): String? = dialogs.pick { peer.chooseDirectory(title) }

    /** Open after returning from the current input or screen-reader request.
     * False means the window is closed or already has a picker. Cancellation returns null.
     * Closing the window discards any pending request or result. */
    fun chooseFile(title: String, result: (String?) -> Unit) =
        dialogs.queue(result) { _, done -> done(peer.chooseFile(title)) }
    fun chooseFiles(title: String, result: (List<String>?) -> Unit): Boolean =
        dialogs.queue(result) { _, done -> done(peer.chooseFiles(title)) }
    fun chooseDirectory(title: String, result: (String?) -> Unit) =
        dialogs.queue(result) { _, done -> done(peer.chooseDirectory(title)) }

    /** Offer native format selection and overwrite confirmation. Never creates or writes a file. */
    fun chooseSaveFile(options: SaveFileOptions, result: (String?) -> Unit) =
        dialogs.chooseSaveFile(options, result)

    /** Return the native format selection, including distinct formats with identical suffixes. */
    fun chooseSaveDestination(options: SaveFileOptions, result: (SaveFileSelection?) -> Unit) =
        dialogs.chooseSaveDestination(options, result)

    /** Present the system print dialog after the current event. Like file selection,
     * this returns false when busy or closed and drops results after the window closes. */
    fun print(document: PrintDocument, result: (PrintResult) -> Unit) = dialogs.print(document, result)

    fun confirm(message: String, accept: String, cancel: String): Boolean {
        if ((!open && state != State.ASKING) || confirming) return false
        confirming = true
        return try { peer.confirm(message, accept, cancel) } finally { confirming = false }
    }

    internal fun attachChild(child: Window) {
        children += child
        child.parent = this
        if (!visible) child.conceal()
    }

    private fun canHide(): Boolean = !changingVisibility && !confirming && !dialogs.busy &&
        children.none { it.visible && !it.canHide() }

    /** Also allowed inside mayClose. A system dialog in this window tree prevents hiding. */
    fun hide(): Boolean {
        if (!open && state != State.ASKING) return false
        if (!canHide()) return false
        wanted = false
        conceal()
        return true
    }

    private fun conceal() {
        if (!visible) return
        changingVisibility = true
        try {
            finishText()
            cancelPointer()
            if (surface.closed) return
            presented = false
            surface.acceptingInput = false
            surface.frames.suspended = true
            surface.access.hide()
            // Retire their old placements, keeping attachments alive for the next frame.
            surface.nativeViews?.rejectFrame()
            for (child in children.toList()) child.conceal()
            peer.hide()
        } finally { changingVisibility = false }
    }

    /** Restore without requesting foreground activation. */
    fun show() = present(false)

    /** Restore and request foreground activation. The desktop may refuse the request. */
    fun activate() = present(true)

    private fun present(activate: Boolean) {
        // Close approval may need to bring back the window its question belongs to.
        if (!open && state != State.ASKING || changingVisibility) return
        wanted = true
        if (parent?.visible == false) return
        val restoring = !visible
        if (restoring) {
            presented = true
            surface.acceptingInput = open
            surface.invalidate()
        }
        peer.restore(activate)
        if (restoring && visible) {
            // Native visibility can change synchronously while restoring the backing store.
            surface.frames.suspended = false
            for (child in children.toList()) if (child.wanted) child.show()
        }
    }

    fun requestClose() = requestClose(CloseReason.WINDOW)
    fun requestClose(reason: CloseReason) {
        require(reason != CloseReason.SESSION_END) { "Only the system can end a session" }
        if (!open) return
        if (reason == CloseReason.QUIT) peer.requestQuit() else peer.requestClose()
    }

    fun post(work: () -> Unit) = surface.post(work)
    fun after(milliseconds: Int, work: () -> Unit) = surface.after(milliseconds, work)
    /** One UI-thread callback followed by a redraw. Register the same callback again to continue. */
    fun nextFrame(ready: () -> Unit): Cancellation = surface.nextFrame(ready)

    internal fun paint(canvas: Canvas, bounds: Rect, density: Double, systemDark: Boolean) {
        // Native modal loops can expose the parent while close approval is still pending.
        if (!visible || !open && state != State.ASKING) return
        if (bounds.w <= 0 || bounds.h <= 0) return
        val nextDark = when (appearance) {
            Appearance.SYSTEM -> systemDark
            Appearance.LIGHT -> false
            Appearance.DARK -> true
        }
        if (nextDark != dark || lastBounds != bounds || scale != density) surface.expandDamage()
        dark = nextDark
        scale = density
        lastBounds = bounds
        render(canvas, bounds, layoutOnly = false)
        if (open && surface.regions.hasFileTargets) peer.bindFiles()
    }

    private fun render(canvas: Canvas, bounds: Rect, layoutOnly: Boolean) {
        val draw = { hits: MutableList<Hit>, hover: String?, pressed: String? ->
            val scene = Scene(canvas, options.colors(dark), scale, hits, hover, pressed)
            scene.layoutOnly = layoutOnly
            surface.describe(scene, bounds) { content.paint(scene, bounds) }
            surface.cursor.mayResize = scene.controls.hasResizeHandles
        }
        if (layoutOnly) surface.layout(draw) else surface.frame(scale, draw)
    }

    /** Register the field for this frame. Registration order also defines Tab navigation. */
    fun field(scene: Scene, field: TextField, box: Rect,
              style: FieldStyle = FieldStyle(dark, scene.colors.surface, scene.colors.text)) {
        val visible = surface.field(scene, field, box, style) ?: return
        scene.fill(box, style.background)
        if (field === surface.editing) return
        scene.inside(box) {
            if (field.text.isEmpty()) {
                scene.label(field.label, Rect(4.0, 0.0, box.w - 8, minOf(26.0, box.h)), 14.0, scene.colors.muted)
            } else {
                val line = minOf(24.0, box.h)
                val rows = if (field.multiline) (box.h / line).toInt().coerceAtLeast(1) else 1
                val display = if (field.password) "•".repeat(field.text.length) else field.text
                display.lineSequence().take(rows).forEachIndexed { i, value ->
                    scene.label(value, Rect(4.0, line * i, box.w - 8, line), 14.0, style.foreground)
                }
            }
        }
        scene.controls.fieldHit(field, visible) { focus(field) }
    }

    fun focus(field: TextField) { if (open) surface.focus(field) }
    fun focus(field: TextField, selectAll: Boolean) { if (open) surface.focus(field, selectAll) }
    /** See [Surface.setText]. */
    fun setText(field: TextField, value: String): Boolean = open && surface.setText(field, value)
    fun finishText() = surface.finishText()
    fun cancelPointer() = surface.cancelPointer()

    internal fun mayClose(reason: CloseReason): Boolean {
        when (state) {
            State.STARTING, State.CLOSED, State.ASKING -> return false
            State.ACCEPTED -> return true
            State.OPEN -> state = State.ASKING
        }
        surface.acceptingInput = false
        try {
            finishText()
            cancelPointer()
            if (!content.mayClose(reason)) return false
            // A Windows session-end query may be cancelled by another application.
            if (reason != CloseReason.SESSION_END) {
                state = State.ACCEPTED
                // Release native descendants while the embedding parent is still valid.
                surface.nativeViews?.clear()
            }
            return true
        } finally {
            if (state == State.ASKING) {
                state = State.OPEN
                surface.acceptingInput = visible
                invalidate()
            }
        }
    }

    internal fun closed() {
        if (state == State.CLOSED) return
        state = State.CLOSED
        presented = false
        parent?.children?.remove(this)
        parent = null
        dialogs.parentClosed()
        surface.close()
        content.closed()
    }
}
