package io.github.hshevin.marki

import io.github.hshevin.marki.spi.RegionBinding
import io.github.hshevin.marki.spi.FocusTraversal
import io.github.hshevin.marki.spi.TabTraversal

/** A single table per surface, shared by measured windows and host-painted views.
 * Only a completed layout can withdraw an absent region. An explicit clear is immediate.
 * No view, native canvas, declaration, or reader tree is copied into this table. */
internal class SurfaceRegions(private val surface: Surface) {
    private class Slot(
        val owner: InputOwner, val binding: RegionBinding, val opaque: Boolean, val firstHit: Int,
    ) {
        val receiver get() = binding.receiver
    }
    private class Dispatch(val slot: Slot?) { var offered = false }
    private var current = mutableListOf<Slot>()
    private var next = mutableListOf<Slot>()
    private var collecting = false
    private var selected: InputOwner? = null
    private var wheelVersion: Long? = null
    private var dispatch: Dispatch? = null

    fun begin() { collecting = true }
    val checkpoint get() = next.size
    fun rollback(mark: Int) {
        while (next.size > mark) next.removeAt(next.lastIndex)
    }

    fun mount(owner: InputOwner, binding: RegionBinding, opaque: Boolean) {
        if (!collecting || surface.closed) return
        next += Slot(owner, binding, opaque, surface.targets.size)
    }

    fun finish(success: Boolean) {
        collecting = false
        if (!success || surface.closed) return next.clear()
        val previous = current
        current = next
        next = previous
        var failure: Throwable? = null
        try {
            for (slot in previous) if (find(slot.owner) == null)
                failure = failure.releasing { slot.binding.unmount(slot.owner) }
            if (find(selected) == null) select(null)
        } finally { previous.clear() }
        failure?.let { throw it }
    }

    fun retire() {
        // An explicit parent clear also invalidates its nested mounts. Withdraw the
        // complete suffix of dead owners before a disposer reenters this surface.
        val withdrawn = current.filter { !it.owner.live }
        current.removeAll { !it.owner.live }
        if (selected?.live == false) select(null)
        var failure: Throwable? = null
        for (slot in withdrawn) failure = failure.releasing { slot.binding.unmount(slot.owner) }
        failure?.let { throw it }
    }

    fun close() {
        selected = null
        wheelVersion = null
        next.clear()
        current.clear()
    }

    private fun find(owner: InputOwner?) =
        if (owner?.live != true) null else current.lastOrNull { it.owner === owner }

    fun select(owner: InputOwner?, wheel: Boolean = false) {
        selected = owner
        wheelVersion = if (wheel) surface.keyFocusVersion else null
    }

    private fun priority(): Slot? {
        if (surface.inputCovered) return null
        if (surface.hasModal) return find(surface.modalInput)?.takeIf { it.receiver.hasPriority }
        return current.lastOrNull { it.owner.live && it.receiver.hasPriority }
    }

    /** Only a published mount can open a new layer. Include menus waiting for their first paint. */
    fun canPresentPopup(owner: InputOwner, replacing: Boolean = false): Boolean {
        if (collecting || find(owner) == null) return false
        val previous = if (replacing) owner else null
        return surface.canPresentPopup(previous) && priority()?.owner === previous
    }

    val pendingLayer get() = !surface.hasModal && priority() != null

    /** A named dialog owns traversal just as it owns its Tab order. Never
     * forward a move to the covered page, a menu, or a sibling region. */
    fun canMoveFocus(owner: InputOwner): Boolean {
        if (collecting || surface.inputCovered || find(owner) == null) return false
        if (surface.hasModal) return surface.access.navigable && surface.modalInput === owner
        return priority() == null
    }

    val hasTabProvider get() = current.any { it.owner.live && it.receiver is TabTraversal }

    /** Merge layout-only stops around their visible neighbours. Keep native
     * fields and dynamically published items in their original relative order. */
    fun tabOrder(visible: List<TabEntry>, fields: Boolean): List<TabEntry> {
        val result = visible.toMutableList()
        var cursor = 0
        for (slot in current) {
            val provider = slot.receiver as? TabTraversal ?: continue
            if (!canMoveFocus(slot.owner)) continue
            val mounted = visible.filter { it.owner === slot.owner }
            val singles = mounted.filter { it.block == null }.associateBy { it.id }
            val blocks = mounted.filter { it.block != null }.groupBy { it.block }
            val missing = mutableListOf<TabEntry>()
            provider.tabStops(fields) { stop, reveal ->
                val members = if (stop.block) blocks[stop.id] else null
                val entry = if (stop.block) members?.firstOrNull() else singles[stop.id]
                if (entry == null) missing += TabEntry(slot.owner, stop.id, stop.field, stop = stop, reveal = reveal)
                else {
                    if (members == null) {
                        entry.stop = stop
                        entry.reveal = reveal
                    } else for (member in members) {
                        member.stop = stop
                        member.reveal = reveal
                    }
                    if (missing.isNotEmpty()) {
                        result.addAll(result.indexOf(entry), missing)
                        missing.clear()
                    }
                }
            }
            val end = result.indexOfLast { it.owner === slot.owner }
            if (end >= 0) cursor = end + 1
            result.addAll(cursor, missing)
            cursor += missing.size
        }
        return result
    }

