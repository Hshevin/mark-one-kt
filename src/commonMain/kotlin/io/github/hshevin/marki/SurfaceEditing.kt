package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*
import io.github.hshevin.marki.ControlTable.Placement

/** A command is bound to one focus request, including the gap before its first placement. */
internal class EditRequest(val field: TextField, val transient: Boolean) : EditIdentity

/** Owns the editor and the field registry for one Surface. Placement exists only while
 * attached. The native token is never reused when a callback reopens the same TextField. */
internal class SurfaceEditing(
    private val surface: Surface, private val peer: SurfacePeer, private val updates: SurfaceUpdates,
    private val controls: Controls, private val traversal: SurfaceTraversal,
) {
    private val fields get() = surface.controlTable.fields
    var density = 1.0
    private var placed: Placement? = null
    private var selectOnAttach = false
    var cover: Rect? = null
    // Declared but temporarily under a higher layer. Keep its editor, not its hit, Tab stop or actions.
    private var coveredField: TextField? = null
    private var coveredOwner: InputOwner? = null
    var obscured = false
        private set
    private var serial = 0

    var request: EditRequest? = null
        private set
    val focused get() = request?.field
    val editing get() = if (placed != null) focused else null
    val bounds get() = placed?.box
    val id get() = placed?.id
    val hasFields get() = fields.isNotEmpty()
    val registeredFocus get() = focused in fields

    /** Registered in the current layout, or the focused field temporarily covered by another
     * layer. Does not imply visibility, accessibility or editability. A modal clears both. */
    fun declares(field: TextField) = field in fields || coveredField === field

    fun clearFields() {
        fields.clear()
        coveredField = null
        coveredOwner = null
    }

    fun checkpoint(): () -> Unit {
        val previous = if (fields.isEmpty()) null else fields.toMap()
        val covered = coveredField
        val owner = coveredOwner
        return {
            fields.clear()
            if (previous != null) fields.putAll(previous)
            coveredField = covered
            coveredOwner = owner
        }
    }

    fun retireInputs(withdraw: () -> Unit) {
        fields.entries.removeAll { it.value.owner?.live == false }
        val retiredCover = coveredOwner?.live == false
        val previous = serial
        if (retiredCover) {
            coveredField = null
            coveredOwner = null
        }
        try { withdraw() } finally {
            // Reusing a TextField in a new mount cannot transfer the old native edit token.
            if (placed?.owner?.live == false || retiredCover && serial == previous) finishText()
        }
    }

    /** Committing an editor can synchronously replace the button, page, or modal. */
    fun afterEditing(hit: Hit, current: () -> Hit?): Hit? {
        val command = hit.submission
        if (command != null) return hit.takeIf { request === command && !peer.composing && surface.canAct && hit.owner?.live != false }
        if (request == null) return hit.takeIf { surface.canAct && hit.owner?.live != false }
        val token = serial
        val modal = traversal.modal
        val modalOwner = traversal.modalOwner
        finishText()
        fun valid() = surface.canAct && token == serial && request == null && hit.owner?.live != false &&
            modal == traversal.modal && modalOwner === traversal.modalOwner && !surface.inputCovered
        if (!valid()) return null
        if (!surface.staleModel && hit in surface.targets) return hit
        if (!surface.refreshActions() || !valid()) return null
        return current()?.takeIf(hit::matchesButton)
    }

    fun namedField(scene: Scene, field: TextField, box: Rect, style: FieldStyle, id: String): Rect? {
        if (scene.controls.fieldCovered(box)) {
            if (scene.acceptsInput && focused === field) {
                coveredField = field
                coveredOwner = scene.controls.inputOwner
            }
            return null
        }
        val visible = scene.controls.fieldBounds(field, box, focused === field, focused === field && cover == null, id) ?: return null
        if (scene.acceptsInput) {
            fields[field] = Placement(visible, style, density, id, scene.controls.inputOwner, scene.scoped(null), field.label)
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
        val initial = if (box.w > 0 && box.h > 0) Placement(box, style, density, field.id, label = field.label) else null
        focus(field, initial)
    }

    /** A scroll is not an editing session. Wait for a fresh, clipped native
     * placement before granting the field commands or a native token. */
    fun acceptMove(move: FocusMove) {
        val stop = move.destination as TabStop
        val field = stop.field ?: return
        val placement = fields[field] ?: return
        if (request != null || !move.owner.live || placement.owner !== move.owner ||
            placement.id != stop.id || placement.subject != stop.subject || surface.inputCovered ||
            surface.regions.pendingLayer || peer.composing || !surface.open) return
        serial++
        request = EditRequest(field, false)
        selectOnAttach = move.selectAll
        updates.focusChanged()
    }

    private fun reveal(entry: TabEntry, selectAll: Boolean): Boolean {
        val owner = entry.owner ?: return false
        val stop = entry.stop ?: return false
        if (peer.composing || !surface.canAct || !surface.regions.canMoveFocus(owner)) return true
        if (entry.reveal?.invoke(false) != true && traversal.move?.field == null) {
            // A freshly remounted visible editor already has its own placement,
            // even if detaching the old one requested another frame.
            if (stop.field in fields) return false
            if (!surface.staleBindings) return true
        }
        surface.nativeViews?.releaseFocus()
        finishText()
        if (focused != null || !surface.canAct || !surface.regions.canMoveFocus(owner)) return true
        traversal.requestField(owner, stop, selectAll)
        surface.refreshActions()
        if (focused === stop.field && placed == null) arrange()
        return true
    }

    private fun canFocus(field: TextField, selectAll: Boolean): Boolean {
        if (selectAll && peer.composing) return false
        updates.measureIfNeeded()
        // Scene.modal() clears earlier registrations. Only its own fields remain.
        // A separate host overlay owns input outside this scene.
        if (!surface.open || (surface.relayout != null || traversal.modal) && field !in fields) return false
        return !selectAll || !surface.inputCovered
    }

    fun focusFromReader(field: TextField, active: (() -> Boolean)?) = focus(field, null, active = active)

    private fun focus(
        field: TextField, initial: Placement?, selectAll: Boolean = false, active: (() -> Boolean)? = null,
        declared: TabEntry? = null,
    ) {
        if (!surface.open) return
        if (initial == null && active == null && surface.regions.hasTabProvider) {
            // A new row may have been added since the last declaration. A
            // host without a layout driver still owns pre-placement requests.
            if (declared == null && surface.staleModel && field !in fields) surface.refreshActions()
            val entry = declared ?: surface.controlTable.field(field)
            if (entry != null && reveal(entry, selectAll)) return
        }
        // Keep an already published target distinct from a new, pre-layout focus request.
        // Ending another edit can synchronously unmount the page selected by Tab or a reader.
        // An explicit, host-positioned editor may have been present only because its
        // previous session was focused. A new programmatic request owns its own rectangle.
        val previous = fields[field]?.takeUnless {
            initial != null && focused == null && it.owner == null && surface.relayout == null &&
                !traversal.modal && !surface.inputCovered
        }
        val requested = previous?.owner
        if (previous != null && surface.staleBindings && surface.staleModel && !surface.refreshActions()) return
        if (previous != null && fields[field] == null) return
        if ((focused !== field || selectAll) && !canFocus(field, selectAll)) return
        surface.nativeViews?.releaseFocus()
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
        if (previous != null && surface.staleModel && !surface.refreshActions()) return
        if (previous != null && fields[field] == null) return
        if (!surface.open || focused != null || !canFocus(field, selectAll) || active?.invoke() == false) return
        traversal.leave()
        if (active?.invoke() == false || requested?.live == false) return
        // An embedded field already owns commands while waiting for its first placement.
        // A callback can finish and request the very same field again before either is painted.
        serial++
        val session = EditRequest(field, previous == null && (initial != null || surface.relayout == null))
        request = session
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
        } else {
            if (old.label != next.label) peer.editorLabelChanged(next.label)
            if (placed === next) peer.place(next.box, next.style)
        }
        updateVisibility()
    }

    fun endFrame() = arrange()

    fun reposition() {
        if (surface.open) placed?.let { peer.place(it.box, it.style) }
    }

    fun updateVisibility() {
        val box = placed?.box ?: return
        val hidden = surface.frameRecovery.failed || coveredField === focused || cover?.intersects(box) == true
        if (hidden == obscured) return
        obscured = hidden
        peer.showEditor(!hidden)
    }

    fun resume() {
        if (surface.open && !obscured && editing != null) peer.showEditor(true)
    }

    /** Only the current native editor may report confirmed text. */
    fun changed(token: Int, text: String) {
        if (surface.open && serial == token && placed?.owner?.live != false) updates.changing(bounds) {
            if (editing?.update(text) == true) {
                controls.unfocus()
                surface.invalidateContent()
            }
        }
    }

    fun finishText() {
        val field = focused ?: return
        val attached = placed
        // Detaching the native editor may synchronously send text, focus and close notifications.
        request = null
        selectOnAttach = false
        coveredField = null
        coveredOwner = null
        placed = null
        obscured = false
        updates.changing(attached?.box) {
            if (attached != null) peer.endEdit()?.let(field::update)
            field.onEnd()
            surface.invalidateContent()
        }
    }

    fun setText(field: TextField, value: String): Boolean {
        if (!surface.open || focused === field && peer.composing) return false
        val resume = focused === field
        // The native editor owns the text while attached. Detach it before changing the model.
        if (resume) finishText()
        if (!surface.open) return false
        if (field.assign(value)) surface.invalidateContent()
        // onEnd may have moved focus elsewhere. Only continue an editor that is still wanted.
        if (resume && focused == null) focus(field)
        return true
    }

    /** Null means that the page or the application owns the remaining shortcut. */
    fun key(event: Key, tab: Boolean, fieldCommand: Boolean, content: SurfaceContent): Boolean? {
        val waiting = traversal.move?.field
        val field = waiting ?: focused
        if (tab && (field != null || surface.keyboardNavigation || traversal.modal)) {
            // An embedded editor may already have focus before its first frame replaces the old Tab order.
            if (waiting == null && field != null && field !== coveredField && surface.relayout == null &&
                (surface.staleModel || field !in fields))
                return placed == null || !field.multiline
            val ready = !surface.staleBindings || waiting == null && surface.refreshActions()
            if (!ready && surface.staleModel) return field != null || traversal.modal
            val list = surface.controlTable.order(fieldsOnly = true)
            if (list.size == 1 && field != null && field in fields) return !field.multiline
            if (list.isEmpty() && field != null && surface.relayout != null) {
                finishText()
                return true
            }
            val next = list.nextTab(event.shift) { it.field === field }
            if (next != null) {
                if (!ready && next.stop == null) return field != null || traversal.modal
                focus(checkNotNull(next.field), null, declared = next)
                return true
            }
        }
        if (field != null && field !== coveredField) {
            val owner = fields[field]?.owner ?: placed?.owner
            if (fieldCommand) {
                // An editor requested before a region declares it may be
                // dismissed, but cannot submit an unconfirmed field.
                if (event.name == "enter" && placed == null && field !in fields &&
                    surface.regions.hasTabProvider) return true
                // An embedded host may replace this already mounted editor in its next
                // frame. Preserve first-paint commands and IME/multiline editing.
                if (event.name == "enter" && surface.staleModel && field in fields &&
                    (event.command || !field.multiline)) return true
                if (surface.relayout != null && field !in fields) {
                    finishText()
                    return true
                }
                val token = serial
                if (surface.regions.fieldKey(field, owner, event, content)) return true
                // The callback may have closed the view or installed a new editor, even for the same field.
                if (!surface.open || focused !== field || token != serial) return true
            }
            val accepted = event.name == "enter" && (event.command || !field.multiline)
            if (event.name == "escape" || accepted) {
                if (accepted) request?.let(::submit) else finishText()
                return true
            }
            if (event.name != "f1" && (!event.command || event.name in editingKeys)) return false
        }
        return null
    }

    /** A submit belongs to the editing session that accepted it. The final text and
     * onEnd may invalidate the layout, synchronously retire this owner or open another edit. */
    fun submit(action: EditRequest) {
        if (!surface.canAct || request !== action || peer.composing || surface.inputCovered) return
        val field = action.field
        val original = fields[field]
        if (original != null && surface.staleModel) return
        val owner = original?.owner ?: placed?.owner
        val token = serial
        val modal = traversal.modal
        val modalOwner = traversal.modalOwner
        fun valid() = surface.canAct && serial == token && request == null && owner?.live != false &&
            !surface.inputCovered && traversal.modal == modal && traversal.modalOwner === modalOwner
        finishText()
        if (!valid()) return
        if (original != null) {
            if (surface.staleModel && !surface.refreshActions() || !valid()) return
            val next = fields[field]
            if (next == null) {
                // A host may declare a temporary editor only while it owns focus.
                if (!action.transient || owner != null || fields.values.any { it.id == original.id }) return
            } else if (next.owner !== owner || next.id != original.id || next.subject != original.subject) return
        }
        field.onSubmit()
    }

    private companion object {
        val editingKeys = setOf("a", "c", "x", "v", "z", "y")
    }
}
