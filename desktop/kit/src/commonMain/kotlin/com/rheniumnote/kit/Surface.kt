package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Pt
import com.rheniumnote.core.geometry.Rect
import com.rheniumnote.core.model.Rgba

/** A system editor keeps its selection and undo history when the field moves or changes appearance. */
data class FieldStyle(val dark: Boolean, val background: Rgba, val foreground: Rgba, val selectAll: Boolean = false)

/** Native services for one view in an existing window. All boxes use local logical coordinates. */
interface SurfacePeer {
    fun redraw()
    fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean
    fun place(box: Rect, style: FieldStyle)
    fun showEditor(visible: Boolean) {}
    /** Complete any composition, detach the editor and return its final value. */
    fun endEdit(): String?
    fun copy(text: String): Boolean
}

/** The content handles gestures outside controls, including passive hits such as selectable text. */
interface SurfaceContent {
    fun activate(hit: Hit) = hit.run()
    fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) {}
    fun drag(at: Pt) {}
    fun release(at: Pt) {}
    fun cancel() {}
    fun blur() {}
    fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {}
    fun key(event: Key): Boolean = false
    fun keyUp(event: Key) {}
}

/**
 * A single event and editing lifetime, shared by standalone windows and embedded native views.
 * Run on the UI thread. The host supplies the drawing context only for the duration of [frame].
 */
class Surface internal constructor(private val peer: SurfacePeer) {
    constructor(peer: SurfacePeer, content: SurfaceContent) : this(peer) { attach(content) }

    private lateinit var content: SurfaceContent
    internal fun attach(content: SurfaceContent) {
        check(!this::content.isInitialized)
        this.content = content
    }

    private data class Placement(val box: Rect, val style: FieldStyle, val density: Double)

    init { MainLoop.start() }

    private val controls = Controls(::redraw)
    private val timers = mutableSetOf<ViewTimer>()
    private val fields = linkedMapOf<TextField, Placement>()
    private var density = 1.0
    private var placed: Placement? = null
    private var cover: Rect? = null
    private var obscured = false
    private var serial = 0
    private enum class Button { PRIMARY, MIDDLE }
    private var down: Button? = null
    val pressed get() = down != null
    /** Captured control, or null for a document gesture or an idle pointer. */
    val pressedId get() = controls.pressedId
    val targets: List<Hit> get() = controls.targets
    /** The requested field may still be waiting for its first frame. */
    var focused: TextField? = null
        private set
    val editing get() = if (placed != null) focused else null
    var closed = false
        private set

    // Only a standalone window can safely recompute its hit list without rendering a real frame.
    internal var relayout: (() -> Unit)? = null
    internal var acceptingInput = true
    private var dirty = false
    private val open get() = !closed && acceptingInput
    private fun redraw() { if (open) peer.redraw() }

    fun invalidate() {
        if (!open) return
        dirty = true
        redraw()
    }

    fun copy(text: String) = open && peer.copy(text)

    /** Post UI-only work from any thread. The callback is discarded if the view has closed. */
    fun post(work: () -> Unit) = MainLoop.post { if (!closed) work() }

    /** One-shot UI timer owned by this view. Closing the view cancels all outstanding timers. */
    fun after(milliseconds: Int, work: () -> Unit): Cancellation {
        require(milliseconds >= 0)
        if (closed) return Cancellation {}
        val timer = ViewTimer(timers, work)
        timer.schedule(milliseconds)
        timers += timer
        return timer
    }

    /** Replace the hit list while retaining any current gesture. Never retains the drawing callback. */
    fun frame(density: Double, draw: (MutableList<Hit>, String?, String?) -> Unit) {
        if (closed) return
        this.density = density
        layout(draw)
        if (open) arrange()
    }

    internal fun layout(draw: (MutableList<Hit>, String?, String?) -> Unit) {
        dirty = false
        fields.clear()
        controls.begin(draw)
    }

    private fun refresh() { if (dirty) relayout?.invoke() }

    /** Register a field for this frame, in Tab order. Returns the visible part of its box. */
    fun field(scene: Scene, field: TextField, box: Rect, style: FieldStyle): Rect? {
        val visible = scene.fieldBounds(field, box, focused === field) ?: return null
        fields[field] = Placement(visible, style, density)
        return visible
    }

    /** Focus a field. Embedded content can request focus before the next frame declares its box. */
    fun focus(field: TextField) = focus(field, null)

    /** Attach immediately using known view-local bounds, before the next frame registers this field. */
    fun focus(field: TextField, box: Rect, style: FieldStyle) {
        val initial = if (box.w > 0 && box.h > 0) Placement(box, style, density) else null
        focus(field, initial)
    }

    private fun focus(field: TextField, initial: Placement?) {
        if (!open) return
        if (focused === field) {
            if (initial != null && placed == null) arrange(initial)
            return
        }
        refresh()
        if (relayout != null && field !in fields) return
        finishText()
        if (!open || focused != null) return
        refresh()
        if (relayout != null && field !in fields) return
        focused = field
        if (initial != null || field in fields) arrange(initial)
        invalidate()
    }

