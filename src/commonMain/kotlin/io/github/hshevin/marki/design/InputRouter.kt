package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import io.github.hshevin.marki.spi.*

/** Implemented by the control that owns the behavior. Never retain a Frame or Scene here. */
internal interface InputTarget {
    /** Reuse keyboard ownership only across declarations of the same logical object. */
    val identity: Any get() = this
    /** Mounted selection, updated by deliberate navigation but never by a fresh provider lookup. */
    val activation: Any? get() = null
    val keyboard: Boolean get() = false
    val whenAlone: Boolean get() = false
    /** A page scroll owner is a last resort, after a list or table has claimed keys. */
    val pageFallback: Boolean get() = false
    val scrollable: Boolean get() = false
    fun key(event: Key, focus: KeyFocus): Boolean = false
    fun wheel(dx: Double, dy: Double): Boolean = false
    fun owns(field: TextField): Boolean = false
    fun fieldKey(field: TextField, event: Key): Boolean = false
    fun detach() {}
}

/** A provider may own directional navigation for its semantic children. Only
 * the owner can interpret a destination or match it against new declarations. */
internal interface FocusTarget : InputTarget {
    fun move(event: Key, from: SemanticNode?, destination: FocusDestination?): Boolean
    fun matches(scene: Scene, id: String, destination: FocusDestination): Boolean
}

internal interface FocusDestination {
    val ownerId: String
}

internal class KeyFocus(val focused: Boolean, val active: Boolean, val parentScrolls: Boolean) {
    fun paging(event: Key) = parentScrolls && (event.name == "pageUp" || event.name == "pageDown")
}

/** A painted modal replaces the page's routes. An immediate layer takes precedence even
 * between the opening action and its first paint. */
internal interface InputLayer {
    val exiting: Boolean get() = false
    fun escape(): Boolean
    fun key(event: Key): Boolean
    fun wheel(delta: Double)
}

internal interface WheelArea {
    val owner: InputRoute?
    fun contains(point: Pt): Boolean
}

private class Cover(
    override val owner: InputRoute?, private val bounds: Rect, private val precise: ((Pt) -> Boolean)?,
) : WheelArea {
    override fun contains(point: Pt) = bounds.contains(point) && precise?.invoke(point) != false
}

internal class InputRoute(
    val id: String, val scope: String?, val target: InputTarget, val parent: InputRoute?,
    private val area: Rect?, private val mapping: InputProjection?, val port: ScrollPort,
) : WheelArea {
    override val owner get() = this
    val handlesKeys: Boolean = target.keyboard || parent?.handlesKeys == true
    val visible get() = area != null
    val projected get() = area?.let { if (mapping == null) it else mapping.project(it) }
    override fun contains(point: Pt) = area != null && (mapping?.inside(point, area) ?: area.contains(point))
    fun replaces(old: InputRoute) = id == old.id && scope == old.scope && target.identity === old.target.identity
}

private class Routes {
    val controls = mutableListOf<ControlLayout>()
    val entries = mutableMapOf<String, InputRoute>()
    val fields = mutableMapOf<TextField, InputRoute>()
    val descendants = mutableMapOf<String, InputRoute>()
    val files = mutableListOf<WheelArea>()
    val wheel = mutableListOf<WheelArea>()
    var layer: InputLayer? = null
    fun clear() {
        for (entry in entries.values) entry.target.detach()
        entries.clear()
        fields.clear()
        descendants.clear()
        wheel.clear()
        files.clear()
        layer = null
        controls.clear()
    }
}

/** Double-buffer registration, not the handlers' mutable models. A synchronous callback
 * can replace or clear this page. In that case never bubble into the old parent. */
