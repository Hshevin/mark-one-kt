package io.github.hshevin.marki.integration

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlin.test.*

class WorkspaceThemeTest {
    private val focus = Rgba(233, 21, 122)
    private val theme = Theme(false, palette = Scheme.light.copy(focus = focus)).withDensity(Density.COMPACT)
    private val design = DesignSystem { if (it) Theme(true) else theme }
    private val options = design.options("workspace.theme", "Workspace")
    private var strokes = 0
    private val strips = mutableListOf<Rgba>()
    private val canvas = object : Canvas by MeasuredCanvas() {
        override fun fill(box: Rect, color: Rgba) {
            if (color == focus) strokes++
            if (box.h == 2.0) strips += color
        }
    }
    private var edits = 0
    private val visibility = mutableListOf<Boolean>()
    private val peer = object : WindowPeer {
        override val layoutCanvas = canvas
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            edits++
            return true
        }
        override fun place(box: Rect, style: FieldStyle) {}
        override fun showEditor(visible: Boolean) { visibility += visible }
        override fun endEdit(): String? = null
        override fun copy(text: String) = false
        override fun paste(): String? = null
        override fun chooseFile(title: String): String? = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() {}
    }

    private fun Window.draw(dark: Boolean = false) {
        strokes = 0
        strips.clear()
        paint(canvas, Rect(0.0, 0.0, 800.0, 460.0), 1.25, dark)
    }

    @Test fun appearanceIsOptInAndKeepsHeaderInTheSupportedRange() {
        val regular = Theme(false)
        val brand = Rgba(24, 123, 104)
        assertEquals(WorkspaceStyle(regular.sizes.control, brand), regular.branded(brand).workspaceStyle())
        assertTrue(theme.workspaceStyle().header < regular.workspaceStyle().header)
        assertEquals(22.0, theme.copy(sizes = Sizes(control = 20.0)).workspaceStyle().header)
        assertEquals(96.0, theme.copy(sizes = Sizes(control = 140.0)).workspaceStyle().header)
        assertEquals(WorkspaceStyle(32.0, null), WorkspaceStyle())
        assertFailsWith<IllegalArgumentException> { WorkspaceStyle(21.0) }
        val embedded = Workspace("embedded", {}, style = theme.workspaceStyle()) {
            panel("a", "Tools") { _, _ -> }
        }
        assertNull(embedded.docking)
        assertFalse(embedded.dock("a", Dock.left()))
        embedded.closed()
    }

    @Test fun fixedTabsFollowWindowColorsAndRetireReusedActionsOnTheFirstFrame() {
        val calls = mutableListOf<String>()
        lateinit var workspace: Workspace
        val host = Window(options, peer) { window ->
            window.workspace("desk", style = theme.workspaceStyle(accent = null)) {
                for (id in listOf("first", "second")) {
                    val ui = UiState(window, id, animate = false)
                    val start = if (id == "first") Dock.right(280.0) else Dock.Tab("first")
                    panel(id, id, start, input = ui) { scene, box ->
                        ui.paint(scene, box, design.theme(window.dark)) {
                            button("edit", "Edit", subject = "same") { calls += id }
                        }
                    }
                }
            }.also { workspace = it }
        }
        val surface = host.surface
        fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }
        try {
            surface.enableSemantics()
            host.draw()
            assertNull(workspace.docking)
            assertFalse(workspace.canDetach)
            assertFalse(surface.key(Key("f2")))
            assertFalse(workspace.close("first"))
            assertFalse(workspace.restore(workspace.save()))
            assertTrue(surface.semantics.nodes.none { it.info.role == Role.SPLITTER })
            assertEquals(theme.sizes.control, node("desk/dock/tab/first").info.at.h)
            assertTrue(theme.palette.accent in strips)
            val old = node("edit").serial
            assertTrue(surface.perform(old, Act.FOCUS))
            host.draw()
            assertTrue(strokes > 0)
            assertTrue(workspace.show("second"))
            host.draw()
            assertEquals(0, strokes)
            assertNull(surface.semantics.focus)
            assertNotEquals(old, node("edit").serial)
            assertFalse(surface.perform(old, Act.PRESS))
            assertTrue(surface.perform(node("edit").serial, Act.PRESS))
            assertEquals(listOf("second"), calls)
            host.draw(dark = true)
            assertTrue(Scheme.dark.accent in strips)
            assertFalse(workspace.dock("second", Dock.left()))
        } finally { host.closed() }
    }

    @Test fun panelMenuKeepsTheRestOfTheWorkspaceOutOfTheModalActionTree() {
        // One panel is painted before the center, the other after it.
        for (dock in listOf(Dock.left(260.0), Dock.right(260.0))) {
            checkPanelMenu(dock, null)
            checkPanelMenu(dock, DockOptions())
        }
    }

    private fun checkPanelMenu(dock: Dock, docking: DockOptions?) {
        var calls = 0
        var choices = 0
        val background = object : SurfaceContent {
            override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) {
                fail("A wheel event reached the center while the panel menu was open")
            }
        }
        val host = Window(options, peer) { window ->
            val ui = UiState(window, "tools", animate = false)
            window.workspace("desk", docking = docking, style = theme.workspaceStyle()) {
                panel("tools", "Tools", dock, input = ui) { scene, box ->
                    ui.paint(scene, box, theme) {
                        menuButton("actions", "Actions") { listOf(MenuEntry("ok", "OK") { choices++ }) }
                    }
                }
                center(input = background) { scene, box -> scene.item("outside", box.copy(h = 46.0), "Run", role = Role.BUTTON) { calls++ } }
            }
        }
        try {
            val surface = host.surface
            surface.enableSemantics()
            host.draw()
            val other = surface.semantics.nodes.single { it.info.id == "outside" }
            val at = surface.targets.single { it.id == "actions" }.at.center
            surface.press(at)
            surface.release(at)
            host.draw()
            val nodes = surface.semantics.nodes
            assertTrue(nodes.any { it.info.role == Role.MENU })
            val accepted = surface.perform(other.serial, Act.PRESS)
            surface.press(other.info.at.center)
            surface.release(other.info.at.center)
            assertEquals(0, calls, "A modal menu must block pointer and accessibility actions in adjacent panes")
            assertFalse(accepted)
            assertTrue(nodes.none { it.info.id == "outside" })
            assertTrue(nodes.none { it.info.role == Role.SPLITTER })
            host.draw()
            if (surface.semantics.nodes.any { it.info.role == Role.MENU }) {
                assertTrue(surface.key(Key("escape")))
                host.draw()
            }
            assertEquals(0, choices)
            assertFalse(surface.perform(other.serial, Act.PRESS))
            val restored = surface.semantics.nodes.single { it.info.id == "outside" }
            assertTrue(surface.perform(restored.serial, Act.PRESS))
            assertEquals(1, calls)
            surface.press(at)
            surface.release(at)
            // Native events can arrive before the frame requested by the opening click.
            surface.wheel(other.info.at.center, 0.0, 20.0)
            surface.key(Key("f2"))
            surface.keyUp(Key("f2"))
            host.draw()
            assertEquals("actions.menu", surface.semantics.nodes.single { it.info.role == Role.MENU }.info.id)
            assertTrue(surface.key(Key("down")))
            assertTrue(surface.key(Key("enter")))
            assertEquals(1, choices)
            assertEquals(1, calls)
        } finally { host.closed() }
    }

    @Test fun customLayoutHidesAndRestoresTheSameDesignEditorUnderAFloatingPanel() {
        val field = TextField("query", "Search", "MarkI")
        lateinit var workspace: Workspace
        val host = Window(options, peer) { window ->
            val ui = UiState(window, "search", animate = false)
            window.workspace("desk", docking = DockOptions(nativeWindows = false), style = theme.workspaceStyle()) {
                panel("search", "Search", Dock.left(260.0), input = ui) { scene, box ->
                    ui.paint(scene, box, theme) { searchField(field) }
                }
                panel("tools", "Tools") { _, _ -> }
            }.also { workspace = it }
        }
        try {
            val surface = host.surface
            surface.enableSemantics()
            host.draw()
            host.focus(field)
            host.draw()
            assertSame(field, surface.editing)
            val initial = workspace.save()
            assertTrue(workspace.dock("tools", Dock.Floating(Rect(0.0, 0.0, 300.0, 220.0))))
            host.draw()
            assertEquals(listOf(false), visibility)
            assertTrue(surface.semantics.nodes.none { it.info.id == field.id })
            assertTrue(surface.targets.none { it.id == field.id })
            assertTrue(workspace.restore(initial))
            host.draw()
            assertEquals(listOf(false, true), visibility)
            assertSame(field, surface.editing)
            assertEquals(1, edits)
            assertTrue(surface.semantics.nodes.single { it.info.id == field.id }.info.nativeEditor)
            assertFalse(workspace.canDetach)
            host.finishText()
            assertTrue(surface.key(Key("f2")))
            host.draw()
            assertTrue(surface.semantics.nodes.any { it.info.role == Role.MENU })
            assertTrue(surface.key(Key("escape")))
            host.draw()
            assertEquals(initial, workspace.save())
        } finally { host.closed() }
    }
}
