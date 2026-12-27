package gallery

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlin.test.*

class GalleryTest {
    @Test fun everyCatalogEntryUsesNativeMetricsAndProducesAccessibleContent() {
        assertEquals(examples.size, examples.map { it.id }.toSet().size)
        for (example in examples) {
            val shot = render(Options(page = example.id, width = 660, height = 640))
            assertTrue(shot.labels.isNotEmpty() && shot.labels.all { it.advance != null }, example.id)
            assertTrue(shot.nodes.any { it.name == example.title }, example.id)
            assertEquals(shot.nodes.map { it.id }.toSet().size, shot.nodes.size, example.id)
            assertTrue(shot.placements.any { it.id == "page.title" }, example.id)
        }
    }

    @Test fun capturesExerciseThePointerKeyboardAndModalPaths() {
        fun frame(state: String) = render(Options(page = "Button", state = state, target = "save"))
        val idle = frame("normal")
        val hover = frame("hover")
        val press = frame("pressed")
        val focus = frame("focus")
        fun Snapshot.fill() = labels.single { it.id == "save" }.background
        assertNotEquals(idle.fill(), hover.fill())
        assertNotEquals(hover.fill(), press.fill())
        fun local(state: String) = render(Options(page = "Themed", state = state, target = "accept.true"))
            .labels.single { it.id == "accept.true" }.background
        assertNotEquals(local("normal"), local("hover"))
        assertTrue(focus.nodes.single { it.id == "save" }.focused)
        val menu = render(Options(page = "MenuButton", state = "menu"))
        assertTrue(menu.nodes.any { it.role == Role.MENU })
        assertTrue(menu.nodes.none { it.id == "actions" })
        assertTrue(menu.nodes.single { it.id == "pin" }.focused)
        assertTrue(menu.nodes.single { it.id == "share" }.acts.isEmpty())
        assertTrue(menu.placements.any { it.id == "pin" && it.layer == Layer.OVERLAY })
        val narrow = render(Options(width = 320, height = 240, state = "menu"))
        assertTrue(narrow.nodes.any { it.role == Role.MENU })
        assertTrue(narrow.nodes.none { it.id == "autosave" })
    }

    @Test fun editorUpdatesTheActualThemeValidatesInputAndCanRestoreIt() {
        val model = GalleryModel(Options(page = "ThemeEditor"))
        val host = object : SurfacePeer {
            override fun redraw() {}
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
            override fun copy(text: String) = false
        }
        val surface = Surface(host, object : SurfaceContent {})
        val ui = UiState(surface)
        surface.enableSemantics()
        try {
            bitmap(800, 760, 1.0, null) { canvas ->
                fun draw() = surface.frame(1.0) { hits, hover, pressed ->
                    val theme = model.resolve(false)
                    val scene = Scene(canvas, theme.palette.colors(), 1.0, hits, hover, pressed)
                    val area = Rect(0.0, 0.0, 800.0, 760.0)
                    surface.describe(scene, area) { ui.paint(scene, area, theme) { gallery(model, area.w) } }
                }
                fun act(id: String, text: String? = null): Boolean {
                    val serial = surface.semantics.nodes.single { it.info.id == id }.serial
                    val ok = surface.perform(serial, if (text != null) Act.SET_TEXT else Act.PRESS, text)
                    draw()
                    return ok
                }
                draw()
                assertTrue(act("brand.hex", "#ffdd00"))
                val color = Rgba(255, 221, 0)
                assertEquals(color, model.resolve(true).palette.accent)
                assertTrue(act("brand.hex", "??"))
                assertTrue(model.invalidColor)
                assertEquals(color, model.resolve(true).palette.accent)
                assertFalse(act("export"))
                assertTrue(act("preset.绿"))
                assertFalse(model.invalidColor)
                assertTrue(act("corners"))
                assertTrue(act("reduce"))
                assertTrue(act("density"))
                assertTrue(model.resolve(false).motion.reduced)
                var copied = ""
                model.copy = { copied = it; true }
                assertTrue(act("export"))
                assertTrue(copied.contains("Density.COMPACT"))
                assertTrue(copied.contains("reduced = true"))
                assertTrue(copied.contains(".branded("))
                assertTrue(act("restore"))
                assertEquals(Theme(false), model.resolve(false))
            }
        } finally {
            ui.clear()
            surface.close()
        }
    }
}
