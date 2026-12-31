package io.github.hshevin.marki

import io.github.hshevin.marki.spi.TabStop

/** One destination per surface. No borrowed scene, callback or previous hit. */
internal class FocusMove(val owner: InputOwner, val destination: Any, val run: TabRun? = null) {
    var id: String? = null
    var activate = false
    val field get() = (destination as? TabStop)?.field
    var selectAll = false
    val block get() = (destination as? TabStop)?.block == true

    /** Resolve only live bindings from the new layout. A dynamic block
     * cannot choose its first/last member before clipping and ID checks. */
    fun resolve(active: Map<Long, Binding>): Long? {
        val key = id ?: return null
        if (!owner.live) return null
        if (!block) return active.entries.firstOrNull { (_, entry) ->
            val info = entry.info
            info.id == key && entry.owner === owner && (entry.hit != null || info.slider) &&
                info.enabled && !info.offscreen && Act.FOCUS in info.acts
        }?.key
        val sequence = checkNotNull(run)
        val stops = active.mapNotNull { (serial, entry) ->
            val info = entry.info
            serial.takeIf { entry.owner === owner && entry.block == key && info.role != Role.FIELD &&
                info.enabled && !info.offscreen && Act.FOCUS in info.acts }
        }
        var index = if (sequence.reverse) stops.lastIndex else 0
        while (sequence.steps.isNotEmpty()) {
            val next = index + if (sequence.steps.first()) -1 else 1
            if (next !in stops.indices) break
            sequence.steps.removeFirst()
            index = next
        }
        return stops.getOrNull(index)
    }
}

/** Keyboard mode and the one unconfirmed destination on a surface.
 * Modal identity scopes the request even during a reentrant layout. */
internal class SurfaceTraversal(
    private val surface: Surface, private val controls: Controls, private val peer: SurfacePeer,
) {
    private var navigating = false
    // The published reader tree may still point to the previous frame. Moving
    // to an unmounted row also deliberately clears the live serial until layout.
    val navigationActive get() = navigating && !surface.inputCovered && !surface.regions.pendingLayer &&
        (controls.focusedSerial != null || move?.owner?.live == true)
    var move: FocusMove? = null
        private set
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
    val blocksContent get() = modal || surface.inputCovered

    fun enterModal(scene: Scene) {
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

    fun beginFrame() {
        move?.id = null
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
                surface.access.afterLayout(serial) {
                    navigating && controls.focusedSerial == serial && surface.versions.model == model &&
                        moved.owner.live && !surface.regions.pendingLayer
                }
            }
        }
    }

    fun rejectFrame() {
        cancelMove()
        navigating = false
        modalOwner = null
        modal = false
        dialog = null
    }

    fun retireInputs() {
        if (move?.owner?.live == false) cancelMove()
        if (modalOwner?.live == false) {
            modalOwner = null
            modal = false
            dialog = null
            navigating = false
        }
    }

    fun stopNavigation() {
        if (!navigating) return
        leave()
        surface.redraw()
    }

    fun leave() {
        cancelMove()
        surface.access.cancelPending()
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
        surface.access.cancelPending()
        move = FocusMove(owner, destination, run)
        navigating = true
        controls.unfocus()
        surface.enableSemantics()
        surface.invalidateContent()
        return true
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
            surface.enableSemantics()
            navigating = true
        }
        val focused = controls.focusedSerial
        if (focused != null && !event.shift) {
            val info = surface.semantics.nodes.firstOrNull { it.serial == focused }?.info
            if (info?.slider == true) {
                val range = checkNotNull(info.range)
                when (event.name) {
                    "left", "down" -> surface.perform(focused, Act.DECREMENT, null)
                    "right", "up" -> surface.perform(focused, Act.INCREMENT, null)
                    "home" -> surface.perform(focused, Act.SET_VALUE, range.minimum.toString())
                    "end" -> surface.perform(focused, Act.SET_VALUE, range.maximum.toString())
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
        val focus = controls.focusedSerial ?: surface.semantics.focus
        if (!stepping) {
            if (!activating) return false
            if (moving?.run == null && focus != null && controls.target(focus, Act.FOCUS)?.info?.role != Role.FIELD)
                surface.perform(focus, Act.PRESS, null)
            return true
        }
        val waiting = move?.run
        if (waiting != null) {
            waiting.steps.addLast(event.shift)
            return true
        }
        val order = surface.controlTable.order()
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
        if (next.serial != null) surface.perform(next.serial, Act.FOCUS, null)
        return true
    }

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
        val order = surface.controlTable.order()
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
