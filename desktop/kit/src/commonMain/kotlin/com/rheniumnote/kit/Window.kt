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
/** [command] is the primary shortcut modifier, Command on Mac and Control on Windows and Linux. */
data class Key(val name: String, val command: Boolean, val shift: Boolean, val control: Boolean, val alt: Boolean)

interface WindowContent {
    /** Declare the layout and draw it. This can also run to refresh input targets before a frame. */
    fun paint(scene: Scene, bounds: Rect)
    fun key(event: Key): Boolean = false
    fun scroll(at: Pt, by: Pt) {}
    /** Called after ending text input and cancelling gestures. A session end can still be withdrawn. */
    fun mayClose(reason: CloseReason): Boolean = true
    fun closed() {}
}

/** Call on the main thread. The system event loop runs until this window closes. */
expect fun runWindow(options: WindowOptions, create: (Window) -> WindowContent)

internal interface WindowPeer {
    fun redraw()
    fun edit(token: Int, field: TextField, box: Rect, dark: Boolean): Boolean
    fun place(box: Rect, dark: Boolean)
    fun endEdit(): String?
    fun copy(text: String): Boolean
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
    private val controls = Controls(::redraw)
    private var lastBounds: Rect? = null
    private var targetsDirty = false
    private val fields = linkedMapOf<TextField, Rect>()
    private var editing: TextField? = null
    private var serial = 0
    private var placed: Rect? = null
    private var fieldDark = false
    private var scale = 1.0
    val isEditing get() = editing != null
    var dark = false
        private set
    var appearance = Appearance.SYSTEM
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val content = create(this)
    init { state = State.OPEN }
    private val open get() = state == State.OPEN

    private fun redraw() { if (open) peer.redraw() }

    /** Request a frame and stop using the previous content's controls for new input. */
    fun invalidate() {
        if (!open) return
        targetsDirty = true
        redraw()
    }
    fun copy(text: String) = open && peer.copy(text)
    fun paste(): String? = if (open) peer.paste() else null
    fun chooseFile(title: String): String? = if (open) peer.chooseFile(title) else null
    fun confirm(message: String, accept: String, cancel: String) =
        (open || state == State.ASKING) && peer.confirm(message, accept, cancel)
    fun requestClose() { if (open) peer.requestClose() }

    internal fun paint(canvas: Canvas, bounds: Rect, density: Double, systemDark: Boolean) {
        // Native modal loops can expose the parent while close approval is still pending.
        if (!open && state != State.ASKING) return
        if (bounds.w <= 0 || bounds.h <= 0) return
        dark = when (appearance) {
            Appearance.SYSTEM -> systemDark
            Appearance.LIGHT -> false
            Appearance.DARK -> true
        }
        val scaleChanged = scale != density
        scale = density
        lastBounds = bounds
        layout(canvas, bounds)
        val owner = editing ?: return
        val box = fields[owner] ?: return finishText()
        if (box != placed || fieldDark != dark || scaleChanged) {
            placed = box
            fieldDark = dark
            peer.place(box, dark)
        }
    }

    private fun layout(canvas: Canvas, bounds: Rect) {
        targetsDirty = false
        fields.clear()
        content.paint(controls.scene(canvas, options.colors(dark), scale), bounds)
    }

    private fun refreshTargets() {
        if (targetsDirty) layout(LayoutCanvas, lastBounds ?: return)
    }

    /** Register the field for this frame. Registration order also defines Tab navigation. */
    fun field(scene: Scene, field: TextField, box: Rect) {
        val visible = scene.fieldBounds(box) ?: return
        fields[field] = visible
        if (field === editing) return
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

    fun focus(field: TextField) {
        if (!open || field === editing) return
        refreshTargets()
        if (field !in fields) return
        finishText()
        if (!open || editing != null) return
        refreshTargets()
        val box = fields[field] ?: return
        editing = field
        placed = box
        fieldDark = dark
        if (!peer.edit(++serial, field, box, dark)) {
            editing = null
            placed = null
        }
        invalidate()
    }

    internal fun changed(token: Int, text: String) {
        if (open && serial == token && editing?.update(text) == true) invalidate()
    }

    /** Commit the current editor before replacing content. Safe to call again from a change callback. */
    fun finishText() {
        val field = editing ?: return
        // Detaching a system editor can synchronously notify us or start another edit.
        editing = null
        placed = null
        peer.endEdit()?.let(field::update)
        invalidate()
    }

    internal fun press(at: Pt) {
        if (!open) return
        if (placed?.contains(at) != true) finishText()
        if (!open) return
        refreshTargets()
        controls.press(at)
    }
    internal fun move(at: Pt) {
        if (!open) return
        if (!controls.pressed) refreshTargets()
        controls.move(at)
    }
    internal fun release(at: Pt) {
        if (!open) return
        refreshTargets()
        controls.release(at)
    }
    fun cancelPointer() = controls.cancel()
    internal fun scroll(at: Pt, delta: Pt, steps: Boolean) {
        if (open) content.scroll(at, if (steps) delta * 36.0 else delta)
    }

    internal fun key(event: Key, composing: Boolean): Boolean {
        if (!open || composing) return false
        if (event.name == "tab" && !event.command && !event.alt) {
            refreshTargets()
            if (fields.isEmpty()) return content.key(event)
            val list = fields.keys.toList()
            val current = list.indexOf(editing)
            val next = if (current == -1 && event.shift) list.lastIndex
                       else (current + if (event.shift) -1 else 1).mod(list.size)
            focus(list[next])
            return true
        }
        val field = editing
        if (field != null) {
            if (event.name == "escape" || event.name == "enter" && (event.command || !field.multiline)) {
                finishText()
                return true
            }
            if (!event.command || event.name in setOf("a", "c", "x", "v", "z", "y")) return false
        }
        if (event.name == "escape" && controls.pressed) {
            controls.cancel()
            return true
        }
        return content.key(event)
    }

    internal fun mayClose(reason: CloseReason): Boolean {
        when (state) {
            State.STARTING, State.CLOSED, State.ASKING -> return false
            State.ACCEPTED -> return true
            State.OPEN -> state = State.ASKING
        }
        try {
            finishText()
            controls.cancel()
            if (!content.mayClose(reason)) return false
            // A Windows session-end query may be cancelled by another application.
            if (reason != CloseReason.SESSION_END) state = State.ACCEPTED
            return true
        } finally {
            if (state == State.ASKING) {
                state = State.OPEN
                invalidate()
            }
        }
    }

    internal fun closed() {
        if (state == State.CLOSED) return
        state = State.CLOSED
        controls.cancel()
        fields.clear()
        editing = null
        content.closed()
    }
}