internal class InputRouter(private val state: UiState, private val priority: () -> InputLayer?) : RegionInput, FileInput, FocusTraversal, TabTraversal {
    override val hasSelection get() = active != null
    override val hasPriority get() = priority() != null || current.layer != null
    override val keyCandidate get() = hasPriority || state.scroll.maximum > 0 || current.entries.values.any { it.target.keyboard }
    override fun blur() = state.blur()
    override fun unmount() = state.clear()
    private val host get() = state.host
    private var current = Routes()
    private var next = Routes()
    private var active: InputRoute? = null
    // A wheel move directs subsequent keys without moving the reader's cursor. Even
    // an explicit focus request for the very same serial takes precedence again.
    private var wheelFocus: Long? = null
    private var region: Rect? = null
    private var visible: Rect? = null
    private var popupArea: Rect? = null
    var scope: String? = null
        private set

    fun acceptsPopup(anchor: Rect): Boolean = !collecting && visible != null && mapping == null &&
        popupArea?.let { anchor.popupAnchorIn(it) } != null

    private var mapping: InputProjection? = null
    private var revision = 0L
    var collecting = false
        private set
    fun controls(layout: ControlLayout) { next.controls += layout }
    override fun tabStops(fields: Boolean, visit: (TabStop, (Boolean) -> Boolean) -> Unit) {
        if (!collecting && visible != null && current.layer?.exiting != true) {
            for (layout in current.controls) layout.visit(fields, visit)
        }
    }
    val retained get() = current.controls.isNotEmpty() || current.entries.isNotEmpty() || current.layer != null

    fun begin() { collecting = true }
    fun bind(route: InputRoute) {
        check(collecting)
        check(route.id !in next.entries) { "Duplicate input route ${route.id}" }
        next.entries[route.id] = route
        if (route.target is DropInput || route.target is DragInput) next.files += route
        if (route.target.scrollable) next.wheel += route
    }
    fun needsCover(parent: InputRoute?): Boolean =
        next.wheel.isNotEmpty() && next.wheel.last() !== parent ||
            next.files.isNotEmpty() && next.files.last() !== parent
    fun cover(parent: InputRoute?, scene: Scene, start: Int) {
        if (scene.hitCount <= start || !needsCover(parent)) return
        scene.hitRegionsSince(start) { bounds, precise ->
            val cover = Cover(parent, bounds, precise)
            if (next.wheel.isNotEmpty()) next.wheel += cover
            if (next.files.isNotEmpty()) next.files += cover
        }
    }
    fun field(field: TextField, id: String) {
        check(collecting)
        val route = next.entries.getValue(id)
        check(next.fields.put(field, route) == null) { "Duplicate field command for ${field.id}" }
    }
    // A plain child can have a semantic focus or native editor without its own route.
    // Explicit field handlers (e.g. validation) precede enclosing command handlers.
    fun enclose(id: String, field: TextField?, parent: InputRoute) {
        if (parent.handlesKeys) next.descendants[id] = parent
        if (field != null) next.fields.getOrPut(field) { parent }
    }
    fun modal(layer: InputLayer) {
        next.clear()
        next.layer = layer
    }
    fun publish(scene: Scene, bounds: Rect, popupBounds: Rect?) {
        val old = current
        current = next
        next = old
        active = active?.let { previous -> current.entries[previous.id]?.takeIf { it.replaces(previous) } }
        if (active == null) wheelFocus = null
        region = bounds
        scope = scene.scoped(null)
        visible = scene.nativeClip(bounds)
        popupArea = if (popupBounds == null) visible else scene.nativeClip(popupBounds)
        mapping = scene.inputProjection
        revision++
    }
    fun finish() {
        collecting = false
        next.clear()
    }
    fun clear() {
        active = null
        wheelFocus = null
        region = null
        visible = null
        popupArea = null
        scope = null
        mapping = null
        revision++
        current.clear()
        next.clear()
    }
    operator fun get(id: String) = current.entries[id]?.target

