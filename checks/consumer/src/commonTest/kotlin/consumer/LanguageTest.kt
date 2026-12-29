package consumer

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlin.test.*

/** Public APIs only. No source-set sharing with the framework or its translation catalogs. */
class LanguageTest {
    private class Peer : SurfacePeer {
        var redraws = 0
        override fun redraw() { redraws++ }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? = null
        override fun copy(text: String) = false
    }

    @Test fun installedLibraryAcceptsANewLanguageAndKeepsTheFocusedControl() {
        val theme = Theme(false)
        val peer = Peer()
        val surface = Surface(peer, object : SurfaceContent {})
        val ui = UiState(surface, animate = false)
        val bounds = Rect(0.0, 0.0, 600.0, 210.0)
        val draft = LocalizedString("notes.draft", "Draft {0}", mapOf("ja" to "下書き {0}", "de" to "Entwurf {0}"))
        val key = LocalKey<Any>("document")
        var created = 0
        var saved = 0
        fun paint() = offscreen(750, 263, 1.25) { canvas ->
            surface.frame(1.25) { hits, over, down ->
                val scene = Scene(canvas, theme.palette.colors(), 1.25, hits, over, down)
                surface.describe(scene, bounds) {
                    ui.paint(scene, bounds, theme) {
                        region("editor", Unit) {
                            remember(key) { created++; Any() }
                            row("tools") {
                                button("save", MarkIStrings.save.text) { saved++ }
                                button("draft", draft(42)) {}
                            }
                        }
                    }
                }
            }
        }.use { it.copyRgba() }
        fun node(id: String) = surface.semantics.nodes.single { it.info.id == "editor/$id" }
        try {
            assertFalse("it" in MarkILocale.availableTags)
            assertEquals("zh-Hant", MarkILocale.matchTag(listOf("zh_HK.UTF-8")))
            MarkILocale.use("ja-JP")
            surface.enableSemantics()
            paint()
            val save = node("save")
            assertEquals("保存", save.info.name)
            assertEquals("下書き 42", node("draft").info.name)
            assertTrue(surface.perform(save.serial, Act.FOCUS))
            val first = paint()
            MarkILocale.use("de_AT.UTF-8")
            assertFalse(first.contentEquals(paint()))
            assertEquals("Speichern", node("save").info.name)
            assertEquals("Entwurf 42", node("draft").info.name)
            assertTrue(node("save").info.at.w > save.info.at.w)
            assertEquals(save.serial, surface.semantics.focus)

            MarkILocale.register("it", mapOf(
                "marki.core.save" to "Salva", "marki.core.closeNamed" to "Chiudi {0}",
                DesignStrings.row.key to "Riga {0}", DockStrings.left.key to "Ancora a sinistra",
                draft.key to "Bozza {0}",
            ))
            assertEquals("it", MarkILocale.matchTag(listOf("it_CH", "de-AT")))
            MarkILocale.use("it-CH")
            paint()
            assertEquals("Salva", node("save").info.name)
            assertEquals("Bozza 42", node("draft").info.name)
            assertEquals("Chiudi {0}", MarkIStrings.closeNamed("{0}"))
            assertEquals("Riga 7", DesignStrings.row(7))
            assertEquals("Ancora a sinistra", DockStrings.left.text)
            assertEquals("Cancel", MarkIStrings.cancel.text)
            val before = peer.redraws
            MarkILocale.register("it-CH", mapOf(MarkIStrings.save.key to "Salva una copia"))
            assertTrue(peer.redraws > before)
            paint()
            assertEquals("Salva una copia", node("save").info.name)
            MarkILocale.use("it-CH", mapOf("marki.core.save" to "Salva con nome"))
            paint()
            assertEquals("Salva con nome", node("save").info.name)
            assertEquals("Bozza 42", node("draft").info.name)
            assertEquals(save.serial, node("save").serial)
            assertEquals(save.serial, surface.semantics.focus)
            assertEquals(1, created)
            assertTrue(surface.perform(save.serial, Act.PRESS))
            assertEquals(1, saved)
        } finally {
            surface.close()
            MarkILocale.unregister("it-CH")
            MarkILocale.unregister("it")
            MarkILocale.use(MarkILanguage.SIMPLIFIED_CHINESE)
        }
    }
}
