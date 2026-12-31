package io.github.hshevin.marki

import io.github.hshevin.marki.spi.*

/** One input/paint surface. Retains geometry and menu state, never a Scene or native drawing context. */
internal class DockView(val workspace: Workspace, val key: Int, val window: Window?) {
    private val style get() = workspace.style
    val input = DockInput(this)
    val hasMenu get() = menu != null
    // Null means no child modal. The empty id is a real input owner (the center).
    var modalOwner: String? = null
        private set
    val prefix = "${workspace.id}/dock/"
    private val context = PanelContext(window, workspace::invalidate)
    var retired = false
        private set
    private class Transfer(val id: String, val field: TextField, val layout: DockLayout)
    private var pendingFocus: Transfer? = null
    private var focusTimer: Cancellation? = null
    private var observed: TextField? = null
    private var registeredBy: String? = null
    private var menu: MenuLayer? = null
    private var anchor = Rect(0.0, 0.0, 0.0, 0.0)
    var bounds = anchor
        private set
    var origin = Pt.ZERO
        private set

    fun focusAfterPaint(id: String, field: TextField, layout: DockLayout) {
        focusTimer?.cancel()
        pendingFocus = Transfer(id, field, layout)
    }

    fun retire() {
        retired = true
        focusTimer?.cancel()
        focusTimer = null
        pendingFocus = null
        observed = null
        input.clearFields()
        dismiss()
        input.blur()
    }

    fun editingPanel(field: TextField, layout: DockLayout): String? {
        val surface = window?.contentSurface ?: return null
        if (surface.editing !== field || !surface.includesField(field)) return null
        if (observed === field) return registeredBy
        // Programmatic focus can precede its first focused frame. Use a clipped placement only
        // when a single leaf contains it. An overlap requires a witnessed registration.
        val point = (surface.activeEditorBounds?.center ?: return null) - origin
        val leaf = workspace.geometry.areas(layout, bounds, key).flatMap { it.leaves }
            .singleOrNull { it.bounds.contains(point) } ?: return null
        if (point.y < leaf.bounds.y + style.header) return null
        return leaf.tabs?.active
    }

    private fun content(scene: Scene, id: String, box: Rect) {
        val field = observed
        val surface = window?.contentSurface
        val watch = field != null && surface != null && !surface.includesField(field)
        val modal = scene.modalLayer {
            input.registerFields(scene, id) { workspace.paintPanel(id, context, scene, box) }
        }
        if (modal) {
            modalOwner = id
            registeredBy = null
        }
        if (watch && surface.includesField(field)) registeredBy = id
    }

    fun paint(scene: Scene, at: Rect) {
        if (retired) return
        input.clearFields()
        val previousModal = modalOwner
        modalOwner = null
        observed = pendingFocus?.field ?: window?.contentSurface?.editing
        registeredBy = null
        bounds = Rect(0.0, 0.0, at.w, at.h)
        origin = scene.offset + at.topLeft
        val layout = workspace.resize?.preview ?: workspace.layout
        val areas = workspace.geometry.areas(layout, bounds, key)
        val preview = workspace.drag?.preview?.takeIf { it.window == key }
        scene.inside(at) {
            scene.inputGroup(workspace.id) {
                scene.fill(bounds, scene.colors.paper)
                for ((index, area) in areas.withIndex()) {
                    val floating = index != 0
                    if (floating) {
                        scene.fill(area.bounds.outset(4.0).translate(0.0, 2.0), Rgba(0, 0, 0, 22))
                        scene.fill(area.bounds, scene.colors.paper)
                        scene.shield("${prefix}frame/${area.key}", area.bounds) {
                            if (workspace.docking != null) workspace.update(workspace.layout.front(area.leaves.first().tabs!!.active))
                        }
                    }
                    val covers = areas.drop(index + 1).map { it.bounds } + listOfNotNull(preview?.bounds)
                    scene.behind(covers) {
                        for (leaf in area.leaves) pane(scene, leaf)
                        for (divider in area.dividers) divider(scene, layout, divider)
                    }
                    if (floating) {
                        outline(scene, area.bounds, scene.colors.outline)
                        if (workspace.docking != null && area.leaves.any { it.tabs?.collapsed == false })
                            resizeFrame(scene, layout, area)
                    }
                }
                if (preview != null) preview(scene, preview)
                menu?.paint(scene, "${prefix}menu", DockStrings.panels.text, anchor, bounds, ::dismiss, workspace::invalidate)
            }
        }
        if (modalOwner != null && previousModal != modalOwner) {
            if (window?.contentSurface?.pressed == true) window.cancelPointer()
            input.reconcile()
            modalOwner?.let(input::select)
        }
        val transfer = pendingFocus ?: return
        pendingFocus = null
        val host = window ?: return
        if (registeredBy == transfer.id) focusTimer = host.after(0) {
            focusTimer = null
            if (!retired && workspace.layout === transfer.layout && workspace.isSelected(transfer.id) &&
                host.contentSurface.includesField(transfer.field) && host.contentSurface.focused == null && !host.contentSurface.pressed)
                host.focus(transfer.field)
        }
    }