    fun focusTarget(id: String): FocusTarget? {
        val surface = host ?: return null
        fun available() = !collecting && state.liveInputs && priority() == null &&
            current.layer?.exiting != true && surface.focused == null
        if (!available()) return null
        val validity = surface.inputValidity
        if ((validity.staleModel || validity.staleBindings && state.binding.destination == null) &&
            !surface.refreshActions()) return null
        if (!available()) return null
        return current.entries[id]?.target as? FocusTarget
    }

    override fun moveFocus(event: Key, from: SemanticNode?, destination: Any?): Boolean {
        val pending = destination as? FocusDestination
        val id = pending?.ownerId ?: from?.info?.parent ?: return false
        if (current.entries[id]?.target !is FocusTarget) return false
        val target = focusTarget(id) ?: return true
        // The refresh may itself have published the preceding move. Advance
        // from that verified node, never from the previous page's focus.
        val live = host?.visualFocus
        if (pending != null && state.binding.destination === pending) return target.move(event, null, pending)
        if (live == null || live.info.parent != id || from != null && live.serial != from.serial) return true
        return target.move(event, live, null)
    }

    fun acceptsFocus(scene: Scene, parent: String, id: String): Boolean {
        val destination = state.binding.destination as? FocusDestination ?: return false
        if (!collecting || parent != destination.ownerId || priority() != null) return false
        val target = next.entries[parent]?.target as? FocusTarget ?: return false
        return target.matches(scene, id, destination) && state.binding.acceptFocus(scene, destination, id)
    }

    fun activate(id: String) {
        active = current.entries[id]
        if (active != null) state.selectRegion()
    }

    fun reveal(id: String, top: Double, bottom: Double) {
        val origin = region?.y ?: return
        current.entries[id]?.port?.reveal(top - origin, bottom - origin)
    }

    override fun fieldKey(field: TextField, event: Key): Boolean {
        if (collecting || !state.liveInputs || priority() != null) return false
        val layer = current.layer
        val target = current.fields[field]
        if (host?.inputValidity?.staleModel == true && host?.editing === field) {
            return target != null || event.name == "escape" && layer != null
        }
        val ticket = revision
        val session = host?.editIdentity(field)
        var route = target
        while (route != null) {
            if (route.target.fieldKey(field, event) || changed(ticket) || host?.editIdentity(field) !== session) return true
            route = route.parent
        }
        return event.name == "escape" && layer?.escape() == true
    }

    private fun keyboardFocus(serial: Long): InputRoute? {
        val nodes = host?.semantics?.nodes ?: return null
        var node = nodes.firstOrNull { it.serial == serial && it.info.enabled && !it.info.offscreen } ?: return null
        // Collection children have separate ids. Follow the actual semantic parents
        // instead of inferring an owner from an id prefix.
        while (true) {
            (current.entries[node.info.id] ?: current.descendants[node.info.id])?.let { return it }
            if (node.parent == 0L) return null
            node = nodes.firstOrNull { it.serial == node.parent } ?: return null
        }
    }

    private fun atKeyboard(serial: Long?): InputRoute? {
        if (serial != null) return keyboardFocus(serial)
        active?.let { return it }
        val candidates = current.entries.values
        if (candidates.any { it.target.whenAlone }) return candidates.singleOrNull { it.target.whenAlone }
        return candidates.singleOrNull { it.visible && it.target.pageFallback }
    }

