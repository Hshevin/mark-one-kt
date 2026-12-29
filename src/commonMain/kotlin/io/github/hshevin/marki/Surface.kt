package io.github.hshevin.marki

/** A system editor keeps its selection and undo history when the field moves or changes appearance. */
data class FieldStyle(val dark: Boolean, val background: Rgba, val foreground: Rgba, val selectAll: Boolean = false)

/** Native services for one view in an existing window. All boxes use local logical coordinates. */
interface SurfacePeer {
    val composing: Boolean get() = false
    fun semanticsChanged(old: Semantics, next: Semantics) {}
    fun detachSemantics() {}
    fun redraw()
    /** Request a logical update. Hosts without retained pixels keep their existing full redraw. */
    fun redrawArea(area: Rect) = redraw()
    fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean
    fun place(box: Rect, style: FieldStyle)
    fun showEditor(visible: Boolean) {}
    /** Select the live editor's contents without replacing it or changing the model. */
    fun selectAllText() {}
    /** Complete any composition, detach the editor and return its final value. */
    fun endEdit(): String?
    fun copy(text: String): Boolean
}

/** The content handles gestures outside controls, including passive hits such as selectable text. */
interface SurfaceContent {
    fun activate(hit: Hit) = hit.run()
    /** Request a context menu at a local point. Return true if handled. A blank area has no [hit]. */
    fun context(at: Pt, hit: Hit?): Boolean = false
    fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) {}
    fun drag(at: Pt) {}
    fun release(at: Pt) {}
    fun cancel() {}
    fun blur() {}
    fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {}
    /** Handle Enter or Escape for the focused field, even before its first embedded frame.
     * Return true to take responsibility for ending or continuing the edit. */
    fun fieldKey(field: TextField, event: Key): Boolean = false
    fun key(event: Key): Boolean = false
    fun keyUp(event: Key) {}
}

/**
 * A single event and editing lifetime, shared by standalone windows and embedded native views.
 * Run on the UI thread. The host supplies the drawing context only for the duration of [frame].
 */
class Surface internal constructor(private val peer: SurfacePeer) : AccessibilitySource {
    constructor(peer: SurfacePeer, content: SurfaceContent) : this(peer) { attach(content) }

    private lateinit var content: SurfaceContent
    internal fun attach(content: SurfaceContent) {
        check(!this::content.isInitialized)
        this.content = content
    }

    private data class Placement(
        val box: Rect, val style: FieldStyle, val density: Double, val id: String,
        val owner: InputOwner? = null, val subject: String? = null,
    )

    init { MainLoop.start() }

    val frameRecovery = FrameRecovery(this)
    private val updates = SurfaceUpdates(this, peer)
    internal val versions get() = updates.versions
    private val controls = Controls(updates::controlRedraw, updates::feedback)
    private val access = SurfaceAccess(this, controls, peer)
    private val hint = Hint(this)
    internal val regions = SurfaceRegions(this)
    internal val hasModal get() = access.modal
    internal val modalInput get() = access.modalOwner
    internal fun inputOwner(serial: Long) = controls.target(serial, Act.FOCUS)?.owner
    private var drawing = false
    private var retireAfterDraw = false
    private val timers = mutableSetOf<ViewTimer>()
    internal val frames get() = updates.frames
    private var closeHandlers: MutableSet<() -> Unit>? = null
    private val fields = linkedMapOf<TextField, Placement>()
    private var density = 1.0
    private var placed: Placement? = null
    private var selectOnAttach = false
    private var cover: Rect? = null
    // Declared but temporarily under a higher layer. Keep its editor, not its hit, Tab stop or actions.
    private var coveredField: TextField? = null
    private var coveredOwner: InputOwner? = null
    private var obscured = false
    private var serial = 0
    private enum class Button { PRIMARY, MIDDLE }
    private var down: Button? = null
    private var waitingForLayout = false
    private var inContext = false
    val pressed get() = down != null
    /** Captured control, or null for a document gesture or an idle pointer. */
    val pressedId get() = controls.pressedId
    val targets: List<Hit> get() = controls.targets
    /** The requested field may still be waiting for its first frame. */
    var focused: TextField?
        get() = request?.field
        private set(value) { request = value?.let(::EditRequest) }
    internal class EditRequest(val field: TextField) {
        var transient = false
    }
    private var request: EditRequest? = null
    internal fun requestFor(field: TextField) = request?.takeIf { it.field === field }
    val editing get() = if (placed != null) focused else null
    /** Last placement in this surface's logical coordinates, including any Scene offsets and clip. */
    internal val editingBounds: Rect? get() = placed?.box
    internal val editingId: String? get() = placed?.id
    var closed = false
        private set

