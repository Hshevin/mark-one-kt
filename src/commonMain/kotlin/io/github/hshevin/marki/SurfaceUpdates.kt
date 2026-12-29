package io.github.hshevin.marki

/**
 * One invalidation and submission policy for a standalone window and an embedded view.
 * The host supplies a layout-only pass or a synchronous display request. Only a successfully
 * completed pass acknowledges its input version. Neither driver lends us a persistent canvas.
 */
internal class SurfaceUpdates(private val surface: Surface, private val peer: SurfacePeer) {
    val versions = SurfaceVersions()
    val paint = SurfacePaintState()
    val frames = FrameQueue(::redraw)
    var measure: (() -> Unit)? = null
    var display: (() -> Unit)? = null
        set(value) { if (!surface.closed || value == null) field = value }
    var nativeCallbacks = false

    private var queued: Any? = null
    var refreshing = false
        private set
    private val active get() = surface.open
    private val driver get() = measure ?: display

    /** Resolve stale commands before dispatch. A host may decline, change the active tab,
     * invalidate again inside its callback, or close this view. None makes stale actions safe. */
    fun refresh(): Boolean {
        if (!surface.canAct) return false
        if (!versions.needsLayout) return true
        val callback = driver ?: return false
        val presents = measure == null
        fun blocked() = surface.inputCovered || presents && peer.composing
        // Pure measurement cannot move the native editor or commit marked text.
        if (blocked()) return false
        refreshing = true
        try {
            // Deliver pending damage before a synchronous host update, e.g. UpdateWindow.
            if (presents && queued != null) flush()
            if (versions.needsLayout && active && callback === driver) {
                if (nativeCallbacks) surface.frameRecovery.guard(callback) else callback()
            }
        } finally { refreshing = false }
        if (!surface.canAct || blocked()) return false
        if (callback !== driver) {
            versions.modelChange(surface.previewConflict)
            return false
        }
        return !versions.needsLayout
    }

    /** Hover and damage estimation never force the host to borrow a drawing context. */
    fun measureIfNeeded() { if (measure != null) refresh() }

    fun allowPress(hasTargets: Boolean): Boolean {
        if (!versions.needsLayout || measure == null && !versions.staleBindings) return true
        if (driver == null) return !hasTargets
        return refresh()
    }

    fun allowCapture(preview: Boolean): Boolean {
        if (versions.needsLayout && (measure != null || !versions.allowsCapture(preview))) refresh()
        return surface.canAct && versions.allowsCapture(preview)
    }

    fun allowHover(pressed: Boolean, capturedLayer: Boolean): Boolean {
        if (!pressed || capturedLayer) measureIfNeeded()
        return surface.canAct && versions.allowsCapture(pressed)
    }

    fun beginFrame(): Long {
        val version = versions.requested
        paint.begin(queued != null)
        queued = null
        action?.sent = false
        return version
    }

    fun endFrame(version: Long, success: Boolean) {
        val repair = paint.end(success)
        if (success && paint.complete) versions.displayCompleted(version)
        if (repair) repaint()
    }

    fun unwritable() {
        if (active && paint.unwritable()) repaint()
    }

    fun abandon() {
        versions.modelChange(interruptPreview = true)
        queued = null
        paint.clear()
    }

    fun close() {
        measure = null
        display = null
        queued = null
        paint.clear()
    }

    private class Action {
        var observed = false
        var editor: Surface.EditRequest? = null
        var automatic = false
        var sent = false
        var feedback: Rect? = null
        fun include(area: Rect?) {
            if (area != null) feedback = feedback?.union(area) ?: area
        }
    }
    private var action: Action? = null

    // Pointer release and the reader ask for feedback before the action changes its model.
    // Merge nested updates and select a damage rectangle only after the action returns.
    fun <T> changing(area: Rect?, block: () -> T): T {
        val current = action
        if (current != null) {
            current.include(area)
            return block()
        }
        val event = Action()
        event.include(area)
        action = event
        var complete = false
        try { return block().also { complete = true } } finally {
            action = null
            if (active && event.automatic && !event.sent) {
                if (event.observed && paint.canRetain) event.feedback?.let(::feedback)
                else redraw()
            }
            // A live native field can appear synchronously. Publish the resulting hit
            // layout after the command (including its final invalidation), never partway
            // through an end-edit callback or by replaying a click at another point.
            val attached = event.editor
            if (complete && attached != null && active && !surface.pressed &&
                surface.requestFor(attached.field) === attached && surface.editing === attached.field) refresh()
        }
    }

    fun editorAttached(request: Surface.EditRequest) {
        if (measure == null && display != null) action?.editor = request
    }

    fun focusChanged() {
        if (!active) return
        versions.focusChange()
        controlRedraw()
    }

    fun contentChanged() {
        if (!active) return
        versions.contentChange()
        controlRedraw()
    }

    fun controlRedraw() {
        val event = action ?: return redraw()
        event.automatic = true
    }

    private var warned = false
    fun warnWhileDrawing() {
        if (warned) return
        warned = true
        warnPaintInvalidation()
    }

    fun invalidate() {
        if (!active) return
        versions.modelChange(surface.previewConflict)
        submitFull()
    }

    fun changed(area: Rect?, checkLayout: Boolean, compareInk: Boolean = false) {
        if (!active) return
        versions.modelChange(surface.previewConflict)
        val infer = area == null && compareInk && measure != null && paint.canRetain
        if (area != null || infer) action?.observed = true
        paint.request(area, checkLayout = checkLayout && (area != null || infer), compareOnly = infer)
        schedule()
    }

    fun redraw() {
        if (!active) return
        versions.visualChange()
        submitFull()
    }

    private fun submitFull() {
        queued = null
        action?.sent = true
        paint.request(null)
        paint.submitted()
        peer.redraw()
    }

    fun feedback(area: Rect) {
        if (!active) return
        if (!paint.canRetain) return redraw()
        versions.visualChange()
        paint.request(area)
        schedule()
    }

    /** Repainting a placeholder or repairing exposure does not invalidate the input map. */
    fun repaint() {
        if (!active) return
        versions.visualChange()
        paint.request(null)
        schedule()
    }

    private fun schedule() {
        if (!versions.needsDisplay || queued != null || action?.sent == true) return
        val ticket = Any()
        queued = ticket
        surface.post {
            // An unsolicited expose can already have consumed this particular request.
            if (queued === ticket) surface.frameRecovery.guard(::flush)
        }
    }

    fun flush() {
        val ticket = queued ?: return
        if (!active) return
        val area = paint.requested(::measureIfNeeded)
        if (!active || ticket !== queued) return
        queued = null
        if (!versions.needsDisplay) return
        paint.submitted()
        if (area == null) peer.redraw() else peer.redrawArea(area)
    }
}

internal expect fun warnPaintInvalidation()