    override fun key(event: Key): Boolean {
        if (collecting || !state.liveInputs) return false
        val serial = host?.navigationFocus?.takeUnless {
            wheelFocus == host?.navigationRevision && keyboardFocus(it) !== active
        }
        val overlay = priority()
        val pending = host?.inputValidity?.needsLayout == true
        val activate = pending && !event.command && !event.alt && !event.control &&
            (event.name == "space" || event.name == "enter" || event.name == "f2")
        val prior = if (activate) atKeyboard(serial) else null
        val selection = prior?.target?.activation
        if (pending) host?.refreshActions()
        if (overlay != null && priority() !== overlay) return true
        if (!state.liveInputs) return activate && prior != null
        priority()?.let {
            if (host?.inputValidity?.staleModel != true) return it.key(event)
            if (event.name == "escape") it.escape()
            return true
        }
        val layer = current.layer
        val modified = event.command || event.alt || event.control
        if (host?.inputValidity?.staleBindings == true) {
            if (layer != null) return true
            return !modified && current.entries.values.any { it.target.keyboard } && when (event.name) {
                "space", "enter", "home", "end", "up", "down", "left", "right", "pageUp", "pageDown", "f2" -> true
                else -> false
            }
        }
        if (event.name == "escape" && layer != null) return layer.escape()
        if (layer?.exiting == true) return true
        var route = atKeyboard(serial)
        if (activate && route !== prior && (route == null || prior == null ||
                !route.replaces(prior) || selection != route.target.activation)) return true
        val focus = route.takeIf { serial != null }
        if (serial != null) active = focus
        val ticket = revision
        while (route != null) {
            if (route.target.keyboard) {
                val status = KeyFocus(focus === route, active === route, route.port.scrollable)
                if (route.target.key(event, status) || changed(ticket)) return true
            }
            route = route.parent
        }
        if (modified || event.shift) return false
        return layer?.key(event) ?: page(event)
    }

    private fun changed(ticket: Long) = revision != ticket || priority() != null ||
        host?.closed == true || host?.inputValidity?.staleModel == true

    private fun page(event: Key): Boolean {
        val scroll = state.scroll
        if (scroll.maximum <= 0) return false
        if (event.name !in pageKeys) return false
        if (scroll.movePage(event)) state.invalidate()
        return true
    }

    override val hasFileTargets get() = current.files.any { it.owner?.target is DropInput }

    private inline fun <reified T : InputTarget> fileRoute(at: Pt): InputRoute? {
        if (collecting || !state.liveInputs || priority() != null || current.layer?.exiting == true) return null
        var route = current.files.lastOrNull { it.contains(at) }?.owner
        while (route != null) {
            if (route.target is T && route.contains(at)) return route
            route = route.parent
        }
        return null
    }

    override fun fileSource(at: Pt): FileSource? {
        val route = fileRoute<DragInput>(at) ?: return null
        val drag = route.target as DragInput
        return FileSource(this, route.id, route.scope, drag.paths, drag.image, drag.ended)
    }

    override fun fileTarget(at: Pt): FileTarget? {
        val route = fileRoute<DropInput>(at) ?: return null
        val area = route.projected ?: return null
        val input = route.target as DropInput
        return FileTarget(this, route.id, route.scope, area, input.action, input.incoming)
    }

    override fun contains(at: Pt): Boolean {
        val area = (if (priority() == null) visible else popupArea) ?: return false
        return mapping?.inside(at, area) ?: area.contains(at)
    }

    override fun scroll(at: Pt, dx: Double, dy: Double): Boolean {
        if (collecting || !state.liveInputs || !contains(at)) return false
        val overlay = priority()
        if (host?.inputValidity?.needsLayout == true) host?.refreshActions()
        if (!state.liveInputs || !contains(at) || host?.inputValidity?.staleModel == true || overlay !== priority()) return true
        priority()?.let { it.wheel(dy); return true }
        val layer = current.layer
        if (layer?.exiting == true) return true
        var route = current.wheel.lastOrNull { it.contains(at) }?.owner
        val ticket = revision
        while (route != null) {
            if (route.target.scrollable && route.contains(at)) {
                val before = host?.navigationRevision
                if (route.target.wheel(dx, dy)) {
                    if (ticket == revision) {
                        if (active === route) {
                            wheelFocus = before
                            state.selectRegion(wheel = true)
                        }
                        state.invalidate()
                    }
                    return true
                }
                if (changed(ticket)) return true
            }
            route = route.parent
        }
        if (layer != null) layer.wheel(dy)
        else if (state.scroll.scroll(dy)) state.invalidate()
        else return false
        return true
    }
}