    /**
     * Optional synchronous display request for input between frames. Acquire a fresh context
     * and finish [frame] before returning, or do nothing. Never save a prior frame's draw
     * lambda or canvas. Hover and invalidation alone never call this function.
     */
    var refreshForInput: (() -> Unit)?
        get() = updates.display
        set(value) { updates.display = value }
    internal var nativeCallbacks: Boolean
        get() = updates.nativeCallbacks
        set(value) { updates.nativeCallbacks = value }
    private var navigate: Boolean? = null

    /** Enable F6 control navigation and field traversal from an idle view. A standalone
     * window opts in by default. An embedding application chooses which keys to forward. */
    var keyboardNavigation: Boolean
        get() = navigate ?: (relayout != null)
        set(value) {
            if (closed) return
            navigate = value
            if (value) access.enable() else access.stopNavigation()
        }

    // A host that owns a measurement canvas can supply a cheap layout-only driver.
    internal var relayout: (() -> Unit)?
        get() = updates.measure
        set(value) { updates.measure = value }
    internal var acceptingInput = true
    internal val inputCovered get() = access.coveredByHost
    internal val previewConflict get() = controls.previewTrack && !controls.previewChange
    internal val staleBindings get() = versions.staleBindings
    internal val staleModel get() = versions.staleModel
    internal val open get() = !closed && acceptingInput && !frameRecovery.failed
    internal val canAct get() = open && !drawing && !updates.refreshing
    internal val needsFrame get() = versions.needsLayout
    internal var nativeViews: NativeViews? = null
        private set
    internal fun installNativeViews(create: () -> NativeContainer?) {
        check(!closed)
        nativeViews?.clear()
        nativeViews = NativeViews(this, create)
    }
    internal val lastPaint get() = updates.paint.last
    internal fun redraw() = updates.redraw()
    internal fun invalidateContent() = updates.contentChanged()

    override val semantics get() = access.snapshot
    /** Live keyboard/reader focus for visual feedback during paint, before publishing this frame. */
    internal val focusedNode: SemanticNode?
        get() {
            val serial = controls.focusedSerial ?: return null
            return semantics.nodes.firstOrNull { it.serial == serial }
        }
    internal val focusedControlId: String? get() = focusedNode?.info?.id
    override fun enableSemantics() = access.enable()
    override fun perform(serial: Long, act: Act, text: String?) =
        updates.changing(null) { access.perform(serial, act, text) }
    internal fun performInRegion(serial: Long, act: Act, text: String?, active: () -> Boolean) =
        updates.changing(null) { access.perform(serial, act, text, active) }

    /** Wrap the live scene inside [frame]. Snapshots and background renders must skip this call. */
    fun describe(scene: Scene, bounds: Rect, draw: () -> Unit) {
        val previous = scene.nativeSurface
        scene.nativeSurface = this
        try {
            updates.paint.describe(scene, bounds) {
                access.describe(scene, bounds, draw)
                hint.paint(scene, bounds)
            }
        } finally { scene.nativeSurface = previous }
    }

