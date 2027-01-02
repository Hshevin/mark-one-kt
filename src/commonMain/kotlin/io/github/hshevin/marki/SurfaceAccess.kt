package io.github.hshevin.marki

/** Publishes snapshots and dispatches reader requests without retaining a drawing context. */
internal class SurfaceAccess(
    private val surface: Surface, private val controls: Controls, private val peer: SurfacePeer,
) {
    private var sent = Semantics.EMPTY
    private var panel: Controls? = null
    private var covered = false
    private var described = false
    private var dispatching = false
    private class Request(val serial: Long, val act: Act, val text: String?, val active: (() -> Boolean)?)
    private var pending: Request? = null
    private var posted = false
    val coveredByHost get() = covered || panel != null
    private var hidden = false
    fun hide() {
        hidden = true
        cancelPending()
        send()
    }

    val snapshot get() = if (hidden || covered && panel == null) Semantics.EMPTY else controls.semantics

    fun enable() {
        if (surface.closed || controls.describing) return
        controls.requestFrame = surface::requestLayout
        controls.enableSemantics()
        panel?.enableSemantics()
    }

    fun describe(scene: Scene, bounds: Rect, draw: () -> Unit) {
        described = true
        scene.controls.onModal = { surface.traversal.enterModal(scene) }
        try {
            if (covered || panel != null) scene.collect(bounds, null, draw)
            else controls.describe(scene, bounds, surface.traversal.move, draw)
        } finally { scene.controls.onModal = null }
    }

    fun beginFrame() {
        described = false
    }

    fun endFrame() {
        if (surface.acceptingInput) hidden = false
        if (!described && panel == null) controls.showPanel(null)
        // A second invalidation may postpone dispatch for another frame. Retire a missing target
        // immediately so a stale request cannot block the replacement's first action.
        pending?.let { if (it.active?.invoke() == false || controls.target(it.serial, it.act) == null) cancelPending() }
        send()
    }

    fun rejectFrame() {
        cancelPending()
        send()
    }

    fun retireInputs() {
        pending?.let { if (controls.target(it.serial, it.act) == null) cancelPending() }
        send()
    }

    private fun send() {
        if (surface.closed || !controls.describing) return
        val old = sent
        val next = snapshot
        if (old === next) return
        sent = next
        peer.semanticsChanged(old, next)
    }

    fun cover(hidden: Boolean) {
        if (covered == hidden) return
        covered = hidden
        surface.traversal.cancelMove()
        cancelPending()
        if (panel == null) {
            controls.showPanel(null)
            send()
            if (!hidden && controls.describing) surface.requestLayout()
        }
    }

    fun overlay(next: Controls?, origin: Pt) {
        if (surface.closed) return
        if (panel !== next) {
            surface.traversal.cancelMove()
            cancelPending()
            controls.showPanel(null)
            panel = next
        }
        controls.showPanel(next, origin)
        send()
    }

    fun close() {
        surface.traversal.cancelMove()
        cancelPending()
        panel = null
        sent = Semantics.EMPTY
        controls.detach()
        peer.detachSemantics()
    }

    fun cancelPending() { pending = null }

    fun afterLayout(serial: Long, active: () -> Boolean) {
        pending = Request(serial, Act.PRESS, null, active)
    }

    /** When a fresh layout was unavailable keep only the request, never its target.
     * Recheck on a later turn so actions cannot start a modal loop inside the native paint callback. */
    fun frameReady() {
        if (pending == null || posted || surface.needsFrame) return
        posted = true
        surface.post {
            posted = false
            val request = pending ?: return@post
            if (surface.needsFrame) return@post
            pending = null
            perform(request.serial, request.act, request.text, request.active)
        }
    }

    private fun defer(serial: Long, act: Act, text: String?, active: (() -> Boolean)?): Boolean {
        if (!surface.canAct || controls.target(serial, act) == null) return false
        if (act == Act.SET_TEXT && text == null || active?.invoke() == false) return false
        pending = Request(serial, act, text, active)
        surface.redraw()
        return true
    }

    fun perform(serial: Long, act: Act, text: String?, active: (() -> Boolean)? = null): Boolean {
        if (dispatching || !surface.canAct || surface.pressed || peer.composing || covered && panel == null) return false
        dispatching = true
        try {
            if (pending?.active?.invoke() == false) cancelPending()
            if (pending != null || active?.invoke() == false) return false
            if (panel == null && !surface.refreshActions()) return defer(serial, act, text, active)
            if (active?.invoke() == false) return false
            val target = controls.target(serial, act) ?: return false
            surface.traversal.cancelMove()
            val field = target.field
            if (field != null) {
                if (act == Act.PRESS || act == Act.FOCUS) {
                    surface.focusFromReader(field, active)
                    return surface.focused === field
                }
                if (act != Act.SET_TEXT || text == null || field.readOnly || surface.editing === field) return false
                if (surface.focused != null) {
                    surface.finishText()
                    if (surface.focused != null || active?.invoke() == false) return false
                    if (!surface.refreshActions()) return defer(serial, act, text, active)
                    if (active?.invoke() == false || controls.target(serial, act)?.field !== field) return false
                }
                if (field.update(text)) {
                    field.onEnd()
                    surface.invalidateContent()
                }
                return true
            }
            // Moving the accessibility cursor must not detach an editor. A Done button can
            // disappear as soon as the edit ends, so only PRESS commits the current text.
            var valid = true
            val dispatched = controls.dispatch(serial, act, text, active) { hit ->
                val next = surface.afterEditing(hit) { controls.target(serial, act)?.hit }
                if (next != null && active?.invoke() != false) surface.activate(next) else valid = false
            }
            return dispatched && valid
        } finally { dispatching = false }
    }
}
