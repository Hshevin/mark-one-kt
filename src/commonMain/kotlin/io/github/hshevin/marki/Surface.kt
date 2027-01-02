package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/** A system editor keeps its selection and undo history when the field moves or changes appearance. */
data class FieldStyle(val dark: Boolean, val background: Rgba, val foreground: Rgba, val selectAll: Boolean = false)

/** Native services for one view in an existing window. All boxes use local logical coordinates. */
interface SurfacePeer {
    val composing: Boolean get() = false
    fun startFileDrag(paths: List<String>, image: RasterImage?, ended: (Boolean) -> Unit): Boolean = false
    fun semanticsChanged(old: Semantics, next: Semantics) {}
    fun detachSemantics() {}
    fun redraw()
    /** Request a logical update. Hosts without retained pixels keep their existing full redraw. */
    fun redrawArea(area: Rect) = redraw()
    fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean
    fun place(box: Rect, style: FieldStyle)
    /** Update an attached editor without resetting its selection, composition or undo history. */
    fun editorLabelChanged(label: String) {}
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

    internal var languageChanged: (() -> Unit)? = null
    private lateinit var content: SurfaceContent
    internal fun attach(content: SurfaceContent) {
        check(!this::content.isInitialized)
        this.content = content
        MarkILocale.attach(this)
    }

    init { MainLoop.start() }

    val frameRecovery = FrameRecovery(this)
    private val updates = SurfaceUpdates(this, peer)
    internal val versions get() = updates.versions
    private val controls = Controls(updates::controlRedraw, updates::feedback)
    internal val access = SurfaceAccess(this, controls, peer)
    internal val traversal = SurfaceTraversal(this, controls, peer)
    private val hint = Hint(this)
    internal val cursor = ResizeCursor(this, controls)
    internal val files = FileDrop(this)
    internal fun fileFeedback(area: Rect) = updates.feedback(area)
    internal val regions = SurfaceRegions(this)
    internal val controlTable = ControlTable(regions, controls)
    internal val hasModal get() = traversal.modal
    internal val modalInput get() = traversal.modalOwner
    internal fun inputOwner(serial: Long) = controls.target(serial, Act.FOCUS)?.owner
    private var drawing = false
    private var results: LayoutResults? = null

    /** A mounted region must survive a later sibling failing or being withdrawn. */
    @FrameworkApi
    fun onLayoutResult(action: (Boolean) -> Unit): Boolean {
        if (!drawing || closed) return false
        val batch = results ?: LayoutResults().also { results = it }
        batch.add(action)
        return true
    }

    private inline fun layoutPass(collect: () -> Unit) {
        val parent = results
        results = null
        var error: Throwable? = null
        try {
            collect()
        } catch (failure: Throwable) {
            error = failure
            throw failure
        } finally {
            val batch = results
            results = parent
            batch?.finish(error == null && open, original = error)
            // A removed preview must clear its feedback even if the pointer stays still.
            if (error == null && open && controls.lostPreview) cancelPointer()
            cursor.refresh()
        }
    }