    fun moveFocus(owner: InputOwner, event: Key, from: SemanticNode?, destination: Any?): Boolean {
        if (!canMoveFocus(owner)) return false
        val slot = find(owner) ?: return false
        val provider = slot.receiver as? FocusTraversal ?: return false
        return provider.moveFocus(event, from, destination)
    }

    private fun keyboard(): Slot? {
        if (surface.inputCovered || surface.hasModal) return null
        if (wheelVersion != surface.keyFocusVersion) {
            val focused = surface.keyFocus
            if (focused != null) return find(surface.inputOwner(focused))
        }
        return find(selected) ?: current.singleOrNull { it.owner.live && it.receiver.keyCandidate }
    }

    /** Legacy hosts may still forward a key or wheel to one or more regions themselves.
     * A forwarding call can claim only the chosen receiver, once per physical event. */
    fun offer(binding: RegionBinding): Boolean {
        if (collecting || surface.closed || surface.inputCovered) return false
        // Explicitly routed panels retain their own coordinate conversion and dispatch.
        if (current.none { it.binding === binding }) return true
        val event = dispatch ?: return priority()?.let { it.binding === binding } ?: !surface.hasModal
        if (event.offered || event.slot?.binding !== binding || !event.slot.owner.live) return false
        event.offered = true
        return true
    }

    private inline fun <R> delivering(slot: Slot?, run: (Dispatch) -> R): R {
        val saved = dispatch
        val event = Dispatch(slot)
        dispatch = event
        return try { run(event) } finally { dispatch = saved }
    }

    fun key(event: Key, host: SurfaceContent): Boolean {
        if (current.isEmpty()) return host.key(event)
        val modal = priority()
        val slot = modal ?: keyboard()
        return delivering(slot) { attempt ->
            // Modal keys win before the first paint. Reserve shortcuts for the application;
            // only an explicit selection gets first refusal on plain navigation keys.
            if (modal != null) {
                attempt.offered = true
                if (modal.receiver.key(event) || !event.command && !event.alt && !event.control) return@delivering true
            } else if (slot != null && !event.command && !event.control && !event.alt && !event.shift &&
                (surface.keyFocus != null || slot.receiver.hasSelection) && event.name in navigation) {
                attempt.offered = true
                if (slot.receiver.key(event)) return@delivering true
            }
            if (!surface.open) return@delivering true
            if (host.key(event)) return@delivering true
            if (attempt.offered || slot == null || !slot.owner.live || !surface.open) return@delivering false
            attempt.offered = true
            slot.receiver.key(event)
        }
    }

    fun fieldKey(field: TextField, owner: InputOwner?, event: Key, host: SurfaceContent): Boolean {
        if (current.isEmpty()) return host.fieldKey(field, event)
        val slot = priority() ?: find(owner)
        val session = surface.requestFor(field)
        return delivering(slot) { attempt ->
            if (host.fieldKey(field, event) || surface.requestFor(field) !== session) return@delivering true
            if (attempt.offered || slot == null || !slot.owner.live || !surface.open || surface.focused !== field)
                return@delivering false
            attempt.offered = true
            slot.receiver.fieldKey(field, event)
        }
    }

    fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean, host: SurfaceContent) {
        if (current.isEmpty()) return host.wheel(at, dx, dy, zoom)
        val modal = priority()
        val hits = surface.targets
        val hitIndex = hits.indexOfLast { it.at.contains(at) && it.precise?.invoke(at) != false }
        val hit = hits.getOrNull(hitIndex)
        val slot = modal ?: if (surface.inputCovered || surface.hasModal || zoom) null else
            current.lastOrNull { it.owner.live && (hit == null || hit.owner === it.owner ||
                it.opaque && hitIndex < it.firstHit) && it.receiver.contains(at) }
        delivering(slot) { attempt ->
            if (slot != null) {
                attempt.offered = true
                if (modal != null && zoom) return@delivering
                var next: Slot? = slot
                while (next != null) {
                    if (next.receiver.scroll(at, dx, dy) || modal != null ||
                        !next.owner.live || !surface.open || priority() != null) return@delivering
                    // A child at its limit can only hand off to an actual ancestor.
                    next = find(next.owner.parent)?.takeIf { it.receiver.contains(at) }
                }
            }
            if (surface.open) host.wheel(at, dx, dy, zoom)
        }
    }

    private companion object {
        val navigation = setOf("up", "down", "left", "right", "home", "end", "pageUp", "pageDown", "enter", "space")
    }

    fun blur() {
        for (slot in current.toList()) if (slot.owner.live) slot.receiver.blur()
    }
}
