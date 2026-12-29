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
