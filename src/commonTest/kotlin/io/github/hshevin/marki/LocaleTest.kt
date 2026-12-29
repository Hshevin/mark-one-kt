package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import kotlin.test.*

class LocaleTest {
    @AfterTest fun restore() = MarkILocale.use(MarkILanguage.SIMPLIFIED_CHINESE)

    @Test fun preferredOrderScriptsFallbackAndOverrides() {
        assertEquals(MarkILanguage.FRENCH, MarkILocale.match(listOf("de", "fr_CA.UTF-8", "en")))
        assertEquals(MarkILanguage.SIMPLIFIED_CHINESE, MarkILocale.match(listOf("ZH-hans-SG")))
        assertEquals(MarkILanguage.ENGLISH, MarkILocale.match(listOf("zh-TW", "zh-Hant", "en-US", "fr")))
        assertEquals(MarkILanguage.FRENCH, MarkILocale.match(listOf("C", ""), MarkILanguage.FRENCH))
        MarkILocale.useSystem()
        assertEquals(MarkILocale.match(MarkILocale.systemLanguages), MarkILocale.language)
        val replacements = mutableMapOf(MarkIStrings.closeNamed to "{0} — close")
        MarkILocale.use(MarkILanguage.ENGLISH, replacements)
        replacements.clear()
        assertEquals("{0} — close", MarkIStrings.closeNamed("{0}"))
        assertEquals("Dock left", DockStrings.left.text)
        assertFailsWith<IllegalArgumentException> {
            MarkILocale.use(MarkILanguage.FRENCH, mapOf(MarkIStrings.closeNamed to "Fermer"))
        }
        assertEquals("Close menu", MarkIStrings.closeMenu.text)
        MarkILocale.use(MarkILanguage.FRENCH)
        assertEquals("Fermer A", MarkIStrings.closeNamed("A"))
        assertEquals("Ligne 42", DesignStrings.row(42))
    }

    private class Host : WindowPeer {
        val measured = MeasuredCanvas()
        val canvas: Canvas = object : Canvas by measured, TextMeasurementCanvas {
            override val textMeasurementKey: Any = "fonts"
        }
        override val layoutCanvas: Canvas get() = canvas
        var edits = 0
        var redraws = 0
        var label = ""
        var title = ""
        override fun updateTitle(title: String) { this.title = title }
        override fun editorLabelChanged(label: String) { this.label = label }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            edits++
            label = field.label
            return true
        }
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit() = null
        override fun redraw() { redraws++ }
        override fun copy(text: String) = false
        override fun paste(): String? = null
        override fun chooseFile(title: String): String? = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() {}
        val draft = TextField("draft", "Draft", "42").withLabel { DesignStrings.red.text }
        var created = 0
        val slot = LocalKey<Any>("model")
        private val design = DesignSystem()
        val window = Window(design.options("test.locale", "Test").withTitle { MarkIStrings.edit.text }, this) { host ->
            design.content(host) {
                region("bar", Unit) {
                    remember(slot) { created++; Any() }
                    row("tools") { button("save", MarkIStrings.save.text) {} }
                }
                textField(draft)
            }
        }
        val surface get() = window.surface
        init { surface.enableSemantics() }
        fun paint() = window.paint(canvas, Rect(0.0, 0.0, 340.0, 280.0), 1.25, true)
        fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }
    }

    @Test fun twoWindowsReflowCachedRegionsWithoutReplacingEditorsOrReaderTargets() {
        val first = Host()
        val second = Host()
        try {
            first.paint()
            second.paint()
            first.window.focus(first.draft)
            first.paint()
            val save = second.node("bar/save")
            assertTrue(second.surface.perform(save.serial, Act.FOCUS))
            second.paint()
            first.measured.calls.clear()
            val before = first.redraws
            MarkILocale.use(MarkILanguage.FRENCH)
            assertTrue(first.redraws > before)
            assertTrue(second.surface.needsFrame)
            first.paint()
            second.paint()
            assertEquals("Édition", first.title)
            assertEquals("Rouge", first.label)
            assertSame(first.draft, first.surface.editing)
            assertEquals("42", first.draft.text)
            assertEquals(1, first.edits)
            assertTrue(first.measured.calls.any { it.first == "Enregistrer" })
            val translated = second.node("bar/save")
            assertEquals("Enregistrer", translated.info.name)
            assertTrue(translated.info.at.w > save.info.at.w)
            assertEquals(save.serial, translated.serial)
            assertEquals(save.serial, second.surface.semantics.focus)
            assertEquals(1, first.created)
            assertEquals(1, second.created)
            second.window.closed()
            val retired = second.redraws
            MarkILocale.use(MarkILanguage.FRENCH, mapOf(MarkIStrings.save to "Écrire"))
            first.paint()
            assertEquals("Écrire", first.node("bar/save").info.name)
            assertEquals(retired, second.redraws)
        } finally {
            first.window.closed()
            second.window.closed()
        }
    }
}
