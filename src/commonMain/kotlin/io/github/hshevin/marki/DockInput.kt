package io.github.hshevin.marki

/** Raw application input, independent of whether layout customization is enabled. */
internal class DockInput(private val view: DockView) : SurfaceContent {
    private val workspace get() = view.workspace
    private val inputs get() = workspace.inputs
    private class Contact(val id: String, val input: SurfaceContent, val origin: Pt)
    private var held: Contact? = null
    private var active: String? = null
    private val keys = mutableMapOf<String, String>()
    private val fields = mutableMapOf<TextField, String>()

    private fun accepts(id: String) = view.modalOwner == null || view.modalOwner == id

    private fun visible(id: String): Boolean {
        if (view.retired || !accepts(id)) return false
        if (id.isEmpty()) return view.key == 0
        val layout = workspace.layout
        val tabs = layout.tabs(id) ?: return false
        if (tabs.active != id || tabs.collapsed) return false
        val window = layout.detached.firstOrNull { it.root.tabs(id) != null }?.key ?: 0
        return window == view.key
    }

    /** Resolve the topmost area first. A title bar, popup or panel without input blocks lower ones. */
    private fun target(at: Pt): Contact? {
        if (inputs.isEmpty() || view.retired || view.hasMenu) return null
        val p = at - view.origin
        val areas = workspace.geometry.areas(workspace.layout, view.bounds, view.key)
        val area = areas.lastOrNull { it.bounds.contains(p) } ?: return null
        val leaf = area.leaves.lastOrNull { it.bounds.contains(p) } ?: return null
        if (leaf.tabs?.collapsed == true) return null
        val id = leaf.tabs?.active.orEmpty()
        if (!accepts(id)) return null
        val input = inputs[id] ?: return null
        val top = leaf.bounds.y + if (leaf.tabs == null) 0.0 else workspace.style.header
        if (p.y < top) return null
        return Contact(id, input, view.origin + Pt(leaf.bounds.x, top))
    }

    fun select(id: String) { if (id in inputs && visible(id)) active = id }

    override fun activate(hit: Hit) {
        if (hit.id.startsWith(view.prefix)) return hit.run()
        val target = target(hit.at.center) ?: return hit.run()
        active = target.id
        target.input.activate(hit)
    }

    override fun context(at: Pt, hit: Hit?): Boolean {
        if (view.modalOwner != null) return false
        val target = target(at) ?: return false
        val chrome = hit != null && hit.id.startsWith(view.prefix)
        if (chrome && !hit.passive) return false
        return target.input.context(at - target.origin, if (chrome) null else hit)
    }

    override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) {
        val target = target(at) ?: return
        held = target
        active = target.id
        target.input.press(at - target.origin, clicks, shift, middle, hit?.takeUnless { it.id.startsWith(view.prefix) })
    }

    override fun drag(at: Pt) {
        if (held == null) return
        view.refreshInput()
        held?.let { it.input.drag(at - it.origin) }
    }

    override fun release(at: Pt) {
        if (held == null) return
        view.refreshInput()
        val target = held ?: return
        held = null
        target.input.release(at - target.origin)
    }

    override fun cancel() {
        val target = held ?: return
        held = null
        target.input.cancel()
    }

    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {
        val target = target(at) ?: return
        target.input.wheel(at - target.origin, dx, dy, zoom)
    }

    fun clearFields() = fields.clear()

    /** A field can get focus programmatically without a pointer or keyboard owner. */
    fun registerFields(scene: Scene, id: String, paint: () -> Unit) {
        if (id !in inputs) return paint()
        val outer = scene.onField
        scene.onField = { field -> fields[field] = id; outer?.invoke(field) }
        try { paint() } finally { scene.onField = outer }
    }

    override fun fieldKey(field: TextField, event: Key): Boolean {
        val id = fields[field] ?: return false
        if (view.hasMenu || view.modalOwner != null || !visible(id)) return false
        return inputs.getValue(id).fieldKey(field, event)
    }

    override fun key(event: Key): Boolean {
        if (view.retired || view.hasMenu) return false
        val id = view.modalOwner ?: keys[event.name] ?: active ?: inputs.keys.firstOrNull(::visible) ?: return false
        val receiver = inputs[id] ?: return false
        if (!visible(id)) return false
        active = id
        keys[event.name] = id
        return receiver.key(event)
    }

    override fun keyUp(event: Key) {
        if (event.name !in keys) return
        view.refreshInput()
        val id = keys.remove(event.name) ?: return
        if (visible(id)) inputs.getValue(id).keyUp(event)
    }

    /** Clear owners before application callbacks, which can themselves change the layout. */
    fun reconcile() {
        if (held?.let { !visible(it.id) } == true) cancel()
        val hidden = (keys.values + listOfNotNull(active)).filterNot(::visible).toSet()
        if (active in hidden) active = null
        keys.entries.removeAll { it.value in hidden }
        hidden.forEach { inputs.getValue(it).blur() }
    }

    override fun blur() {
        cancel()
        val owners = (keys.values + listOfNotNull(active)).toSet()
        keys.clear()
        active = null
        owners.forEach { inputs.getValue(it).blur() }
    }
}
