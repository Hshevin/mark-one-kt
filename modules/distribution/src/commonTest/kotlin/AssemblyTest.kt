package consumer

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import io.github.hshevin.marki.integration.workspaceStyle
import kotlin.test.*

/** Against the distribution's actual KLIB graph. No implementation opt-ins. */
class AssemblyTest {
    private class Peer : SurfacePeer {
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? = null
        override fun copy(text: String) = false
    }

    @Test fun languageReflowsAnOpenMenuAndKeepsItsKeyboardSelection() {
        val theme = Theme(true)
        val surface = Surface(Peer(), object : SurfaceContent {})
        val ui = UiState(surface, animate = false)
        val bounds = Rect(0.0, 0.0, 340.0, 260.0)
        var selected = 0
        fun paint() = offscreen(425, 325, 1.25) { canvas ->
            surface.frame(1.25) { hits, over, down ->
                val scene = Scene(canvas, theme.palette.colors(), 1.25, hits, over, down)
                surface.describe(scene, bounds) {
                    ui.paint(scene, bounds, theme) {
                        region("commands", Unit) {
                            row("bar") {
                                menuButton("edit", MarkIStrings.edit.text) {
                                    listOf(MenuEntry("save", MarkIStrings.save.text) { selected++ }
                                        .withLabel { MarkIStrings.save.text })
                                }
                            }
                        }
                    }
                }
            }
        }.use { it.copyRgba() }
        fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }
        try {
            surface.enableSemantics()
            paint()
            val at = node("commands/edit").info.at.center
            surface.press(at)
            surface.release(at)
            paint()
            assertTrue(ui.key(Key("down")))
            val before = paint()
            val serial = node("save").serial
            MarkILocale.use(MarkILanguage.FRENCH)
            assertFalse(before.contentEquals(paint()))
            assertEquals("Édition", node("commands/edit.menu").info.name)
            assertEquals("Fermer le menu", node("commands/edit.menu-close").info.name)
            assertEquals("Enregistrer", node("save").info.name)
            assertEquals(serial, node("save").serial)
            assertEquals(serial, surface.semantics.focus)
            assertTrue(ui.key(Key("enter")))
            assertEquals(1, selected)
        } finally {
            surface.close()
            MarkILocale.use(MarkILanguage.SIMPLIFIED_CHINESE)
        }
    }

    @Test fun fixedPanelHostsARealDesignControlAndRetiresItsOldAction() {
        val theme = Theme(false)
        val bounds = Rect(0.0, 0.0, 530.0, 230.0)
        val count = stateOf(1)
        var id = "first"
        val released = mutableListOf<String>()
        val slot = LocalKey<String>("name") { released += it }
        lateinit var ui: UiState
        lateinit var surface: Surface
        val panel = Workspace("area", { surface.invalidate() }, style = theme.workspaceStyle()) {
            center { _, _ -> }
            panel("tools", "Tools") { scene, box ->
                ui.paint(scene, box, theme) {
                    val owner = remember(slot, id) { id }
                    button("add", "$owner ${count.value}", subject = owner) { count.value++ }
                }
            }
        }
        surface = Surface(Peer(), panel)
        ui = UiState(surface, animate = false)
        fun paint() {
            offscreen(530, 230, 1.0) { canvas ->
                surface.frame(1.0) { hits, hover, pressed ->
                    val scene = Scene(canvas, theme.palette.colors(), 1.0, hits, hover, pressed)
                    surface.describe(scene, bounds) { panel.paint(scene, bounds) }
                }
            }.close()
        }
        try {
            assertNull(panel.docking)
            assertFalse(panel.dock("tools", Dock.left()))
            surface.enableSemantics()
            surface.refreshForInput = ::paint
            paint()
            val first = surface.semantics.nodes.single { it.info.id == "add" }
            assertEquals("first 1", first.info.name)
            val at = first.info.at.center
            surface.press(at)
            surface.release(at)
            assertEquals(2, count.value)
            id = "other"
            surface.invalidate()
            paint()
            assertEquals(listOf("first"), released)
            assertFalse(surface.perform(first.serial, Act.PRESS))
            val replacement = surface.semantics.nodes.single { it.info.id == "add" }
            assertEquals("other 2", replacement.info.name)
            assertTrue(surface.perform(replacement.serial, Act.PRESS))
            assertEquals(3, count.value)
        } finally {
            panel.closed()
            surface.close()
        }
        assertEquals(listOf("first", "other"), released)
    }

    @Test fun overlayKeepsPriorityAcrossPaintOrderAndAFailedSiblingCannotLeaveLiveActions() {
        val surface = Surface(Peer(), object : SurfaceContent {})
        val bar = UiState(surface, "bar", animate = false)
        val body = UiState(surface, "page", animate = false)
        val theme = Theme(false)
        val area = Rect(0.0, 0.0, 400.0, 300.0)
        var first = true
        var invalid = false
        var selected = 0
        var leaked = 0
        val failures = mutableListOf<Exception>()
        surface.frameRecovery.onFailure = { failures += it }
        fun Scene.toolbar() = bar.paintOverlay(this, area.copy(h = 40.0), area, theme) {
            menuButton("zoom", "Zoom") { listOf(MenuEntry("fit", "Fit") { selected++ }) }
        }
        fun pixels() = offscreen(500, 375, 1.25) { canvas ->
            surface.frame(1.25) { hits, over, down ->
                val scene = Scene(canvas, theme.palette.colors(), 1.25, hits, over, down)
                surface.describe(scene, area) {
                    if (first) scene.toolbar()
                    body.paint(scene, area.copy(y = 40.0, h = 260.0), theme) {
                        button("under", "Under", size = Size.Grow) { leaked++ }
                        if (invalid) button("under", "Duplicate") {}
                    }
                    if (!first) scene.toolbar()
                }
            }
        }.use { it.copyRgba() }
        fun press(id: String) {
            val point = surface.targets.single { it.id == id }.at.center
            surface.press(point)
            surface.release(point)
        }
        try {
            surface.enableSemantics()
            surface.refreshForInput = { pixels() }
            pixels()
            press("zoom")
            val early = pixels()
            first = false
            assertTrue(early.contentEquals(pixels()))
            assertTrue(bar.menuOpen)
            assertTrue(surface.semantics.nodes.none { it.info.id == "under" })
            val old = surface.semantics.nodes.single { it.info.id == "fit" }.serial
            press("fit")
            assertEquals(1, selected)
            first = true
            pixels()
            press("zoom")
            invalid = true
            assertFalse(surface.frameRecovery.guard { pixels() })
            assertEquals(1, failures.size)
            assertFalse(bar.menuOpen)
            assertTrue(surface.targets.isEmpty() && surface.semantics.nodes.isEmpty())
            assertFalse(surface.perform(old, Act.PRESS))
            invalid = false
            assertTrue(surface.frameRecovery.retry())
            assertTrue(surface.frameRecovery.guard { pixels() })
            assertFalse(bar.menuOpen)
            assertEquals(0, leaked)
            assertEquals(1, selected)
            press("under")
            assertEquals(1, leaked)
        } finally { surface.close() }
    }

    @Test fun everyResourceGetsAReleaseAttemptEvenIfTheFirstDetachThrows() {
        val pages = mutableListOf("a", "b")
        val windows = mutableSetOf(1, 2)
        val failure = IllegalArgumentException("detach")
        val model = DocumentWindows<Int, String> { change ->
            change.dispatch(
                detach = { window, _ -> if (window == 1) throw failure },
                release = { pages.remove(it) },
                retire = { windows.remove(it) },
            )
        }
        for (key in windows) {
            model.register(key)
            model.add(key, pages[key - 1])
        }
        assertSame(failure, assertFailsWith<IllegalArgumentException> { model.closeAll() })
        assertTrue(model.tabs.isEmpty() && pages.isEmpty() && windows.isEmpty())
    }

    @Test fun documentTransferKeepsTheSameEditorAndCloseCanStillBeVetoed() {
        var ready = false
        val models = DocumentWindows<String, TextField>(mayClose = { ready })
        val field = TextField("draft", "Draft", "retained")
        assertTrue(models.register("a"))
        assertTrue(models.register("b"))
        assertTrue(models.add("a", field))
        assertTrue(models.move(field, "b"))
        assertSame(field, models.selected("b"))
        assertFalse(models.closeAll())
        assertEquals("b", models.owner(field))
        ready = true
        assertTrue(models.closeAll())
        assertNull(models.owner(field))
    }
}
