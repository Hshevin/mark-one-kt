package io.github.hshevin.marki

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
    internal var minimum = Pt(120.0, 80.0)

    fun center(minWidth: Double = 120.0, minHeight: Double = 80.0, paint: PanelPaint) {
        require("" !in content && minWidth.validSize() && minHeight.validSize())
        minimum = Pt(minWidth, minHeight)
        content[""] = paint
    }

    /** Minima include the tab strip. Ids are independent of localized titles. */
    fun panel(
        id: String, title: String, dock: Dock = Dock.right(), minWidth: Double = 140.0, minHeight: Double = 90.0,
        visible: Boolean = true, paint: PanelPaint,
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
    }
}

/** Declare once, usually in runWindow's factory. Can serve as the entire WindowContent. */
fun Window.workspace(
    id: String, style: WorkspaceStyle = WorkspaceStyle(), store: WorkspaceStore = MemoryWorkspaceStore(),
    build: WorkspaceBuilder.() -> Unit,
) = Workspace(id, this, ::invalidate, style, store, build)

/** All changes happen on the UI thread. Only [save] / [savePreset] serialize layout, never application data. */
class Workspace internal constructor(
    val id: String, owner: Window?, private val redraw: () -> Unit, internal val style: WorkspaceStyle,
    private val store: WorkspaceStore, build: WorkspaceBuilder.() -> Unit,
) : WindowContent {
    /** Single-window variant for a host that owns the Surface or Controls. */
    constructor(
        id: String, invalidate: () -> Unit, style: WorkspaceStyle = WorkspaceStyle(),
        store: WorkspaceStore = MemoryWorkspaceStore(), build: WorkspaceBuilder.() -> Unit,
    ) : this(id, null, invalidate, style, store, build)

    init { require(id.isNotBlank()) }

    private val definition = WorkspaceBuilder().apply(build)
    internal val panels = definition.specs.toMap()
    internal val geometry = DockGeometry(panels, definition.minimum, style)
    private val defaults = DockLayout().reconcile(panels)
    internal var layout = defaults
        private set
    private val main = DockView(this, 0, owner)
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

    /** Activate a tab or reopen a closed panel at its declared home. */
    fun show(id: String): Boolean {
        val panel = panels[id] ?: return false
        return update(layout.open(panel))
    }
    fun close(id: String): Boolean {
        if (!isOpen(id)) return false
        return update(layout.close(setOf(id)))
    }

    fun collapse(id: String, collapsed: Boolean = true) = update(layout.collapse(id, collapsed))

    /** Moves just this tab. It is safe for commands with a stale target to fail. */
    fun dock(id: String, dock: Dock): Boolean {
        if (id !in panels) return false
        val drop = when (dock) {
            is Dock.Edge -> DockDrop.Edge(dock.side, dock.size, dock.beside)
            is Dock.Tab -> DockDrop.Tab(dock.with)
            is Dock.Floating -> DockDrop.Free(dock.bounds)
        }
        return update(layout.move(DockTabs(listOf(id)), drop))
    }

    fun reset() { update(defaults) }
    fun save() = layout.encode()

    /** Invalid input leaves the live layout untouched. Previously unknown panels use their defaults. */
    fun restore(value: String): Boolean {
        if (disposed) return false
        val known = decodeLayout(value)?.reconcile(panels) ?: return false
        val next = if (known.detached.isEmpty()) known else known.copy(
            floating = known.floating + known.detached, detached = emptyList())
        update(next)
        return true
    }

    fun savePreset(name: String) {
        require(name.isNotBlank())
        store.write(id, name, save())
    }

    fun restorePreset(name: String): Boolean {
        require(name.isNotBlank())
        return restore(store.read(id, name) ?: return false)
    }

    /** The same menu is available through F2, even if every panel has been closed. */
    fun showPanels() = main.showPanels()

    internal fun invalidate() {
        if (!disposed) redraw()
    }

    internal fun paintPanel(id: String, context: PanelContext, scene: Scene, box: Rect) {
        val paint = definition.content[id] ?: return
        scene.scope(id) {
            scene.inside(box) { paint(context, scene, Rect(0.0, 0.0, box.w, box.h)) }
        }
    }

    internal fun update(next: DockLayout): Boolean {
        if (disposed) return false
        val changed = layout != next
        drag = null
        resize = null
        main.dismiss()
        layout = next
        invalidate()
        return changed
    }

    internal fun track(session: DockDrag, view: DockView, point: Pt, initial: Boolean) {
        if (disposed || layout !== session.base) return
        if (initial) drag = session
        if (session !== drag || !session.moved(point)) return
        session.preview = if (point.x.isFinite() && point.y.isFinite()) session.over(view, point) else null
        invalidate()
    }

    internal fun release(session: DockDrag) {
        if (session !== drag) return
        drag = null
        if (!session.started) show(session.group.active) else update(session.preview?.layout ?: layout)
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
        drag = null
        resize = null
        invalidate()
    }

    override fun paint(scene: Scene, bounds: Rect) { if (!disposed) main.paint(scene, bounds) }
    override fun key(event: Key) = !disposed && main.key(event)
    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = main.scroll(dy)
    override fun blur() = main.blur()
    override fun closed() {
        disposed = true
        main.dismiss()
        cancel()
    }
}
