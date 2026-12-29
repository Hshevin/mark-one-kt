package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/** Current host of a panel. Use [window] for text fields and dialogs after a panel changes windows.
 * A standalone Controls/Surface host need not supply a Window. */
class PanelContext internal constructor(
    val window: Window?, private val redraw: () -> Unit,
) {
    fun invalidate() = redraw()
}

/** [Rect] starts at (0, 0). The Scene clips painting, controls and fields to this pane. */
typealias PanelPaint = PanelContext.(Scene, Rect) -> Unit

class WorkspaceBuilder internal constructor() {
    internal val specs = linkedMapOf<String, PanelSpec>()
    internal val content = mutableMapOf<String, PanelPaint>()
    internal val inputs = mutableMapOf<String, SurfaceContent>()
    internal var minimum = Pt(120.0, 80.0)

    fun center(
        minWidth: Double = 120.0, minHeight: Double = 80.0, input: SurfaceContent? = null, paint: PanelPaint,
    ) {
        require("" !in content && minWidth.validSize() && minHeight.validSize())
        minimum = Pt(minWidth, minHeight)
        content[""] = paint
        if (input != null) inputs[""] = input
    }

    /** Minima include the tab strip. Ids are independent of localized titles. Optional [input]
     * receives unclaimed gestures and wheel events in the same local coordinates as [paint]. */
    fun panel(
        id: String, title: String, dock: Dock = Dock.right(), minWidth: Double = 140.0, minHeight: Double = 90.0,
        visible: Boolean = true, input: SurfaceContent? = null, paint: PanelPaint,
    ) {
        require(id !in specs && specs.size < MAX_PANELS) { "Duplicate panel or too many panels: $id" }
        val target = when (dock) {
            is Dock.Edge -> dock.beside
            is Dock.Tab -> dock.with
            is Dock.Floating -> null
        }
        require(target == null || target in specs) { "Declare $target before $id" }
        specs[id] = PanelSpec(id, title, dock, Pt(minWidth, minHeight), visible)
        content[id] = paint
        if (input != null) inputs[id] = input
    }
}

/** Declare once in runWindow's factory. Layout is fixed by default. Pass [DockOptions] in
 * [docking] to let users change the structure. Content and tab selection work in either mode. */
fun Window.workspace(
    id: String, docking: DockOptions? = null, style: WorkspaceStyle = WorkspaceStyle(),
    store: WorkspaceStore = MemoryWorkspaceStore(), build: WorkspaceBuilder.() -> Unit,
) = Workspace(id, this, ::invalidate, docking, style, store, build)