    private fun pane(scene: Scene, leaf: DockLeaf) {
        val box = leaf.bounds
        val tabs = leaf.tabs ?: return content(scene, "", box)
        if (box.w <= 0 || box.h <= 0) return
        val active = tabs.active
        val title = workspace.panels.getValue(active).title
        val c = scene.colors
        if (workspace.docking == null) {
            val h = minOf(style.header, box.h)
            fixedTabs(scene, tabs, box.copy(h = h))
            content(scene, active, Rect(box.x, box.y + h, box.w, box.h - h))
            return
        }
        if (tabs.collapsed && box.w <= style.header + .1) {
            scene.fill(box, c.hover)
            scene.dockCommand("${prefix}expand/$active", "»", box.copy(h = minOf(box.h, style.header)),
                name = DockStrings.expand(title), hint = DockStrings.expand(title)) { workspace.show(active) }
            handle(scene, "${prefix}rail/$active", Rect(box.x, box.y + style.header, box.w, box.h - style.header),
                DockStrings.moveGroup(title), tabs, box)
            for ((index, ch) in title.take(6).withIndex()) {
                val y = box.y + style.header + 18 * index
                if (y + 18 <= box.bottom) scene.label(ch.toString(), Rect(box.x, y, box.w, 18.0), center = true)
            }
            return
        }
        val strip = DockStrip(tabs, box, style)
        val bar = strip.header
        scene.fill(bar, c.hover)
        val groupName = DockStrings.moveGroup(title)
        handle(scene, "${prefix}group/$active", strip.grip, groupName, tabs, box)
        val last = strip.items.last().second.right
        handle(scene, "${prefix}space/$active", Rect(last, bar.y, strip.menu.x - last, bar.h), groupName, tabs, box)
        for (dy in -1..1) for (dx in -1..0) {
            scene.fill(Rect(strip.grip.centerX + dx * 4, bar.centerY - 1 + dy * 4, 2.0, 2.0), c.disabled)
        }
        for ((id, tab) in strip.items) {
            val name = workspace.panels.getValue(id).title
            val selected = active == id
            val dragId = "${prefix}drag/$id"
            if (selected || scene.active(dragId)) scene.fill(tab, if (selected) c.paper else c.pressed)
            if (selected) scene.fill(tab.copy(h = 2.0), style.accent ?: c.strong)
            scene.label(name, tab.outset(-3.0), 12.0, if (selected) c.text else c.secondary, selected, center = true)
            // Separate semantic activation from pointer capture. The drag itself has no PRESS action.
            scene.item("${prefix}tab/$id", tab, name, selected = selected, hint = DockStrings.selectDrag(name)) { workspace.show(id) }
            handle(scene, dragId, tab, DockStrings.move(name), DockTabs(listOf(id)), box)
        }
        scene.dockCommand("${prefix}actions/$active", "…", strip.menu, name = DockStrings.options(title),
            hint = DockStrings.tabHint.text) { actions(tabs, strip.menu) }
        val fold = (if (tabs.collapsed) DockStrings.expand else DockStrings.collapse)(title)
        scene.dockCommand("${prefix}fold/$active", "", strip.fold,
            name = fold, hint = fold) { workspace.collapse(active, !tabs.collapsed) }
        if (strip.fold.w >= 10) {
            val p = strip.fold.center
            scene.fill(Rect(p.x - 4, p.y - .75, 8.0, 1.5), c.text)
            if (tabs.collapsed) scene.fill(Rect(p.x - .75, p.y - 4, 1.5, 8.0), c.text)
        }
        scene.dockCommand("${prefix}close/$active", "×", strip.close, danger = true,
            name = MarkIStrings.closeNamed(title), hint = DockStrings.closeHint(title)) { workspace.close(active) }
        scene.line(box.x, bar.bottom - 1, box.w)
        if (!tabs.collapsed) content(scene, active, Rect(box.x, bar.bottom, box.w, box.h - bar.h))
    }