    private var retireAfterDraw = false
    private val timers = mutableSetOf<ViewTimer>()
    internal val frames get() = updates.frames
    private var closeHandlers: MutableSet<() -> Unit>? = null
    private val editor = SurfaceEditing(this, peer, updates, controls, traversal)
    private enum class Button { PRIMARY, MIDDLE }
    private var down: Button? = null
    private var filePress: FilePress? = null
    private var waitingForLayout = false
    private var inContext = false
    val pressed get() = down != null
    /** Captured control, or null for a document gesture or an idle pointer. */
    val pressedId get() = controls.pressedId
    val targets: List<Hit> get() = controls.targets
    /** For custom hosts. The active grip wins during capture, otherwise use the current
     * local hit. Null means the host should use its usual cursor. Never forces layout. */
    fun resizeCursor(at: Pt): Axis? = cursor.query(at)
    /** The requested field may still be waiting for its first frame. */
    var focused: TextField?
        get() = editor.focused
        private set(value) {
            if (value == null) editor.finishText() else editor.focus(value)
        }
    internal fun requestFor(field: TextField) = editor.request?.takeIf { it.field === field }
    val editing get() = editor.editing
    /** Last placement in this surface's logical coordinates, including any Scene offsets and clip. */
    internal val editingBounds: Rect? get() = editor.bounds
    internal val editingId: String? get() = editor.id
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
            if (value) access.enable() else traversal.stopNavigation()
        }

    /** Live control traversal for embedded key routing. Includes collection
     * moves awaiting layout. Reader focus alone does not enter traversal.
     * Reading this value never requests a frame or rebuilds accessibility. */
    val keyboardNavigationActive: Boolean get() = open && keyboardNavigation && traversal.navigationActive

    /** Called synchronously after F6 or Escape explicitly ends live, non-modal
     * control navigation. The host decides whether to return native focus.
     * Losing focus, changing pages or disabling navigation does not notify. */
    var onKeyboardNavigationExit: (() -> Unit)? = null
        set(value) { if (!closed || value == null) field = value }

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
    @FrameworkApi
    fun invalidateContent() = updates.contentChanged()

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
        if (panel != null) files.exit()
        cursor.refresh()
    }
    internal fun declares(field: TextField) = editor.declares(field)
    internal fun clearFields() = editor.clearFields()

    internal fun inputCheckpoint(): () -> Unit {
        val restoreFields = editor.checkpoint()
        val receivers = regions.checkpoint
        val mark = results?.checkpoint ?: 0
        val restoreModal = traversal.modalCheckpoint()
        val restoreChildren = nativeViews?.checkpoint()
        return {
            if (!closed) {
                restoreFields()
                restoreChildren?.invoke()
                regions.rollback(receivers)
                restoreModal()
                results?.finish(false, mark)
            }
        }
    }
    internal fun afterEditing(hit: Hit, current: () -> Hit?) = editor.afterEditing(hit, current)
    internal fun submit(action: EditRequest) = editor.submit(action)

    internal fun activate(hit: Hit) {
        if (open && hit.owner?.live != false) updates.changing(hit.at) {
            regions.select(hit.owner)
            content.activate(hit)
            invalidateContent()
        }
    }

    @FrameworkApi
    fun refreshActions() = updates.refresh()

    internal fun retireInputs() {
        if (closed) return
        if (drawing) {
            retireAfterDraw = true
            return
        }
        retireAfterDraw = false
        var failure = null.releasing { regions.retire() }
        files.recheck()
        failure = failure.releasing { controls.retireInputs() }
        cursor.refresh()
        failure = failure.releasing {
            editor.retireInputs {
                traversal.retireInputs()
                access.retireInputs()
                if (controls.retiredPress) cancelPointer()
            }
        }
        failure.releasing { nativeViews?.retireInputs() }?.let { throw it }
    }

    /** A change to the model may make every input target stale. Use [nextFrame] for animation. */
    fun invalidate() {
        if (frameRecovery.failed) frameRecovery.requestAfterChange() else requestLayout()
    }

    // Internal navigation and accessibility requests do not indicate a model correction.
    internal fun requestLayout() {
        if (drawing) updates.warnWhileDrawing()
        updates.invalidate()
    }

    /** Include both the old and new logical bounds. A failed frame always recovers in full. */
    fun invalidateArea(area: Rect) {
        if (frameRecovery.failed) frameRecovery.requestAfterChange()
        else updates.changed(area, checkLayout = false)
    }

    @FrameworkApi
    fun observedValueChanged(area: Rect?, compareInk: Boolean) {
        if (frameRecovery.modelChanged()) updates.changed(null, checkLayout = false)
        else invalidateObserved(area, compareInk)
    }

    @FrameworkApi
    fun invalidateObserved() = invalidateObserved(null)
    @FrameworkApi
    fun invalidateObserved(area: Rect?, compareInk: Boolean = false) =
        updates.changed(area, checkLayout = true, compareInk = compareInk)

    internal fun repaintNativeChild() = updates.repaint()
    @FrameworkApi
    fun expandDamage(area: Rect? = null) = updates.paint.expand(area)
    internal fun flushRedraw() = updates.flush()

    @FrameworkApi
    fun whenClosed(release: () -> Unit): Cancellation {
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

    /** A visual-only tick with known surface bounds. Full-frame subscribers still take precedence. */
    @FrameworkApi
    fun nextFrameIn(area: Rect, ready: () -> Unit): Cancellation = frames.next(false) {
        ready()
        updates.feedback(area)
    }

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
        editor.density = density
        var success = false
        try {
            layoutPass {
                collectLayout(draw)
                if (open) editor.endFrame()
                if (open) nativeViews?.commit()
                if (open) access.frameReady()
            }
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

    internal fun layout(draw: (MutableList<Hit>, String?, String?) -> Unit) = layoutPass { collectLayout(draw) }

    private fun collectLayout(draw: (MutableList<Hit>, String?, String?) -> Unit) {
        val start = versions.requested
        nativeViews?.begin()
        clearFields()
        drawing = true
        traversal.beginFrame()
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
            traversal.cancelMove()
            access.cancelPending()
            clearFields()
            nativeViews?.begin()
            throw failure
        } finally {
            drawing = false
            // An explicit unmount survives a later sibling's failed declaration.
            if (retireAfterDraw) retireInputs()
        }
        traversal.endFrame()
        access.endFrame()
        files.layoutCompleted()
    }

    /** Quarantine the affected surface only. Do not send partial registrations, finish
     * an IME draft or run a button action while unwinding a native paint. */
    internal fun rejectFrame(failure: Exception) {
        updates.abandon()
        clearFields()
        failure.cleanUp { cancelPointer() }
        failure.cleanUp { controls.clear() }
        traversal.rejectFrame()
        failure.cleanUp { access.rejectFrame() }
        failure.cleanUp { nativeViews?.rejectFrame() }
        failure.cleanUp { editor.updateVisibility() }
    }

    /** Register a field for this frame, in Tab order. Returns the visible part of its box. */
    fun field(scene: Scene, field: TextField, box: Rect, style: FieldStyle): Rect? =
        namedField(scene, field, box, style, field.id)

    internal fun namedField(scene: Scene, field: TextField, box: Rect, style: FieldStyle, id: String) =
        editor.namedField(scene, field, box, style, id)

    /** Focus a field. Embedded content can request focus before the next frame declares its box. */
    fun focus(field: TextField) { focused = field }

    /** Request selection once, including when the field is already being edited. */
    fun focus(field: TextField, selectAll: Boolean) = editor.focus(field, selectAll)

    /** Replace a field's text from an application event, for example to clear a message after sending it.
     * [TextField.onChange] is not called and read-only fields are allowed. A field being edited ends its
     * session, including [TextField.onEnd], then continues with the new text and a fresh undo history.
     * Returns false during input method composition or after closing, leaving the text alone. */
    fun setText(field: TextField, value: String): Boolean = editor.setText(field, value)

    /** Attach immediately using known view-local bounds, before the next frame registers this field. */
    fun focus(field: TextField, box: Rect, style: FieldStyle) = editor.focus(field, box, style)

    internal fun focusFromReader(field: TextField, active: (() -> Boolean)?) = editor.focusFromReader(field, active)

    /** The native view's origin moved without changing the layout inside it. */
    fun reposition() {
        if (open) nativeViews?.reposition()
        editor.reposition()
    }

    fun cover(area: Rect?) {
        if (closed) return
        editor.cover = area
        nativeViews?.cover(area)
        if (area != null) hint.hide()
        access.cover(area != null)
        if (area != null) files.exit()
        cursor.refresh()
        editor.updateVisibility()
    }

    fun resume() = editor.resume()

    /** Only the current native editor may report confirmed text. */
    fun changed(token: Int, text: String) = editor.changed(token, text)

    internal fun acceptFieldMove(move: FocusMove) = editor.acceptMove(move)

    fun finishText() {
        if (traversal.move?.field != null) traversal.cancelMove()
        focused = null
    }

    // A native menu can run a nested event loop. Never enter it twice or reinterpret a blocked
    // Control-click as a primary press against the old layout.
    private val pointerBusy get() = !canAct || pressed || peer.composing
    private val contextBusy get() = pointerBusy || inContext
    // A context callback may present a menu, but never during composition or a captured press.
    internal fun canPresentPopup(replacing: InputOwner?) = !pointerBusy && !inputCovered &&
        (!traversal.modal || replacing != null && traversal.modalOwner === replacing)
    internal val contextBlocked get() = contextBusy || needsFrame || traversal.blocksContent

    /** Request a menu without capturing the pointer, activating a control or ending an edit.
     * A dirty embedded view must paint its next frame before a hit can be trusted. */
    fun context(at: Pt): Boolean {
        if (contextBusy || !at.x.isFinite() || !at.y.isFinite()) return false
        if (!refreshActions()) return false
        if (contextBlocked || !editor.obscured && editingBounds?.contains(at) == true) return false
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
        val modal = traversal.modal
        if (!updates.allowPress(targets.isNotEmpty() || traversal.blocksContent) || modal != traversal.modal) return false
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
        try { beginPress(at, clicks, shift, middle) } finally { cursor.refresh(at) }
    }

    private fun beginPress(at: Pt, clicks: Int, shift: Boolean, middle: Boolean) {
        hint.hide()
        traversal.leave()
        if (!open) return
        if (!currentPress(at)) {
            if (!open) return
            // Pair the ignored down/up even if a valid frame arrives before the release.
            down = if (middle) Button.MIDDLE else Button.PRIMARY
            waitingForLayout = true
            return
        }
        val hit = if (middle) null else targets.hitAt(at)
        if (hit == null && traversal.modal && traversal.modalOwner != null) {
            down = if (middle) Button.MIDDLE else Button.PRIMARY
            waitingForLayout = true
            return
        }
        val gesture = hit == null || hit.passive
        // A button can disappear or move when an editor ends. Resolve it on release first.
        if (gesture || hit?.track != null && !hit.keepsEditor) finishText()
        if (!open || hit?.owner?.live == false) return
        down = if (middle) Button.MIDDLE else Button.PRIMARY
        if (!middle && clicks == 1 && hit?.track == null && hit?.editor == null) {
            regions.fileInput(at)?.fileSource(at)?.let { filePress = FilePress(at, it) }
        }
        if (gesture) content.press(at, clicks, shift, middle, hit)
        else if (controls.press(at, clicks) && !controls.pressed && down != null) {
            // A double-click action completes on down. Consume its matching up too.
            waitingForLayout = true
        }
    }

    /** Forward a host's local file drag to mounted targets. Coordinates are logical surface units. */
    fun fileDrag(paths: List<String>, at: Pt) = files.update(paths, at, null)
    fun fileDragExited() = files.exit()
    fun dropFiles(paths: List<String>, at: Pt) = files.perform(paths, at, null)

    /** Start from the current primary drag event. A false result schedules no callback. */
    fun startFileDrag(paths: List<String>, image: RasterImage? = null, ended: (Boolean) -> Unit = {}): Boolean {
        if (!canAct || down != Button.PRIMARY || waitingForLayout || paths.isEmpty() || image?.isClosed == true)
            return false
        if (!peer.startFileDrag(paths, image) { accepted -> if (!closed) ended(accepted) }) return false
        cancelPointer()
        return true
    }

    fun move(at: Pt) {
        if (!canAct || waitingForLayout) return
        val candidate = filePress
        if (candidate != null && at.distanceTo(candidate.at) >= 5.0) {
            filePress = null
            if (candidate.start(this) || !canAct || !pressed) return
        }
        if (pressed && !controls.pressed) return content.drag(at)
        if (!updates.allowHover(pressed, controls.capturedLayer)) return cursor.refresh(at)
        val next = controls.hover(at)
        cursor.move(at, next)
        if (!pressed) hint.hover(next)
    }

    internal fun pointerExited() {
        // Discard hover without feeding an artificial coordinate into a captured drag.
        if (!pressed) move(Pt(-1.0, -1.0))
        cursor.refresh(null)
    }

    fun release(at: Pt, middle: Boolean = false) {
        if (!canAct || down != (if (middle) Button.MIDDLE else Button.PRIMARY)) return
        filePress = null
        down = null
        try { endPress(at) } finally { cursor.refresh(at) }
    }

    private fun endPress(at: Pt) {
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
        filePress = null
        files.exit()
        access.cancelPending()
        hint.hide()
        val raw = pressed && !controls.pressed && !waitingForLayout
        down = null
        waitingForLayout = false
        try {
            controls.cancel()
            if (raw) content.cancel()
        } finally { cursor.refresh() }
    }

    /** A focus transfer to our own text editor is not a blur. */
    fun blur() {
        if (!open) return
        cursor.refresh(null)
        cancelPointer()
        traversal.leave()
        regions.blur()
        content.blur()
    }

    /** Smooth deltas are logical units. Discrete wheel events use the same step on every platform. */
    fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean = false, steps: Boolean = false) {
        traversal.cancelMove()
        access.cancelPending()
        hint.hide()
        val unit = if (steps) 36.0 else 1.0
        if (!canAct) return
        val modal = traversal.modal
        if (!zoom && staleBindings && !refreshActions() && (targets.isNotEmpty() || traversal.blocksContent)) return
        if (modal && !traversal.modal) return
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
        if (event.name == "escape" && files.active) {
            files.exit()
            return true
        }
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
        if (traversal.move?.field != null && !tab) {
            if (event.name == "escape") traversal.cancelMove()
            if (fieldCommand || event.name == "space") return true
        }
        val modal = traversal.modal
        if (modal || fieldCommand && focused != null || tab && keyboardNavigation) {
            val prior = editor.request
            val ready = refreshActions()
            if (fieldCommand && prior != null && prior !== editor.request) return true
            if (modal && !traversal.modal && !event.command && !event.control && !event.alt) {
                // The menu may already have closed in its action and started cancellable
                // work. Only a plain Escape can reach the now-current content. Do not
                // replay activation or navigation against what was behind the menu.
                if (event.name == "escape" && !event.shift && ready && !peer.composing &&
                    prior == null && focused == null && !access.coveredByHost) return content.key(event)
                if (fieldCommand && prior != null && !editor.registeredFocus) finishText()
                return true
            }
            if (!open || access.coveredByHost) return false
            // Menus keep their own keys. A field declared by the top layer uses the same
            // editor, field commands and Tab order as any other field.
            if (traversal.modal && !editor.registeredFocus && !(tab && editor.hasFields) &&
                (!traversal.navigable || fieldCommand && focused != null)) return regions.key(event, content)
            if (editor.obscured && !tab) return false
        }
        if (traversal.navigable && traversal.key(event)) return true
        return editor.key(event, tab, fieldCommand, content) ?: regions.key(event, content)
    }

    fun keyUp(event: Key) { if (canAct) content.keyUp(event) }

    /** Detach before destroying the native view. All subsequent input is ignored. */
    fun close() {
        if (closed) return
        closed = true
        onKeyboardNavigationExit = null
        // Closing is irreversible. A failing gesture or disposer must not strand
        // another editor, reader or child. Preserve the original failure for the caller.
        var failure: Throwable? = null
        fun release(action: () -> Unit) {
            failure = failure.releasing(action)
        }
        release(frames::close)
        for (timer in timers.toList()) release(timer::cancel)
        release(::cancelPointer)
        cursor.changed = null
        release(::finishText)
        frameRecovery.onFailure = null
        regions.close()
        updates.close()
        clearFields()
        val handlers = closeHandlers?.toList()
        closeHandlers?.clear()
        closeHandlers = null
        val children = nativeViews
        nativeViews = null
        if (children != null) release(children::clear)
        handlers?.forEach { release(it) }
        release(access::close)
        failure?.let { throw it }
    }
}