    private fun arrange(initial: Placement? = null) {
        val owner = focused ?: return
        val next = initial ?: fields[owner] ?: return finishText()
        val old = placed
        if (next == old) return
        placed = next
        if (old == null) {
            val token = ++serial
            if (!peer.edit(token, owner, next.box, next.style)) {
                if (serial == token && focused === owner) {
                    placed = null
                    finishText()
                }
                return
            }
        } else peer.place(next.box, next.style)
        updateVisibility()
    }

    /** The native view's origin moved without changing the layout inside it. */
    fun reposition() {
        if (open) placed?.let { peer.place(it.box, it.style) }
    }

    fun cover(area: Rect?) {
        if (closed) return
        cover = area
        updateVisibility()
    }

    private fun updateVisibility() {
        val box = placed?.box ?: return
        val hidden = cover?.intersects(box) == true
        if (hidden == obscured) return
        obscured = hidden
        peer.showEditor(!hidden)
    }

    fun resume() {
        if (open && !obscured && editing != null) peer.showEditor(true)
    }

    /** Only the current native editor may report confirmed text. */
    fun changed(token: Int, text: String) {
        if (open && serial == token && editing?.update(text) == true) invalidate()
    }

    fun finishText() {
        val field = focused ?: return
        val attached = placed != null
        // Detaching the native editor may synchronously send text, focus and close notifications.
        focused = null
        placed = null
        obscured = false
        if (attached) peer.endEdit()?.let(field::update)
        field.onEnd()
        invalidate()
    }

    fun press(at: Pt, clicks: Int = 1, shift: Boolean = false, middle: Boolean = false) {
        if (!open) return
        if (pressed) cancelPointer()
        refresh()
        val hit = if (middle) null else targets.hitAt(at)
        val gesture = hit == null || hit.passive
        // A button can disappear or move when an editor ends. Resolve it on release first.
        if (gesture || hit?.track != null) finishText()
        if (!open) return
        down = if (middle) Button.MIDDLE else Button.PRIMARY
        if (gesture) content.press(at, clicks, shift, middle, hit) else controls.press(at)
    }

    fun move(at: Pt) {
        if (!open) return
        if (pressed && !controls.pressed) return content.drag(at)
        if (!pressed) refresh()
        controls.move(at)
    }

    fun release(at: Pt, middle: Boolean = false) {
        if (!open || down != (if (middle) Button.MIDDLE else Button.PRIMARY)) return
        down = null
        if (!controls.pressed) return content.release(at)
        refresh()
        controls.release(at) { hit ->
            finishText()
            if (open) content.activate(hit)
        }
    }

    fun cancelPointer() {
        val raw = pressed && !controls.pressed
        down = null
        controls.cancel()
        if (raw) content.cancel()
    }

    /** A focus transfer to our own text editor is not a blur. */
    fun blur() {
        if (!open) return
        cancelPointer()
        content.blur()
    }

    /** Smooth deltas are logical units. Discrete wheel events use the same step on every platform. */
    fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean = false, steps: Boolean = false) {
        val unit = if (steps) 36.0 else 1.0
        if (open) content.wheel(at, dx * unit, dy * unit, zoom)
    }

    fun key(event: Key, composing: Boolean = false): Boolean {
        if (!open || composing) return false
        if (event.name == "escape" && pressed) {
            cancelPointer()
            return true
        }
        val field = focused
        if (event.name == "tab" && !event.command && !event.alt && (field != null || relayout != null)) {
            // An embedded editor may already have focus before its first frame replaces the old Tab order.
            if (field != null && relayout == null && field !in fields) return placed == null || !field.multiline
            refresh()
            if (fields.size == 1 && field != null && field in fields) return !field.multiline
            if (fields.isEmpty() && field != null && relayout != null) {
                finishText()
                return true
            }
            if (fields.isNotEmpty()) {
                val list = fields.keys.toList()
                val current = list.indexOf(field)
                val next = if (current == -1 && event.shift) list.lastIndex
                    else (current + if (event.shift) -1 else 1).mod(list.size)
                focus(list[next])
                return true
            }
        }
        if (field != null) {
            val submit = event.name == "enter" && (event.command || !field.multiline)
            if (event.name == "escape" || submit) {
                finishText()
                if (submit && open && focused == null) field.onSubmit()
                return true
            }
            if (event.name != "f1" && (!event.command || event.name in editingKeys)) return false
        }
        return content.key(event)
    }

    fun keyUp(event: Key) { if (open) content.keyUp(event) }

    /** Detach before destroying the native view. All subsequent input is ignored. */
    fun close() {
        if (closed) return
        closed = true
        timers.toList().forEach { it.cancel() }
        cancelPointer()
        finishText()
        relayout = null
        fields.clear()
        controls.targets.clear()
    }

    private companion object {
        val editingKeys = setOf("a", "c", "x", "v", "z", "y")
    }
}