    private fun fixedTabs(scene: Scene, tabs: DockTabs, bar: Rect) {
        val c = scene.colors
        scene.fill(bar, c.hover)
        val count = tabs.ids.size
        if (count == 1) {
            val title = workspace.panels.getValue(tabs.active).title
            scene.label(title, bar.copy(x = bar.x + 10, w = bar.w - 16), 12.0, strong = true)
            if (scene.describing) scene.describe(ControlInfo("${prefix}title/${tabs.active}", bar, title, Role.GROUP))
        } else {
            val selected = tabs.ids.indexOf(tabs.active)
            val overflow = count * 58.0 > bar.w
            val arrow = if (overflow) minOf(28.0, bar.w / 4) else 0.0
            val room = bar.w - arrow * 2
            val visible = (room / 58).toInt().coerceIn(1, count)
            val first = (selected - visible + 1).coerceAtLeast(0)
            val width = minOf(140.0, room / visible)
            for (i in 0 until visible) {
                val id = tabs.ids[first + i]
                val name = workspace.panels.getValue(id).title
                val at = Rect(bar.x + i * width, bar.y, width, bar.h)
                val on = id == tabs.active
                val key = "${prefix}tab/$id"
                if (on || scene.active(key)) scene.fill(at, if (on) c.paper else c.pressed)
                if (on) scene.fill(at.copy(h = 2.0), style.accent ?: c.strong)
                scene.label(name, at.outset(-3.0), 12.0, strong = on, center = true)
                scene.item(key, at, name, selected = on) { workspace.show(id) }
            }
            if (overflow) for (step in listOf(-1, 1)) {
                val target = tabs.ids[(selected + step).mod(count)]
                val at = bar.copy(x = bar.right - arrow * (if (step < 0) 2 else 1), w = arrow)
                scene.dockCommand("${prefix}select/$step/${tabs.active}", if (step < 0) "‹" else "›", at,
                    name = DockStrings.select(workspace.panels.getValue(target).title)) { workspace.show(target) }
            }
        }
        scene.line(bar.x, bar.bottom - 1, bar.w)
    }

    private fun handle(scene: Scene, id: String, at: Rect, name: String, group: DockTabs, box: Rect) {
        val options = workspace.docking ?: return
        var session: DockDrag? = null
        val base = workspace.layout
        scene.layoutDrag(id, at, name, cancel = {
            if (workspace.drag === session) workspace.cancel()
            session = null
        }, finish = {
            session?.let(workspace::release)
            session = null
        }) { point ->
            val first = session == null
            val drag = session ?: DockDrag(base, key, group, point, box, style, options).also { session = it }
            workspace.track(drag, this, point, first)
        }
    }