/** All changes happen on the UI thread. Only [save] / [savePreset] serialize layout, never application data. */
class Workspace internal constructor(
    val id: String, owner: Window?, private val redraw: () -> Unit, val docking: DockOptions?,
    internal val style: WorkspaceStyle, private val store: WorkspaceStore, build: WorkspaceBuilder.() -> Unit,
) : WindowContent {
    /** Single-window variant for a host that owns the Surface or Controls. */
    constructor(
        id: String, invalidate: () -> Unit, docking: DockOptions? = null, style: WorkspaceStyle = WorkspaceStyle(),
        store: WorkspaceStore = MemoryWorkspaceStore(), build: WorkspaceBuilder.() -> Unit,
    ) : this(id, null, invalidate, docking, style, store, build)

    init { require(id.isNotBlank()) }

    private val definition = WorkspaceBuilder().apply(build)
    internal val panels = definition.specs.toMap()
    internal val inputs = definition.inputs.toMap()
    internal val geometry = DockGeometry(panels, definition.minimum, style)
    private val defaults = DockLayout().reconcile(panels)
    internal var layout = defaults
        private set
    private val main = DockView(this, 0, owner)
    private val windows = DockWindows(this, main, docking?.nativeWindows == true && owner != null)
    private var disposed = false
    internal var drag: DockDrag? = null
        private set
    internal var resize: DockResize? = null
        private set

    val panelIds get() = panels.keys.toList()
    val dragging get() = drag?.started == true
    fun isOpen(id: String) = layout.tabs(id) != null
    fun isCollapsed(id: String) = layout.tabs(id)?.collapsed == true
    fun isSelected(id: String) = layout.tabs(id)?.active == id
    fun isFloating(id: String) = layout.floating.any { it.root.tabs(id) != null }

    val canDetach get() = !disposed && windows.available
    fun isDetached(id: String) = layout.detached.any { it.root.tabs(id) != null }

    /** Open a real platform window. Returns false without changing layout if unavailable. */
    fun detach(id: String): Boolean {
        if (!canDetach || !isOpen(id)) return false
        if (isDetached(id) && layout.frameOf(id)?.root?.panels()?.size == 1) {
            windows.activate(id)
            return false
        }
        return windows.detach(id)
    }

    /** Activate an existing tab. A customizable workspace can also reopen a closed panel. */
    fun show(id: String): Boolean {
        val panel = panels[id] ?: return false
        if (docking == null) {
            val tabs = layout.tabs(id) ?: return false
            val changed = update(layout.replace(tabs, tabs.copy(active = id)))
            main.input.select(id)
            return changed
        }
        val changed = update(layout.open(panel))
        if (isDetached(id)) windows.activate(id) else main.input.select(id)
        return changed
    }

    fun close(id: String): Boolean {
        if (docking == null || !isOpen(id)) return false
        return update(layout.close(setOf(id)))
    }

    fun collapse(id: String, collapsed: Boolean = true) = docking != null && update(layout.collapse(id, collapsed))

    /** Moves just this tab. It is safe for commands with a stale target to fail. */
    fun dock(id: String, dock: Dock): Boolean {
        if (docking == null || id !in panels) return false
        val drop = when (dock) {
            is Dock.Edge -> DockDrop.Edge(dock.side, dock.size, dock.beside)
            is Dock.Tab -> DockDrop.Tab(dock.with)
            is Dock.Floating -> DockDrop.Free(dock.bounds)
        }
        val fromChild = isDetached(id)
        val changed = update(layout.move(DockTabs(listOf(id)), drop))
        // A keyboard/menu move must leave the receiving window reachable just like a pointer drop.
        if (changed && (fromChild || isDetached(id))) windows.activate(id)
        return changed
    }

    // A reset also invalidates any outstanding command, even when the previous layout was the default.
    fun reset() { update(defaults.copy()) }
    fun save() = windows.current(layout).encode()

    /** Fixed workspaces reject stored layouts. Invalid input leaves the live layout untouched. */
    fun restore(value: String): Boolean {
        if (disposed || docking == null) return false
        val known = decodeLayout(value)?.reconcile(panels) ?: return false
        val next = windows.adapt(known)
        update(next, restoring = true)
        return layout == next
    }

    fun savePreset(name: String) {
        require(name.isNotBlank())
        if (docking != null) store.write(id, name, save())
    }

    fun restorePreset(name: String): Boolean {
        require(name.isNotBlank())
        if (disposed || docking == null) return false
        return restore(store.read(id, name) ?: return false)
    }

    /** F2 also opens this menu in customizable workspaces, even after all panels close. */
    fun showPanels() { if (!disposed && docking != null) main.showPanels() }

    /** Redraw the workspace, including any native windows that share the application's model. */
    fun invalidate() {
        if (!disposed) {
            redraw()
            windows.invalidate()
        }
    }

    internal fun paintPanel(id: String, context: PanelContext, scene: Scene, box: Rect) {
        val paint = definition.content[id] ?: return
        scene.scope(id) {
            scene.inside(box) {
                val local = Rect(0.0, 0.0, box.w, box.h)
                if (id in inputs) scene.passiveArea("${this.id}/dock/input/$id", local)
                paint(context, scene, local)
            }
        }
    }

    internal fun update(next: DockLayout, restoring: Boolean = false): Boolean {
        if (disposed) return false
        val previous = layout
        val edits = windows.endMovingEdits(previous, next)
        if (disposed || layout !== previous) return false
        drag = null
        resize = null
        main.dismiss()
        layout = next
        val ok = windows.sync(previous, next, restoring)
        if (!ok) layout = previous
        windows.transfer(edits, layout)
        windows.reconcileInput()
        invalidate()
        return ok && previous != next
    }

    internal fun track(session: DockDrag, view: DockView, point: Pt, initial: Boolean) {
        if (disposed || layout !== session.base) return
        if (initial) drag = session
        if (session !== drag || !session.moved(point)) return
        session.preview = if (point.x.isFinite() && point.y.isFinite()) windows.preview(session, view, point) else null
        invalidate()
    }

    internal fun release(session: DockDrag) {
        if (session !== drag) return
        drag = null
        if (!session.started) show(session.group.active)
        else if (update(session.preview?.layout ?: layout) && (session.window != 0 || isDetached(session.group.active)))
            windows.activate(session.group.active)
    }

    internal fun beginResize(session: DockResize) {
        if (!disposed && layout === session.base) resize = session
    }

    internal fun applyResize(session: DockResize) {
        if (session !== resize) return
        resize = null
        session.preview?.let { update(it) }
    }

    override fun cancel() {
        main.input.cancel()
        drag = null
        resize = null
        invalidate()
    }

    override fun paint(scene: Scene, bounds: Rect) {
        if (disposed) return
        windows.appearance()
        main.paint(scene, bounds)
    }
    override fun activate(hit: Hit) { if (!disposed) main.input.activate(hit) }
    override fun context(at: Pt, hit: Hit?) = !disposed && main.input.context(at, hit)
    override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) =
        main.input.press(at, clicks, shift, middle, hit)
    override fun drag(at: Pt) = main.input.drag(at)
    override fun release(at: Pt) = main.input.release(at)
    override fun fieldKey(field: TextField, event: Key) = !disposed && main.input.fieldKey(field, event)
    override fun key(event: Key) = !disposed && main.key(event)
    override fun keyUp(event: Key) = main.input.keyUp(event)
    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = main.wheel(at, dx, dy, zoom)
    override fun blur() = main.blur()
    override fun closed() {
        if (disposed) return
        disposed = true
        main.retire()
        windows.close()
        cancel()
    }
}