    /** A modal panel drawn in the same native view supplies its own local coordinates. */
    fun overlay(panel: Controls?, origin: Pt = Pt.ZERO) {
        nativeViews?.external(panel != null)
        access.overlay(panel, origin)
    }
    /** Registered in the current layout, or the focused field temporarily covered by another
     * layer. Does not imply visibility, accessibility or editability. A modal clears both. */
    internal fun declares(field: TextField) = field in fields || coveredField === field

    internal fun clearFields() {
        fields.clear()
        coveredField = null
        coveredOwner = null
    }

    internal fun inputCheckpoint(): () -> Unit {
        val previous = if (fields.isEmpty()) null else fields.toMap()
        val covered = coveredField
        val owner = coveredOwner
        val receivers = regions.checkpoint
        val restoreModal = access.modalCheckpoint()
        val restoreChildren = nativeViews?.checkpoint()
        return {
            if (!closed) {
                fields.clear()
                if (previous != null) fields.putAll(previous)
                coveredField = covered
                coveredOwner = owner
                restoreChildren?.invoke()
                regions.rollback(receivers)
                restoreModal()
            }
        }
    }
    /** Committing an editor can synchronously replace the button, page, or modal. */
    internal fun afterEditing(hit: Hit, current: () -> Hit?): Hit? {
        val command = hit.submission
        if (command != null) return hit.takeIf { request === command && !peer.composing && canAct && hit.owner?.live != false }
        if (request == null) return hit.takeIf { canAct && hit.owner?.live != false }
        val token = serial
        val modal = access.modal
        val modalOwner = access.modalOwner
        finishText()
        fun valid() = canAct && token == serial && request == null && hit.owner?.live != false &&
            modal == access.modal && modalOwner === access.modalOwner && !access.coveredByHost
        if (!valid()) return null
        if (!staleModel && hit in targets) return hit
        if (!refreshActions() || !valid()) return null
        return current()?.takeIf(hit::matchesButton)
    }

    internal fun activate(hit: Hit) {
        if (open && hit.owner?.live != false) updates.changing(hit.at) {
            regions.select(hit.owner)
            content.activate(hit)
            invalidateContent()
        }
    }

    internal fun refreshActions() = updates.refresh()

    internal fun retireInputs() {
        if (closed) return
        if (drawing) {
            retireAfterDraw = true
            return
        }
        retireAfterDraw = false
        regions.retire()
        controls.retireInputs()
        fields.entries.removeAll { it.value.owner?.live == false }
        val retiredCover = coveredOwner?.live == false
        val previous = serial
        if (retiredCover) {
            coveredField = null
            coveredOwner = null
        }
        try {
            access.retireInputs()
            if (controls.retiredPress) cancelPointer()
        } finally {
            try {
                // Reusing a TextField in a new mount cannot transfer the old native edit token.
                if (placed?.owner?.live == false || retiredCover && serial == previous) finishText()
            } finally { nativeViews?.retireInputs() }
        }
    }

    /** A change to the model may make every input target stale. Use [nextFrame] for animation. */
    fun invalidate() {
        if (drawing) updates.warnWhileDrawing()
        updates.invalidate()
    }

    /** Include both the old and new logical bounds. Requests in one turn are merged. */
    fun invalidateArea(area: Rect) = updates.changed(area, checkLayout = false)

    internal fun observedValueChanged(area: Rect?, compareInk: Boolean) {
        if (frameRecovery.modelChanged()) updates.changed(null, checkLayout = false)
        else invalidateObserved(area, compareInk)
    }

    internal fun invalidateObserved() = invalidateObserved(null)
    internal fun invalidateObserved(area: Rect?, compareInk: Boolean = false) =
        updates.changed(area, checkLayout = true, compareInk = compareInk)

    internal fun repaintNativeChild() = updates.repaint()
    internal fun expandDamage(area: Rect? = null) = updates.paint.expand(area)
    internal fun flushRedraw() = updates.flush()

