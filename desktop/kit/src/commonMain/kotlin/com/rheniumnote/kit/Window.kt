package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Pt
import com.rheniumnote.core.geometry.Rect

class WindowOptions(
    val id: String,
    val title: String,
    val width: Int = 840,
    val height: Int = 600,
    val minWidth: Int = 380,
    val minHeight: Int = 300,
    val colors: (dark: Boolean) -> Colors,
) {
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

/** Call on the main thread. The system event loop runs until this window closes. */
expect fun runWindow(options: WindowOptions, create: (Window) -> WindowContent)

internal interface WindowPeer : SurfacePeer {
    fun edit(token: Int, field: TextField, box: Rect, dark: Boolean): Boolean
    fun place(box: Rect, dark: Boolean)
    override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = edit(token, field, box, style.dark)
    override fun place(box: Rect, style: FieldStyle) = place(box, style.dark)
    fun paste(): String?
    fun chooseFile(title: String): String?
    fun confirm(message: String, accept: String, cancel: String): Boolean
    fun requestClose()
}

internal fun normalizeFieldText(value: String, multiline: Boolean): String {
    val lines = value.replace("\r\n", "\n").replace('\r', '\n')
    return if (multiline) lines else lines.replace('\n', ' ').replace('\u2028', ' ').replace('\u2029', ' ')
}

/** Retain one instance per field across frames. [onChange] receives confirmed text with LF line endings. */
class TextField(
    val id: String,
    val label: String,
    initial: String = "",
    val multiline: Boolean = false,
    val onEnd: () -> Unit = {},
    val onSubmit: () -> Unit = {},
    val onChange: (String) -> Unit = {},
) {
    var text: String = normalizeFieldText(initial, multiline)
        private set

    internal fun update(value: String): Boolean {
        val next = normalizeFieldText(value, multiline)
        if (text == next) return false
        text = next
        onChange(next)
        return true
    }
}

class Window internal constructor(
    private val options: WindowOptions, private val peer: WindowPeer, create: (Window) -> WindowContent,
) {
    private enum class State { STARTING, OPEN, ASKING, ACCEPTED, CLOSED }
    private var state = State.STARTING
    private var lastBounds: Rect? = null
    private var scale = 1.0
    val isEditing get() = surface.editing != null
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
    private val content: WindowContent

    init {
        try {
            content = create(this)
        } catch (failure: Throwable) {
            surface.close()
            throw failure
        }
        surface.attach(content)
        surface.relayout = { lastBounds?.let { render(LayoutCanvas, it, layoutOnly = true) } }
        state = State.OPEN
    }

    private val open get() = state == State.OPEN

    /** Request a frame and stop using the previous content's controls for new input. */
    fun invalidate() { if (open) surface.invalidate() }
    fun copy(text: String) = open && surface.copy(text)
    fun paste(): String? = if (open) peer.paste() else null
    fun chooseFile(title: String): String? = if (open) peer.chooseFile(title) else null
    fun confirm(message: String, accept: String, cancel: String) =
        (open || state == State.ASKING) && peer.confirm(message, accept, cancel)
    fun requestClose() { if (open) peer.requestClose() }
    fun post(work: () -> Unit) = surface.post(work)
    fun after(milliseconds: Int, work: () -> Unit) = surface.after(milliseconds, work)

    internal fun paint(canvas: Canvas, bounds: Rect, density: Double, systemDark: Boolean) {
        // Native modal loops can expose the parent while close approval is still pending.
        if (!open && state != State.ASKING) return
        if (bounds.w <= 0 || bounds.h <= 0) return
        dark = when (appearance) {
            Appearance.SYSTEM -> systemDark
            Appearance.LIGHT -> false
            Appearance.DARK -> true
        }
        scale = density
        lastBounds = bounds
        render(canvas, bounds, layoutOnly = false)
    }

    private fun render(canvas: Canvas, bounds: Rect, layoutOnly: Boolean) {
        val draw = { hits: MutableList<Hit>, hover: String?, pressed: String? ->
            content.paint(Scene(canvas, options.colors(dark), scale, hits, hover, pressed), bounds)
        }
        if (layoutOnly) surface.layout(draw) else surface.frame(scale, draw)
    }

    /** Register the field for this frame. Registration order also defines Tab navigation. */
    fun field(scene: Scene, field: TextField, box: Rect) {
        val style = FieldStyle(dark, scene.colors.paper, scene.colors.text)
        val visible = surface.field(scene, field, box, style) ?: return
        if (field === surface.editing) return
        scene.inside(box) {
            if (field.text.isEmpty()) {
                scene.label(field.label, Rect(4.0, 0.0, box.w - 8, minOf(26.0, box.h)), 14.0, scene.colors.secondary)
            } else {
                val line = minOf(24.0, box.h)
                val rows = if (field.multiline) (box.h / line).toInt().coerceAtLeast(1) else 1
                field.text.lineSequence().take(rows).forEachIndexed { i, value ->
                    scene.label(value, Rect(4.0, line * i, box.w - 8, line), 14.0)
                }
            }
        }
        scene.fieldHit(field, visible) { focus(field) }
    }

    fun focus(field: TextField) { if (open) surface.focus(field) }
    internal fun changed(token: Int, text: String) = surface.changed(token, text)
    fun finishText() = surface.finishText()
    internal fun press(at: Pt) = surface.press(at)
    internal fun move(at: Pt) = surface.move(at)
    internal fun release(at: Pt) = surface.release(at)
    fun cancelPointer() = surface.cancelPointer()
    internal fun scroll(at: Pt, delta: Pt, steps: Boolean) {
        val by = if (steps) delta * 36.0 else delta
        surface.wheel(at, by.x, by.y)
    }
    internal fun key(event: Key, composing: Boolean) = surface.key(event, composing)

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
            if (reason != CloseReason.SESSION_END) state = State.ACCEPTED
            return true
        } finally {
            if (state == State.ASKING) {
                state = State.OPEN
                surface.acceptingInput = true
                invalidate()
            }
        }
    }

    internal fun closed() {
        if (state == State.CLOSED) return
        state = State.CLOSED
        surface.close()
        content.closed()
    }
}
