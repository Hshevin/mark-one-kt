package io.github.hshevin.marki

import io.github.hshevin.marki.spi.TabStop

/** One destination per surface. No borrowed scene, callback or previous hit. */
internal class FocusMove(val owner: InputOwner, val destination: Any, val run: TabRun? = null) {
    var id: String? = null
    var activate = false
    val field get() = (destination as? TabStop)?.field
    var selectAll = false
    val block get() = (destination as? TabStop)?.block == true
}

/** Coordinates focus and native notifications without retaining a drawing context. */
internal class SurfaceAccess(
    private val surface: Surface, private val controls: Controls, private val peer: SurfacePeer,
) {
    private var sent = Semantics.EMPTY
    private var panel: Controls? = null
    private var covered = false
    private var described = false
    private var navigating = false
    // The published reader tree may still point to the previous frame. Moving
    // to an unmounted row also deliberately clears the live serial until layout.
    val navigationActive get() = navigating && !coveredByHost && !surface.regions.pendingLayer &&
        (controls.focusedSerial != null || move?.owner?.live == true)
    var move: FocusMove? = null
        private set
    private var dispatching = false
    private class Request(val serial: Long, val act: Act, val text: String?, val active: (() -> Boolean)?)
    private var pending: Request? = null
    private var posted = false
    var modal = false
        private set
    var modalOwner: InputOwner? = null
        private set
    private data class Dialog(val owner: InputOwner?, val scope: String?, val key: String)
    private var dialog: Dialog? = null
    val navigable get() = !modal || dialog != null
    // The page is declared before its dialog. It must never claim the
    // preceding dialog's move, even if the dialog is withdrawn in this pass.
    val declaringMove get() = if (dialog != null && !modal) null else move
    val coveredByHost get() = covered || panel != null
    val blocksContent get() = modal || coveredByHost
    val snapshot get() = if (covered && panel == null) Semantics.EMPTY else controls.semantics

    fun enable() {
        if (surface.closed || controls.describing) return
        controls.requestFrame = surface::requestLayout
        controls.enableSemantics()
        panel?.enableSemantics()
    }

    fun describe(scene: Scene, bounds: Rect, draw: () -> Unit) {
        described = true
        scene.controls.onModal = {
            val next = scene.controls.modalKey?.let { Dialog(scene.controls.inputOwner, scene.scoped(null), it) }
            if (next == null || next != dialog) {
                cancelMove()
                navigating = false
            }
            modal = true
            modalOwner = scene.controls.inputOwner
            dialog = next
            surface.clearFields()
        }
        try {
            if (covered || panel != null) scene.collect(bounds, null, draw)
            else controls.describe(scene, bounds, move, draw)
        } finally { scene.controls.onModal = null }
    }

    fun beginFrame() {
        move?.id = null
        described = false
        modal = false
        modalOwner = null
    }

    fun modalCheckpoint(): () -> Unit {
        val wasModal = modal
        val owner = modalOwner
        val oldDialog = dialog
        val wasNavigating = navigating
        return {
            modal = wasModal
            modalOwner = owner
            dialog = oldDialog
            navigating = wasNavigating
        }
    }

    fun endFrame() {
        if (!modal && dialog != null) {
            cancelMove()
            navigating = false
            dialog = null
        }
        if (!described && panel == null) controls.showPanel(null)
        val moved = move
        if (moved != null) {
            move = null
            val serial = controls.focusedSerial
            if (moved.field != null) {
                surface.acceptFieldMove(moved)
            } else if (moved.id != null && moved.owner.live && moved.run != null &&
                (if (serial == null) moved.block else moved.run.steps.isNotEmpty())) {
                continueTabs(moved, serial)
            } else if (serial == null || moved.id == null || !moved.owner.live) {
                navigating = false
            } else if (moved.activate && !surface.needsFrame) {
                // An embedding host without synchronous display can deliver Enter
                // before this frame. Only the new binding may execute, outside paint.
                val model = surface.versions.model
                pending = Request(serial, Act.PRESS, null) {
                    navigating && controls.focusedSerial == serial && surface.versions.model == model &&
                        moved.owner.live && !surface.regions.pendingLayer
                }
            }
        }
        // A second invalidation may postpone dispatch for another frame. Retire a missing target
        // immediately so a stale request cannot block the replacement's first action.
        pending?.let { if (it.active?.invoke() == false || controls.target(it.serial, it.act) == null) cancelPending() }
        send()
    }

    fun rejectFrame() {
        cancelMove()
        cancelPending()
        navigating = false
        modalOwner = null
        modal = false
        dialog = null
        send()
    }

    fun retireInputs() {
        if (move?.owner?.live == false) cancelMove()
        if (modalOwner?.live == false) {
            modalOwner = null
            modal = false
            dialog = null
            navigating = false
        }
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
        cancelMove()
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
            cancelMove()
            cancelPending()
            controls.showPanel(null)
            panel = next
        }
        controls.showPanel(next, origin)
        send()
    }

    fun stopNavigation() {
        if (!navigating) return
        leave()
        surface.redraw()
    }

    fun leave() {
        cancelMove()
        cancelPending()
        navigating = false
        controls.unfocus()
    }

    // Only a deliberate key exit can hand focus back to an embedding host.
    // An invalidated reader focus or a withdrawn control is not such an exit.
    private fun finishNavigation(explicit: Boolean) {
        val notify = surface.onKeyboardNavigationExit?.takeIf {
            explicit && navigating && !blocksContent && !surface.regions.pendingLayer &&
                surface.focused == null && !peer.composing && !surface.staleModel &&
                (move?.owner?.live == true || controls.focusedSerial?.let { controls.target(it, Act.FOCUS) } != null)
        }
        leave()
        try { notify?.invoke() } finally { surface.requestLayout() }
    }

    fun close() {
        cancelMove()
        cancelPending()
        panel = null
        sent = Semantics.EMPTY
        controls.detach()
        peer.detachSemantics()
    }

    fun cancelPending() { pending = null }

    fun cancelMove() {
        val old = move ?: return
        old.id = null
        move = null
        navigating = false
    }

    fun requestField(owner: InputOwner, stop: TabStop, selectAll: Boolean) {
        leave()
        move = FocusMove(owner, stop).also { it.selectAll = selectAll }
        surface.invalidateContent()
    }

    fun requestMove(owner: InputOwner, destination: Any, reveal: () -> Unit, run: TabRun? = null): Boolean {
        if (!surface.canAct || !surface.keyboardNavigation || surface.pressed || surface.focused != null ||
            surface.nativeViews?.focused == true || peer.composing || !surface.regions.canMoveFocus(owner)) return false
        reveal()
        cancelPending()
        move = FocusMove(owner, destination, run)
        navigating = true
        controls.unfocus()
        enable()
        surface.invalidateContent()
        return true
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
            cancelMove()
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

    /** Standalone windows keep their ordinary field-only Tab order until F6 is pressed. */
    fun key(event: Key): Boolean {
        if (event.command || event.alt || event.control || surface.pressed || !surface.keyboardNavigation) return false
        if (surface.regions.pendingLayer) {
            cancelMove()
            return false
        }
        if (event.name == "f6") {
            if (navigationActive) {
                finishNavigation(explicit = true)
                return true
            }
            surface.finishText()
            enable()
            navigating = true
        }
        val focused = controls.focusedSerial
        if (focused != null && !event.shift) {
            val info = snapshot.nodes.firstOrNull { it.serial == focused }?.info
            if (info?.slider == true) {
                val range = checkNotNull(info.range)
                when (event.name) {
                    "left", "down" -> perform(focused, Act.DECREMENT, null)
                    "right", "up" -> perform(focused, Act.INCREMENT, null)
                    "home" -> perform(focused, Act.SET_VALUE, range.minimum.toString())
                    "end" -> perform(focused, Act.SET_VALUE, range.maximum.toString())
                    else -> return navigation(event)
                }
                return true
            }
        }
        if (!event.shift && surface.focused == null && event.name in directions) {
            val pendingMove = move
            val origin = if (pendingMove == null) surface.focusedNode else null
            // PRESS withdraws its bindings before the action. Another arrow can
            // arrive before the next draw. Re-establish the same identity and
            // owner before handing off, never navigate a replacement at that index.
            if (origin?.info?.parent != null && surface.staleBindings) {
                if (!surface.refreshActions() || controls.focusedSerial != origin.serial || !navigable) return true
            }
            val owner = pendingMove?.owner ?: origin?.let { surface.inputOwner(it.serial) }
            if (owner != null && surface.regions.moveFocus(owner, event, origin, pendingMove?.destination)) return true
        }
        return navigation(event)
    }

    private fun navigation(event: Key): Boolean {
        if (!navigating) return false
        // Hand the whole navigation sequence, including the next Enter, back to the list.
        when (event.name) {
            "up", "down", "home", "end", "pageUp", "pageDown" -> {
                leave()
                return false
            }
        }
        val moving = move
        val activating = event.name == "enter" || event.name == "space"
        val stepping = event.name == "tab" || event.name == "f6"
        val ready = surface.refreshActions()
        val pending = move?.destination as? TabStop
        // A focus-only invalidation leaves declaration order usable. Never
        // dispatch a press from that order while a new layout is outstanding.
        val advance = stepping && !surface.staleModel && (pending != null || !surface.staleBindings)
        if ((!ready && !advance) || !navigable) {
            if (moving != null && activating && move === moving && !surface.staleModel) {
                // A block has no confirmed child identity yet.
                if (moving.run == null) moving.activate = true
                return true
            }
            if (event.name == "escape" && moving != null && move === moving && !modal && !surface.staleModel) {
                finishNavigation(explicit = true)
                return true
            }
            leave()
            return moving != null && activating
        }
        // A removed, replaced or disabled destination must not fall through to
        // whichever action now happens to be first, selected or under a modal.
        if (moving != null && !navigating) return true
        if (event.name == "escape") {
            finishNavigation(explicit = true)
            return !modal
        }
        val focus = controls.focusedSerial ?: snapshot.focus
        if (!stepping) {
            if (!activating) return false
            if (moving?.run == null && focus != null && controls.target(focus, Act.FOCUS)?.info?.role != Role.FIELD)
                perform(focus, Act.PRESS, null)
            return true
        }
        val waiting = move?.run
        if (waiting != null) {
            waiting.steps.addLast(event.shift)
            return true
        }
        val order = tabOrder()
        val current = order.firstOrNull {
            if (pending != null) it.owner === move?.owner && it.id == pending.id else it.serial != null && it.serial == focus
        }
        val next = order.nextTab(event.shift) { it === current }
        if (next == null) {
            finishNavigation(explicit = false)
            return true
        }
        val stop = next.stop
        val entering = stop?.block == true && (next.serial == null ||
            current != null && (current.owner !== next.owner || current.block != stop.id))
        if (stop != null && next.owner != null && (!stop.block || entering)) {
            val changed = next.reveal?.invoke(event.shift) == true
            if (changed || pending != null || next.serial == null || !ready) {
                val run = if (entering) TabRun(event.shift) else null
                if (requestMove(next.owner, stop, {}, run) && run != null) {
                    // Resolve empty blocks now when a synchronous driver is available.
                    while (move?.run === run && !surface.staleModel) {
                        val prior = move
                        surface.refreshActions()
                        if (move === prior) break
                    }
                }
                return true
            }
        }
        if (next.serial != null) perform(next.serial, Act.FOCUS, null)
        return true
    }

    private fun tabOrder() = surface.regions.tabOrder(snapshot.nodes.mapNotNull { node ->
        if (node.info.role == Role.FIELD || node.info.offscreen || Act.FOCUS !in node.info.acts) return@mapNotNull null
        val binding = controls.target(node.serial, Act.FOCUS) ?: return@mapNotNull null
        TabEntry(binding.owner, node.info.id, serial = node.serial, block = binding.block)
    }, fields = false)

    /** Layout has just completed. Continue through empty blocks or queued
     * steps without dispatching a user action from the paint callback. */
    private fun continueTabs(previous: FocusMove, serial: Long?) {
        val run = checkNotNull(previous.run)
        if (surface.staleModel || !surface.regions.canMoveFocus(previous.owner)) {
            navigating = false
            return
        }
        if (serial == null) run.empty += previous.owner to checkNotNull(previous.id)
        else {
            run.empty.clear()
            run.reverse = run.steps.removeFirst()
        }
        val order = tabOrder()
        val index = order.indexOfFirst {
            if (serial != null) it.serial == serial else it.owner === previous.owner && it.stop?.id == previous.id
        }
        if (index >= 0) for (distance in 1..order.size) {
            val next = order[(index + if (run.reverse) -distance else distance).mod(order.size)]
            val owner = next.owner ?: break
            val stop = next.stop ?: break
            if (stop.block && owner to stop.id in run.empty) continue
            next.reveal?.invoke(run.reverse)
            move = FocusMove(owner, stop, run)
            controls.unfocus()
            surface.invalidateContent()
            return
        }
        navigating = false
    }

    private companion object {
        val directions = setOf("left", "right", "up", "down", "home", "end", "pageUp", "pageDown")
    }
}