    private fun divider(scene: Scene, layout: DockLayout, divider: DockDivider) {
        val split = divider.split
        val axis = split.axis
        val pane = split.first
        // Nested panes can share the same leading panel and side, but not the same membership.
        val members = divider.node.pane.panels()
        val owner = members.first()
        val id = "${prefix}split/${divider.node.side}/${members.size}/$owner"
        fun track(width: Double) = axis.slice(pane, split.position - width / 2, width)
        scene.fill(track(1.0), if (scene.active(id)) scene.colors.secondary else scene.colors.hairline)
        if (!divider.adjustable || split.maximum <= split.minimum) return
        val options = workspace.docking ?: return
        val box = track(options.grip)
        val title = DockStrings.resize(workspace.panels.getValue(owner).title)
        fun change(value: Double) = layout.replace(divider.node, divider.resized(value))
        if (scene.describing) {
            val range = ControlRange(split.minimum, split.maximum, split.position,
                minOf(10.0, split.maximum - split.minimum), axis.other)
            var position = split.position
            var current = layout
            scene.adjustable(id, title, box, Role.SPLITTER, range, null, { position }) {
                if (workspace.layout === current) {
                    position = it
                    current = change(it)
                    workspace.update(current)
                }
            }
        }
        resizeDrag(scene, id, box, title, layout) { delta ->
            val next = (split.position + axis.coordinate(delta)).coerceIn(split.minimum, split.maximum)
            if (next == split.position) layout else change(next)
        }
    }

    private fun resizeDrag(
        scene: Scene, id: String, box: Rect, name: String, layout: DockLayout, change: (Pt) -> DockLayout,
    ) {
        var session: DockResize? = null
        scene.layoutDrag(id, box, name, cancel = {
            if (workspace.resize === session) workspace.cancel()
            session = null
        }, finish = {
            session?.let(workspace::applyResize)
            session = null
        }) { point ->
            val current = session
            if (current == null) {
                session = DockResize(layout, point).also(workspace::beginResize)
            } else if (workspace.resize === current && point.x.isFinite() && point.y.isFinite()) {
                current.preview = change(point - current.start)
                workspace.invalidate()
            }
        }
    }

    private fun resizeFrame(scene: Scene, layout: DockLayout, area: DockArea) {
        val box = area.bounds
        val id = "${prefix}size/${area.key}"
        val grip = Rect(box.right - 15, box.bottom - 15, 15.0, 15.0)
        for (i in listOf(5, 9)) scene.segment(Pt(box.right - 3 - i, box.bottom - 3),
            Pt(box.right - 3, box.bottom - 3 - i), scene.colors.secondary, 1.0)
        resizeDrag(scene, id, grip, DockStrings.resizeFloating.text, layout) { delta ->
            val next = box.copy(
                w = maxOf(area.minimum.x, box.w + delta.x).coerceAtMost(bounds.right - box.x),
                h = maxOf(area.minimum.y, box.h + delta.y).coerceAtMost(bounds.bottom - box.y))
            if (box == next) layout else layout.placeFrame(area.key, next)
        }
    }

    private fun outline(scene: Scene, box: Rect, ink: Rgba, width: Double = 1.0) {
        scene.fill(box.copy(h = width), ink)
        scene.fill(box.copy(y = box.bottom - width, h = width), ink)
        scene.fill(box.copy(w = width), ink)
        scene.fill(box.copy(x = box.right - width, w = width), ink)
    }

    private fun preview(scene: Scene, drop: DockPreview) {
        val accent = style.accent ?: scene.colors.strong
        val box = drop.bounds
        scene.fill(box, accent.scaleAlpha(.16))
        outline(scene, box, accent, 2.0)
        drop.marker?.let { scene.fill(it.copy(w = 3.0), accent) }
        val label = Rect(box.centerX - 58, box.centerY - 14, 116.0, 28.0).fit(bounds, Pt.ZERO)
        scene.rounded(label, scene.colors.strong)
        scene.label(drop.label, label, 12.0, scene.colors.onStrong, strong = true, center = true)
    }

    private fun open(entries: List<MenuEntry>, at: Rect) {
        window?.cancelPointer()
        input.cancel()
        window?.finishText()
        anchor = at
        menu = menuLayer(entries)
        workspace.invalidate()
    }