    internal fun whenClosed(release: () -> Unit): Cancellation {
        if (closed) {
            release()
            return Cancellation {}
        }
        val handlers = closeHandlers ?: mutableSetOf<() -> Unit>().also { closeHandlers = it }
        handlers += release
        return Cancellation { handlers.remove(release) }
    }

    /** Share one native tick across regions. Removing the final requester stops it immediately. */
    fun nextFrame(ready: () -> Unit): Cancellation = frames.next(ready)

    internal fun installFrameClock(clock: FrameClock) = frames.install(clock)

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
        if (closed || frameRecovery.failed) return
        val version = updates.beginFrame()
        this.density = density
        var success = false
        try {
            layout(draw)
            if (open) arrange()
            if (open) nativeViews?.commit()
            if (open) access.frameReady()
            success = open
        } finally {
            updates.endFrame(version, success)
            if (success && updates.paint.complete) frameRecovery.frameCompleted()
        }
    }

    /** Retained host variant. [repaint] is the actual, possibly enlarged native update rectangle
     * in logical surface coordinates. Pass null on first paint, buffer loss or an unretained target.
     * Keep all interaction and drawing declarations inside [describe], including an opaque base. */
    fun frameRetained(density: Double, repaint: Rect?, draw: (MutableList<Hit>, String?, String?) -> Unit) =
        exposing(repaint) { frame(density, draw) }

    internal fun exposing(area: Rect?, draw: () -> Unit) = updates.paint.exposing(area, true, draw)

    internal fun exposing(area: Rect?, rectangular: Boolean, draw: () -> Unit) =
        updates.paint.exposing(area, rectangular, draw)

    internal fun unwritableExposure() = updates.unwritable()

    internal fun layout(draw: (MutableList<Hit>, String?, String?) -> Unit) {
        val start = versions.requested
        nativeViews?.begin()
        clearFields()
        drawing = true
        access.beginFrame()
        regions.begin()
        try {
            controls.begin(draw)
            regions.finish(true)
            versions.layoutCompleted(start)
        } catch (failure: Throwable) {
            // A declaration can fail after publishing some input and field registrations.
            // Revoke those immediately. The previous placements remain mounted until recovery.
            regions.finish(false)
            updates.abandon()
            controls.invalidateSemantics()
            controls.targets.clear()
            access.cancelPending()
            clearFields()
            nativeViews?.begin()
            throw failure
        } finally {
            drawing = false
            // An explicit unmount survives a later sibling's failed declaration.
            if (retireAfterDraw) retireInputs()
        }
        access.endFrame()
    }

    /** Quarantine the affected surface only. Do not send partial registrations, finish
     * an IME draft or run a button action while unwinding a native paint. */
    internal fun rejectFrame(failure: Exception) {
        updates.abandon()
        clearFields()
        failure.cleanUp { cancelPointer() }
        failure.cleanUp { controls.clear() }
        failure.cleanUp { access.rejectFrame() }
        failure.cleanUp { nativeViews?.rejectFrame() }
        failure.cleanUp { updateVisibility() }
    }

    /** Register a field for this frame, in Tab order. Returns the visible part of its box. */
    fun field(scene: Scene, field: TextField, box: Rect, style: FieldStyle): Rect? =
        namedField(scene, field, box, style, field.id)

    internal fun namedField(scene: Scene, field: TextField, box: Rect, style: FieldStyle, id: String): Rect? {
        if (scene.fieldCovered(box)) {
            if (scene.acceptsInput && focused === field) {
                coveredField = field
                coveredOwner = scene.inputOwner
            }
            return null
        }
        val visible = scene.fieldBounds(field, box, focused === field, focused === field && cover == null, id) ?: return null
        if (scene.acceptsInput) {
            fields[field] = Placement(visible, style, density, id, scene.inputOwner, scene.scoped(null))
            if (field === focused) scene.paintTrace?.placement(visible)
        }
        return visible
    }

    /** Focus a field. Embedded content can request focus before the next frame declares its box. */
    fun focus(field: TextField) = focus(field, null)

    /** Request selection once, including when the field is already being edited. */
    fun focus(field: TextField, selectAll: Boolean) = focus(field, null, selectAll)

    /** Attach immediately using known view-local bounds, before the next frame registers this field. */
    fun focus(field: TextField, box: Rect, style: FieldStyle) {
        val initial = if (box.w > 0 && box.h > 0) Placement(box, style, density, field.id) else null
        focus(field, initial)
    }

    private fun canFocus(field: TextField, selectAll: Boolean): Boolean {
        if (selectAll && peer.composing) return false
        updates.measureIfNeeded()
        // Scene.modal() clears earlier registrations. Only its own fields remain.
        // A separate host overlay owns input outside this scene.
        if (!open || (relayout != null || access.modal) && field !in fields) return false
        return !selectAll || !access.coveredByHost
    }

    internal fun focusFromReader(field: TextField, active: (() -> Boolean)?) = focus(field, null, active = active)

    private fun focus(
        field: TextField, initial: Placement?, selectAll: Boolean = false, active: (() -> Boolean)? = null,
    ) {
        if (!open) return
        // Keep an already published target distinct from a new, pre-layout focus request.
        // Ending another edit can synchronously unmount the page selected by Tab or a reader.
        // An explicit, host-positioned editor may have been present only because its
        // previous session was focused. A new programmatic request owns its own rectangle.
        val previous = fields[field]?.takeUnless {
            initial != null && focused == null && it.owner == null && relayout == null &&
                !access.modal && !access.coveredByHost
        }
        val requested = previous?.owner
        if (previous != null && staleBindings && staleModel && !refreshActions()) return
        if (previous != null && fields[field] == null) return
        if ((focused !== field || selectAll) && !canFocus(field, selectAll)) return
        nativeViews?.releaseFocus()
        if (requested?.live == false) return
        if (focused === field) {
            controls.unfocus()
            if (selectAll && !obscured && field !== coveredField) {
                if (placed == null) selectOnAttach = true else peer.selectAllText()
            }
            if (initial != null && placed == null) arrange(initial)
            return
        }
        finishText()
        if (previous != null && staleModel && !refreshActions()) return
        if (previous != null && fields[field] == null) return
        if (!open || focused != null || !canFocus(field, selectAll) || active?.invoke() == false) return
        access.leave()
        if (active?.invoke() == false || requested?.live == false) return
        // An embedded field already owns commands while waiting for its first placement.
        // A callback can finish and request the very same field again before either is painted.
        serial++
        focused = field
        val session = checkNotNull(request)
        session.transient = previous == null && (initial != null || relayout == null)
        selectOnAttach = selectAll
        if (initial != null || field in fields) arrange(initial)
        if (initial != null && request === session) updates.editorAttached(session)
        updates.focusChanged()
    }

    private fun arrange(initial: Placement? = null) {
        val owner = focused ?: return
        if (owner === coveredField) return updateVisibility()
        val registered = fields[owner]
        val next = when {
            initial == null -> registered ?: return finishText()
            registered == null -> initial
            else -> initial.copy(id = registered.id, owner = registered.owner, subject = registered.subject)
        }
        val old = placed
        if (next == old) return updateVisibility()
        placed = next
        if (old == null) {
            val token = serial
            val style = if (selectOnAttach) next.style.copy(selectAll = true) else next.style
            selectOnAttach = false
            if (!peer.edit(token, owner, next.box, style)) {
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
        if (open) nativeViews?.reposition()
        if (open) placed?.let { peer.place(it.box, it.style) }
    }

    fun cover(area: Rect?) {
        if (closed) return
        cover = area
        nativeViews?.cover(area)
        if (area != null) hint.hide()
        access.cover(area != null)
        updateVisibility()
    }

    private fun updateVisibility() {
        val box = placed?.box ?: return
        val hidden = frameRecovery.failed || coveredField === focused || cover?.intersects(box) == true
        if (hidden == obscured) return
        obscured = hidden
        peer.showEditor(!hidden)
    }

    fun resume() {
        if (open && !obscured && editing != null) peer.showEditor(true)
    }

    /** Only the current native editor may report confirmed text. */
    fun changed(token: Int, text: String) {
        if (open && serial == token && placed?.owner?.live != false) updates.changing(editingBounds) {
            if (editing?.update(text) == true) {
                controls.unfocus()
                invalidateContent()
            }
        }
    }

    fun finishText() {
        val field = focused ?: return
        val attached = placed
        // Detaching the native editor may synchronously send text, focus and close notifications.
        focused = null
        selectOnAttach = false
        coveredField = null
        coveredOwner = null
        placed = null
        obscured = false
        updates.changing(attached?.box) {
            if (attached != null) peer.endEdit()?.let(field::update)
            field.onEnd()
            invalidateContent()
        }
    }

    // A native menu can run a nested event loop. Never enter it twice or reinterpret a blocked
    // Control-click as a primary press against the old layout.
    private val contextBusy get() = !canAct || pressed || inContext || peer.composing
    internal val contextBlocked get() = contextBusy || needsFrame || access.blocksContent

    /** Request a menu without capturing the pointer, activating a control or ending an edit.
     * A dirty embedded view must paint its next frame before a hit can be trusted. */
    fun context(at: Pt): Boolean {
        if (contextBusy || !at.x.isFinite() || !at.y.isFinite()) return false
        if (!refreshActions()) return false
        if (contextBlocked || !obscured && editingBounds?.contains(at) == true) return false
        inContext = true
        try {
            access.cancelPending()
            hint.hide()
            return content.context(at, targets.hitAt(at))
        } finally { inContext = false }
    }

    private fun currentPress(at: Pt): Boolean {
        if (!needsFrame) return true
        val before = targets.hitAt(at)
        val modal = access.modal
        if (!updates.allowPress(targets.isNotEmpty() || access.blocksContent) || modal != access.modal) return false
        val now = targets.hitAt(at)
        // A disappearing hit must not fall through into a document gesture. Equally, a
        // new control cannot take an earlier press on bare content. No old callback runs.
        if (before == null || now == null) return before == null && now == null && !modal
        if (before.subject != now.subject || before.owner !== now.owner || before.owner?.live == false) return false
        // A fresh down can focus the field now in the same editing slot. A release
        // must still match the exact field that received that down.
        if (before.editor != null && now.editor != null && before.at == now.at) return true
        return before.id == now.id && before.role == now.role && before.editor === now.editor &&
            before.submission === now.submission && before.passive == now.passive && (before.track == null) == (now.track == null)
    }

    fun press(at: Pt, clicks: Int = 1, shift: Boolean = false, middle: Boolean = false) {
        if (!canAct) return
        if (pressed) cancelPointer()
        hint.hide()
        access.leave()
        if (!open) return
        if (!currentPress(at)) {
            if (!open) return
            // Pair the ignored down/up even if a valid frame arrives before the release.
            down = if (middle) Button.MIDDLE else Button.PRIMARY
            waitingForLayout = true
            return
        }
        val hit = if (middle) null else targets.hitAt(at)
        if (hit == null && access.modal && access.modalOwner != null) {
            down = if (middle) Button.MIDDLE else Button.PRIMARY
            waitingForLayout = true
            return
        }
        val gesture = hit == null || hit.passive
        // A button can disappear or move when an editor ends. Resolve it on release first.
        if (gesture || hit?.track != null && !hit.keepsEditor) finishText()
        if (!open || hit?.owner?.live == false) return
        down = if (middle) Button.MIDDLE else Button.PRIMARY
        if (gesture) content.press(at, clicks, shift, middle, hit) else controls.press(at)
    }

    fun move(at: Pt) {
        if (!canAct || waitingForLayout) return
        if (pressed && !controls.pressed) return content.drag(at)
        if (!updates.allowHover(pressed, controls.capturedLayer)) return
        val next = controls.hover(at)
        if (!pressed) hint.hover(next)
    }

    fun release(at: Pt, middle: Boolean = false) {
        if (!canAct || down != (if (middle) Button.MIDDLE else Button.PRIMARY)) return
        down = null
        if (waitingForLayout) {
            waitingForLayout = false
            return
        }
        if (!controls.pressed) return content.release(at)
        // A preview can invalidate its own geometry. An independent model change
        // between that preview and release still cancels an unverified capture.
        if (!updates.allowCapture(controls.previewTrack)) return controls.cancel()
        updates.changing(targets.hitAt(at)?.at) {
            controls.release(at) { hit ->
                // The press and release already hit the same button. Ending an editor may
                // collapse a row above it. Rebind by unique identity, never by the old point.
                val next = afterEditing(hit) { targets.singleOrNull(hit::matchesButton) }
                if (next != null) {
                    regions.select(next.owner)
                    content.activate(next)
                    // A standalone surface can resolve a second click before drawing. A bare
                    // embedded Hit keeps its existing contract until the owner invalidates.
                    if (relayout != null) invalidateContent()
                }
            }
        }
    }

    fun cancelPointer() {
        access.cancelPending()
        hint.hide()
        val raw = pressed && !controls.pressed && !waitingForLayout
        down = null
        waitingForLayout = false
        controls.cancel()
        if (raw) content.cancel()
    }

    /** A focus transfer to our own text editor is not a blur. */
    fun blur() {
        if (!open) return
        cancelPointer()
        access.leave()
        regions.blur()
        content.blur()
    }

    /** Smooth deltas are logical units. Discrete wheel events use the same step on every platform. */
    fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean = false, steps: Boolean = false) {
        access.cancelPending()
        hint.hide()
        val unit = if (steps) 36.0 else 1.0
        if (!canAct) return
        val modal = access.modal
        if (!zoom && staleBindings && !refreshActions() && (targets.isNotEmpty() || access.blocksContent)) return
        if (modal && !access.modal) return
        if (canAct) regions.wheel(at, dx * unit, dy * unit, zoom, content)
    }

    // F6 navigation releases the visual ring on the first arrow. Keep the serial for
    // this dispatch only, so a layout can validate the original target before handoff.
    private var keyOrigin: Long? = null
    internal val keyFocus get() = keyOrigin ?: controls.focusedSerial
    internal val keyFocusVersion get() = controls.focusVersion

    fun key(event: Key, composing: Boolean = false): Boolean = updates.changing(editingBounds) {
        val previous = keyOrigin
        keyOrigin = controls.focusedSerial
        try { dispatchKey(event, composing) } finally { keyOrigin = previous }
    }

    private fun dispatchKey(event: Key, composing: Boolean): Boolean {
        if (!canAct || composing || peer.composing) return false
        if (nativeViews?.focused == true) {
            if (event.name != "f6" || !keyboardNavigation) return false
            nativeViews?.releaseFocus()
        }
        access.cancelPending()
        hint.hide()
        if (event.name == "escape" && pressed) {
            cancelPointer()
            return true
        }
        val fieldCommand = event.name == "enter" || event.name == "escape"
        val tab = event.name == "tab" && !event.command && !event.alt
        val modal = access.modal
        if (modal || fieldCommand && focused != null || tab && keyboardNavigation) {
            val editor = focused
            val token = serial
            val ready = refreshActions()
            if (fieldCommand && editor != null && (editor !== focused || token != serial)) return true
            if (modal && !access.modal && !event.command && !event.control && !event.alt) {
                // The menu may already have closed in its action and started cancellable
                // work. Only a plain Escape can reach the now-current content. Do not
                // replay activation or navigation against what was behind the menu.
                if (event.name == "escape" && !event.shift && ready && !peer.composing &&
                    editor == null && focused == null && !access.coveredByHost) return content.key(event)
                if (fieldCommand && editor != null && editor !in fields) finishText()
                return true
            }
            if (!open || access.coveredByHost) return false
            // Menus keep their own keys. A field declared by the top layer uses the same
            // editor, field commands and Tab order as any other field.
            if (access.modal && focused !in fields && !(tab && fields.isNotEmpty()) &&
                (!access.navigable || fieldCommand && focused != null)) return regions.key(event, content)
            if (obscured && !tab) return false
        }
        if (access.navigable && access.key(event)) return true
        val field = focused
        if (tab && (field != null || keyboardNavigation || access.modal)) {
            // An embedded editor may already have focus before its first frame replaces the old Tab order.
            if (field != null && field !== coveredField && relayout == null && (staleBindings || field !in fields))
                return placed == null || !field.multiline
            if (staleBindings && !refreshActions()) return field != null || access.modal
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
        if (field != null && field !== coveredField) {
            val owner = fields[field]?.owner ?: placed?.owner
            if (fieldCommand) {
                // An embedded host may replace this already mounted editor in its next
                // frame. Preserve first-paint commands and IME/multiline editing.
                if (event.name == "enter" && staleModel && field in fields &&
                    (event.command || !field.multiline)) return true
                if (relayout != null && field !in fields) {
                    finishText()
                    return true
                }
                val token = serial
                if (regions.fieldKey(field, owner, event, content)) return true
                // The callback may have closed the view or installed a new editor, even for the same field.
                if (!open || focused !== field || token != serial) return true
            }
            val accepted = event.name == "enter" && (event.command || !field.multiline)
            if (event.name == "escape" || accepted) {
                if (accepted) request?.let(::submit) else finishText()
                return true
            }
            if (event.name != "f1" && (!event.command || event.name in editingKeys)) return false
        }
        return regions.key(event, content)
    }

    /** A submit belongs to the editing session that accepted it. The final text and
     * onEnd may invalidate the layout, synchronously retire this owner or open another edit. */
    internal fun submit(action: EditRequest) {
        if (!canAct || request !== action || peer.composing || access.coveredByHost) return
        val field = action.field
        val original = fields[field]
        if (original != null && staleModel) return
        val owner = original?.owner ?: placed?.owner
        val token = serial
        val modal = access.modal
        val modalOwner = access.modalOwner
        fun valid() = canAct && serial == token && request == null && owner?.live != false &&
            !access.coveredByHost && access.modal == modal && access.modalOwner === modalOwner
        finishText()
        if (!valid()) return
        if (original != null) {
            if (staleModel && !refreshActions() || !valid()) return
            val next = fields[field]
            if (next == null) {
                // A host may declare a temporary editor only while it owns focus.
                if (!action.transient || owner != null || fields.values.any { it.id == original.id }) return
            } else if (next.owner !== owner || next.id != original.id || next.subject != original.subject) return
        }
        field.onSubmit()
    }

    fun keyUp(event: Key) { if (canAct) content.keyUp(event) }

    /** Detach before destroying the native view. All subsequent input is ignored. */
    fun close() {
        if (closed) return
        closed = true
        try {
            frames.close()
            timers.toList().forEach { it.cancel() }
            cancelPointer()
            finishText()
        } finally {
            frameRecovery.onFailure = null
            regions.close()
            updates.close()
            clearFields()
            val handlers = closeHandlers?.toList()
            closeHandlers?.clear()
            closeHandlers = null
            val children = nativeViews
            nativeViews = null
            try { children?.clear() } finally {
                try { handlers?.forEach { it() } } finally { access.close() }
            }
        }
    }

    private companion object {
        val editingKeys = setOf("a", "c", "x", "v", "z", "y")
    }
}
