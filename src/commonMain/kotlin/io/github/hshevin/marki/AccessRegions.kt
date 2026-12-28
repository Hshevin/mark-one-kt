package io.github.hshevin.marki

// A queued request may outlive both its native provider and the region at its destination.
// Keep only these tokens while waiting for a frame, never the providers or their callbacks.
internal class AccessLifetime : () -> Boolean {
    private var active = true
    override fun invoke() = active
    fun retire() { active = false }
}

/** Propagate ownership through nested regions and the next UI turn of a dirty embedded view. */
internal fun AccessibilitySource.performWhileActive(
    serial: Long, act: Act, text: String?, active: () -> Boolean,
): Boolean {
    if (!active()) return false
    return when (this) {
        is Controls -> dispatch(serial, act, text, active) { it.run() }
        is Surface -> performInRegion(serial, act, text, active)
        is AccessRegions -> dispatch(serial, act, text, active)
        else -> perform(serial, act, text)
    }
}

/**
 * A persistent part of an embedded host. [origin] is in host logical units. Change [subject]
 * when reusing the same [source] for a different document, even when its controls look identical.
 */
data class AccessRegion(
    val id: String, val source: AccessibilitySource, val origin: Pt = Pt.ZERO, val subject: String? = null,
)

/**
 * One native accessibility root for several simultaneously visible sources. Call [update] on
 * the UI thread, in drawing order, after painting and immediately when a source is removed.
 * Children retain their own drawing callbacks and lifetime. No child tree is requested until
 * [enableSemantics]. An exclusive popup should replace this source at the native bridge.
 */
class AccessRegions : AccessibilitySource {
    private data class Route(val id: String, val lifetime: AccessLifetime, val serial: Long)
    private class Part(var region: AccessRegion) {
        val lifetime = AccessLifetime()
        val prefix = region.id.replace("%", "%25").replace("/", "%2F") + "/"
        var enabled = false
        var frame = Semantics.EMPTY

        fun owns(next: AccessRegion) = region.source === next.source && region.subject == next.subject
    }

    private val tree = SemanticTree()
    private var parts: Map<String, Part> = emptyMap()
    private var enabled = false
    private var dirty = false
    private var focused: String? = null
    private var preferred: AccessLifetime? = null

    /**
     * Replace the complete list. Ids must be unique. Moving or reordering a region keeps its
     * objects alive. Removal, a different source instance or a different subject retires them.
     * [focusedRegion] restricts focus to that region. Otherwise the last reader focus wins,
     * falling back to the frontmost source with a focus.
     */
    fun update(regions: List<AccessRegion>, focusedRegion: String? = null) {
        if (focused == focusedRegion && unchanged(regions)) return
        val next = linkedMapOf<String, Part>()
        for (region in regions) {
            require(region.id.isNotBlank() && region.id !in next) { "Expected a unique, nonblank region id: ${region.id}" }
            require(region.origin.x.isFinite() && region.origin.y.isFinite()) { "Expected a finite region origin" }
            val source = region.source
            require(source !is AccessRegions || !source.contains(this)) { "Cyclic access regions" }
            next[region.id] = parts[region.id]?.takeIf { it.owns(region) } ?: Part(region)
        }
        // Validate the entire list before changing any live origin or retiring a route.
        for (region in regions) next.getValue(region.id).region = region
        for ((id, part) in parts) {
            if (next[id] !== part) part.lifetime.retire()
        }
        parts = next
        focused = focusedRegion
        dirty = true
        if (next.isEmpty()) tree.clear()
        if (enabled) enableChildren()
    }

    private fun unchanged(regions: List<AccessRegion>): Boolean {
        if (parts.size != regions.size) return false
        val previous = parts.values.iterator()
        for (region in regions) {
            val part = previous.next()
            if (part.region.id != region.id || !part.owns(region) || part.region.origin != region.origin) return false
        }
        return true
    }

    /** Retire all identities without closing the children's views or disabling future queries. */
    fun clear() = update(emptyList())

    private fun contains(target: AccessRegions): Boolean = this === target || parts.values.any {
        val source = it.region.source
        source is AccessRegions && source.contains(target)
    }

    override fun enableSemantics() {
        if (enabled) return
        enabled = true
        enableChildren()
    }

    private fun enableChildren() {
        // A request for a frame can synchronously redraw, replace a region or close the host.
        for (part in parts.values) {
            if (part.enabled || !part.lifetime()) continue
            part.enabled = true
            part.region.source.enableSemantics()
        }
    }

    override val semantics: Semantics
        get() {
            if (!enabled) return Semantics.EMPTY
            return if (refresh()) tree.snapshot else Semantics.EMPTY
        }

    private fun refresh(): Boolean {
        val current = parts
        for (part in current.values) {
            val frame = part.region.source.semantics
            if (parts !== current) return false
            if (part.frame !== frame) {
                dirty = true
                part.frame = frame
            }
        }
        if (!dirty) return true
        val focus = if (focused != null) parts[focused] else
            parts.values.firstOrNull { it.lifetime === preferred && it.frame.focus != null }
                ?: parts.values.lastOrNull { it.frame.focus != null }
        val entries = ArrayList<Binding>(parts.values.sumOf { it.frame.nodes.size })
        for (part in parts.values) {
            val nodes = part.frame.nodes
            val duplicate = nodes.groupingBy { it.serial }.eachCount().filterValues { it > 1 }.keys
            val parents = mutableMapOf<Long, String>()
            for (node in nodes) {
                if (node.serial == 0L || node.serial in duplicate) continue
                val info = node.info
                val parent = if (node.parent == 0L) info.parent else parents[node.parent] ?: continue
                if (info.parent != null && info.parent != parent) continue
                parents[node.serial] = info.id
                val mapped = info.copy(
                    id = part.prefix + info.id,
                    parent = parent?.let { part.prefix + it },
                    at = info.at.translate(part.region.origin.x, part.region.origin.y),
                    value = info.value.takeUnless { info.password },
                    focused = part === focus && node.serial == part.frame.focus,
                )
                entries += Binding(mapped, identity = Route(part.region.id, part.lifetime, node.serial))
            }
        }
        tree.publish(entries)
        dirty = false
        return true
    }

    override fun perform(serial: Long, act: Act, text: String?) = dispatch(serial, act, text, null)

    internal fun dispatch(serial: Long, act: Act, text: String?, parentActive: (() -> Boolean)?): Boolean {
        if (!enabled || !refresh()) return false
        val route = tree.target(serial, act)?.identity as? Route ?: return false
        val part = parts[route.id] ?: return false
        val lifetime = route.lifetime
        if (part.lifetime !== lifetime) return false
        val active = { lifetime() && parentActive?.invoke() != false }
        val accepted = part.region.source.performWhileActive(route.serial, act, text, active)
        if (accepted && act == Act.FOCUS && active() && preferred !== lifetime) {
            preferred = lifetime
            dirty = true
        }
        return accepted
    }
}