    fun showPanels() {
        if (workspace.docking == null || retired) return
        val entries = workspace.panels.values.map {
            val shown = workspace.isOpen(it.id)
            MenuEntry("${prefix}open/${it.id}", it.title, checked = shown) { workspace.show(it.id) }
                .withDetail { if (shown) DockStrings.show.text else MarkIStrings.open.text }
        }
        open(entries + MenuEntry("${prefix}reset", DockStrings.reset.text) { workspace.reset() }
            .withLabel { DockStrings.reset.text },
            Rect(bounds.centerX - 126, bounds.y + 8, 0.0, 0.0))
    }

    private fun actions(tabs: DockTabs, at: Rect) {
        val id = tabs.active
        val entries = mutableListOf<MenuEntry>()
        fun action(key: String, title: LocalizedString, target: String? = null, run: () -> Unit) {
            fun label() = if (target == null) title.text else title(target)
            val item = MenuEntry("${prefix}move/$key", label(), choose = run).withLabel(::label)
            if (target != null) item.withNarrowLabel { DockStrings.merge.text to target }
            entries += item
        }
        if (tabs.ids.size > 1) for (tab in tabs.ids) {
            entries += MenuEntry("${prefix}pick/$tab", workspace.panels.getValue(tab).title, checked = tab == id) {
                workspace.show(tab)
            }
        }
        action("left", DockStrings.left) { workspace.dock(id, Dock.left()) }
        action("right", DockStrings.right) { workspace.dock(id, Dock.right()) }
        action("top", DockStrings.top) { workspace.dock(id, Dock.top()) }
        action("bottom", DockStrings.bottom) { workspace.dock(id, Dock.bottom()) }
        action("float", DockStrings.floatPanel) {
            workspace.dock(id, Dock.Floating(Rect(40.0, 40.0, 260.0, 300.0)))
        }
        if (workspace.canDetach && (key == 0 || workspace.layout.frame(key)?.root?.panels()?.size != 1)) {
            action("detach", DockStrings.detach) { workspace.detach(id) }
        }
        val adjust = adjustments(tabs)
        if (adjust.isNotEmpty()) action("adjust", DockStrings.adjust) { open(adjust, at) }
        for (target in workspace.panels.values) {
            if (target.id !in tabs.ids && workspace.isSelected(target.id)) {
                action("tab/${target.id}", DockStrings.mergeWith, target.title) { workspace.dock(id, Dock.Tab(target.id)) }
            }
        }
        action("all", DockStrings.all, run = ::showPanels)
        open(entries, at)
    }

    fun dismiss() { menu = null }

    /** Wheel and key events can arrive after a popup opens but before the next native paint.
     * Reuse Window's layout pass. Embedded hosts supply their input targets with each frame. */
    fun refreshInput() {
        val surface = window?.contentSurface ?: return
        if (!retired) surface.refreshPendingLayout()
    }

    fun key(event: Key): Boolean {
        if (retired) return false
        refreshInput()
        menu?.let { return it.key(event, ::dismiss, workspace::invalidate) }
        if (modalOwner != null || workspace.docking == null) return input.key(event)
        if (event.name == "f2" && !event.command && !event.alt && !event.control) {
            showPanels()
            return true
        }
        if (event.name == "escape" && (workspace.drag != null || workspace.resize != null)) {
            workspace.cancel()
            return true
        }
        return input.key(event)
    }

    fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {
        refreshInput()
        val current = menu ?: return input.wheel(at, dx, dy, zoom)
        if (current.scroll(dy)) workspace.invalidate()
    }

    fun blur() {
        input.blur()
        dismiss()
        if (!retired && (workspace.drag == null || workspace.drag?.window == key)) workspace.cancel()
    }
}

private fun Scene.dockCommand(
    id: String, glyph: String, at: Rect, name: String, hint: String? = null,
    danger: Boolean = false, action: () -> Unit,
) {
    if (at.w < 8 || at.h <= 0) return
    if (active(id)) rounded(at, if (isPressed(id)) colors.pressed else colors.hover)
    label(glyph, at, color = if (danger) colors.danger else colors.text, center = true)
    item(id, at, name, role = Role.BUTTON, hint = hint, action = action)
}
