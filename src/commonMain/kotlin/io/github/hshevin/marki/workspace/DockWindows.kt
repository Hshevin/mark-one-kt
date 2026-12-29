package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

import kotlin.math.ceil

/** Native windows have an independent Surface and input lifetime. The main and child views share
 * one committed layout and one drag session. A preview never opens, moves or closes a window. */
internal class DockWindows(
    private val workspace: Workspace, private val main: DockView, private val enabled: Boolean,
) {
    private val children = linkedMapOf<Int, DockView>()
    private var startup: Cancellation? = null
    private val owner get() = main.window
    private val desktop get() = owner?.takeIf { enabled && it.supportsChildren }
    val available get() = desktop != null
    private fun views() = children.values.toList() + main
    private fun view(key: Int) = if (key == 0) main else children[key]

    fun invalidate() {
        for (child in children.values) child.window?.invalidate()
    }

    fun reconcileInput() {
        for (view in views()) view.input.reconcile()
    }

    fun appearance() {
        val mode = owner?.appearance ?: return
        for (child in children.values) child.window?.appearance = mode
    }

    fun activate(id: String) {
        val key = workspace.layout.detached.firstOrNull { it.root.tabs(id) != null }?.key ?: 0
        view(key)?.let {
            it.input.select(id)
            it.window?.activateClient()
        }
    }

    fun current(layout: DockLayout): DockLayout {
        if (layout.detached.isEmpty()) return layout
        return layout.copy(detached = layout.detached.map { saved ->
            val view = children[saved.key] ?: return@map saved
            val frame = view.window?.desktopFrame
            val actual = when {
                frame != null && frame.visible -> frame.bounds
                frame == null -> saved.bounds.copy(w = view.bounds.w, h = view.bounds.h)
                else -> null
            }
            if (actual?.validPlacement() == true) saved.copy(bounds = actual) else saved
        })
    }

    fun detach(id: String): Boolean {
        val host = desktop ?: return false
        val frame = host.desktopFrame
        val point = frame?.toDesktop(main.origin + Pt(64.0, 64.0)) ?: Pt.ZERO
        val minimum = workspace.panels[id]?.minimum ?: return false
        val at = Rect(point.x, point.y, maxOf(280.0, minimum.x), maxOf(340.0, minimum.y))
        val group = DockTabs(listOf(id))
        val bounds = host.screenAt(point)?.fit(at) ?: at
        return workspace.update(workspace.layout.move(group, DockDrop.Free(bounds, true)))
    }

    fun preview(session: DockDrag, from: DockView, point: Pt): DockPreview? {
        // Avoid native screen and stacking queries for ordinary in-window drags.
        if (children.isEmpty() && from === main && from.bounds.contains(point)) return session.over(from, point)
        val host = desktop ?: return session.over(from, point)
        val source = from.window?.desktopFrame
        val global = source?.toDesktop(from.origin + point)
        if (global != null) {
            val hit = views().mapNotNull { view ->
                val frame = if (view === from) source else view.window?.desktopFrame ?: return@mapNotNull null
                if (frame.contains(global)) view to frame else null
            }.minByOrNull { it.second.order }
            if (hit != null) {
                val (target, frame) = hit
                val local = frame.toLocal(global) - target.origin
                return session.over(target, Pt(local.x.coerceIn(0.0, target.bounds.w),
                    local.y.coerceIn(0.0, target.bounds.h)))
            }
        } else {
            // A Wayland compositor owns global placement. Keep local docking, tear-off and the
            // explicit return commands. Never infer a foreign window from fabricated coordinates.
            if (from.bounds.contains(point) || from.key != 0) return session.over(from, point)
        }

        val screen = global?.let(host::screenAt)
        val scale = screen?.unitsPerPoint ?: 1.0
        val origin = global ?: Pt.ZERO
        val free = session.freeBounds(Pt.ZERO)
        val proposed = free.copy(x = origin.x + free.x * scale, y = origin.y + free.y * scale)
        val at = screen?.fit(proposed) ?: proposed
        if (!at.validPlacement()) return null
        val next = session.base.move(session.group, DockDrop.Free(at, true))
        val badge = Rect(point.x - 76, point.y - 22, 152.0, 44.0).fit(from.bounds, Pt.ZERO)
        return DockPreview(from.key, next, badge, DockStrings.separate)
    }

    /** A layout saved on a desktop can be opened by an embedded single-surface consumer. */
    fun adapt(saved: DockLayout): DockLayout {
        val starting = owner?.creatingContent == true
        if (saved.detached.isEmpty() || available || enabled && starting) return saved
        var root = saved.root
        for (frame in saved.detached) root = DockSplit(DockSide.RIGHT, frame.bounds.w, frame.root, root)
        return saved.copy(root = root, detached = emptyList())
    }

    /** Finish editing on the old Surface before changing trees. A completion callback can itself
     * change the layout. The caller checks the revision again before publishing the move. */
    fun endMovingEdits(before: DockLayout, after: DockLayout): List<Pair<String, TextField>> {
        if (before.detached.isEmpty() && after.detached.isEmpty()) return emptyList()
        val edits = mutableListOf<Pair<String, TextField>>()
        for (view in views()) {
            if (main.retired || workspace.layout !== before) break
            val surface = view.window?.contentSurface ?: continue
            val field = surface.editing ?: continue
            val id = view.editingPanel(field, before) ?: continue
            val tabs = before.tabs(id) ?: continue
            if (tabs.active != id || tabs.collapsed) continue
            val next = after.tabs(id) ?: continue
            if (next.active != id || next.collapsed) continue
            val key = after.detached.find { it.root.tabs(id) != null }?.key ?: 0
            if (key == view.key) continue
            surface.finishText()
            if (surface.focused == null) edits += id to field
        }
        return edits
    }

    fun transfer(edits: List<Pair<String, TextField>>, layout: DockLayout) {
        if (edits.isEmpty()) return
        // A preset can swap several live editors at once. Each receiving surface has one slot.
        val assigned = mutableSetOf<Int>()
        for ((id, field) in edits) {
            val key = layout.detached.find { it.root.tabs(id) != null }?.key ?: 0
            if (assigned.add(key)) view(key)?.focusAfterPaint(id, field, layout)
        }
    }

    fun sync(previous: DockLayout, next: DockLayout, restoring: Boolean): Boolean {
        if (next.detached.isEmpty() && children.isEmpty()) {
            cancelStartup()
            return true
        }
        val root = owner ?: return false
        if (root.creatingContent) {
            // SystemWindow obtains its native handle after the application's content factory returns.
            // Coalesce multiple presets and roll back to the last layout with real hosts, never
            // to a superseded startup request that has no windows of its own.
            if (startup == null) startup = root.after(0) {
                startup = null
                if (main.retired) return@after
                val latest = workspace.layout
                val usable = adapt(latest)
                if (usable !== latest) workspace.update(usable)
                else if (!sync(previous, latest, restoring = true)) workspace.update(previous)
            }
            return true
        }
        if (desktop == null) return next.detached.isEmpty()
        val created = mutableListOf<DockView>()
        for (frame in next.detached) {
            if (frame.key in children) continue
            val child = open(root, frame)
            if (child == null) {
                for (added in created) retire(added)
                return false
            }
            children[frame.key] = child
            created += child
        }
        cancelStartup()
        for (view in children.values.toList()) {
            val frame = next.detached.find { it.key == view.key }
            if (frame == null) retire(view)
            else {
                view.dismiss()
                if (view !in created && (restoring || frame.bounds != previous.frame(view.key)?.bounds))
                    view.window?.positionClient(frame.bounds)
            }
        }
        return true
    }

    private fun open(root: Window, frame: DockFrame): DockView? {
        val min = workspace.geometry.minimum(frame.root)
        val bounds = frame.bounds
        val at = bounds.copy(w = maxOf(bounds.w, min.x), h = maxOf(bounds.h, min.y))
        val fit = root.screenAt(at.topLeft)?.fit(at) ?: at
        val width = ceil(fit.w).toInt().coerceAtLeast(1)
        val height = ceil(fit.h).toInt().coerceAtLeast(1)
        fun title() = "${root.contentOptions.title} · ${DockStrings.panel(frame.key)}"
        val options = WindowOptions(root.contentOptions.id, title(),
            width, height, minOf(width, ceil(min.x).toInt()), minOf(height, ceil(min.y).toInt()), root.contentOptions.colors)
            .withTitle(::title)
        lateinit var view: DockView
        val child = root.createChild(options, fit) { win ->
            win.appearance = root.appearance
            view = DockView(workspace, frame.key, win)
            object : WindowContent, SurfaceContent by view.input {
                override fun paint(scene: Scene, bounds: Rect) = view.paint(scene, bounds)
                override fun key(event: Key) = view.key(event)
                override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = view.wheel(at, dx, dy, zoom)
                override fun blur() = view.blur()
                override fun mayClose(reason: CloseReason): Boolean {
                    if (reason != CloseReason.QUIT) return true
                    root.requestClose()
                    return false
                }
                override fun closed() {
                    if (children[frame.key] !== view) return
                    children.remove(frame.key)
                    view.retire()
                    if (!root.acceptsContent) return
                    val members = workspace.layout.detached.find { it.key == frame.key }?.root?.panels() ?: return
                    workspace.update(workspace.layout.close(members.toSet()))
                }
            }
        }
        return if (child == null || child.contentSurface.closed) null else view
    }

    private fun retire(view: DockView) {
        children.remove(view.key)
        view.retire()
        val window = view.window ?: return
        window.cancelPointer()
        window.finishText()
        window.invalidate()
        // Never destroy a native sender from inside its own pointer or accessibility callback.
        window.after(0) { window.requestClose() }
    }

    private fun cancelStartup() {
        startup?.cancel()
        startup = null
    }

    fun close() {
        cancelStartup()
        for (child in children.values.toList()) retire(child)
    }
}
