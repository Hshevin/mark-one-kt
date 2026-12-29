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
        assertEquals(MarkILocale.matchTag(MarkILocale.systemLanguages), MarkILocale.tag)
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

    @Test fun catalogsAreCompleteAndEveryPlaceholderMatchesItsOwner() {
        val tags = setOf("zh-Hans", "zh-Hant", "en", "fr", "ja", "ko", "de", "es", "pt")
        assertEquals(tags, MarkILocale.builtInTags.toSet())
        val all = MarkIStrings.entries + DesignStrings.entries + DockStrings.entries
        assertEquals(all.size, all.map { it.key }.toSet().size)
        for (entry in all) {
            assertTrue(entry.key.startsWith("marki."))
            for (tag in tags) {
                val text = assertNotNull(entry.translated(tag), "$tag / ${entry.key}")
                entry.validate(text)
            }
        }
        assertEquals(tags, coreTranslations.keys)
        assertEquals(tags, designTranslations.keys)
        assertEquals(tags, dockTranslations.keys)
        for (catalog in listOf(coreTranslations, designTranslations, dockTranslations)) {
            for (translations in catalog.values) assertEquals(catalog.getValue("en").keys, translations.keys)
        }
    }

    @Test fun scriptWinsOverRegionAndUntranslatedKeysNeverCrossScripts() {
        for ((requested, expected) in mapOf(
            "ZH_tw.UTF-8" to "zh-Hant", "zh-hk" to "zh-Hant", "zh-MO" to "zh-Hant",
            "zh-hant-CN" to "zh-Hant", "zh-Hans-TW" to "zh-Hans", "zh" to "zh-Hans",
            "ZH_sg" to "zh-Hans", "ja-JP-u-ca-japanese" to "ja", "de_AT" to "de",
            "ko-KR" to "ko", "es-419" to "es", "pt_BR.UTF-8" to "pt",
        )) assertEquals(expected, MarkILocale.matchTag(listOf("C", requested, "en")), requested)
        assertEquals("fr", MarkILocale.matchTag(listOf("zh-Latn", "fr-CA")))
        MarkILocale.use("zh-Hant-CN")
        assertEquals("儲存", MarkIStrings.save.text)
        assertEquals("Open", LocalizedString("打开", "Open", "Ouvrir").text)
        MarkILocale.use("ZH_hans_tw.UTF-8")
        assertEquals("zh-Hans-TW", MarkILocale.tag)
        assertEquals("保存", MarkIStrings.save.text)
        assertFailsWith<IllegalArgumentException> { MarkILocale.use("bad--tag") }
        assertEquals("zh-Hans-TW", MarkILocale.tag)
    }

    @Test fun registeredScriptsOverridesAndInvalidPlaceholdersAreResolvedPerKey() {
        val greeting = LocalizedString("app.greeting", "Hello {0}", mapOf("sr-Latn" to "Zdravo {0}"))
        val copy = LocalizedString("app.greeting", "Hi {0}")
        try {
            val resources = mutableMapOf("app.greeting" to "Pozdrav {0}", "marki.core.save" to "Sačuvaj")
            MarkILocale.register("sr-Latn", resources)
            resources.clear()
            MarkILocale.register("sr-Latn-RS", mapOf("app.greeting" to "Invalid {1}"))
            assertEquals("sr-Latn-RS", MarkILocale.matchTag(listOf("sr_RS.UTF-8@latin")))
            assertEquals("fr", MarkILocale.matchTag(listOf("sr-Cyrl", "fr")))
            MarkILocale.use("sr_RS@latin")
            assertEquals("Sačuvaj", MarkIStrings.save.text)
            assertEquals("Pozdrav {0}", greeting("{0}"))
            assertEquals("Pozdrav X", copy("X"))
            assertEquals("Cancel", MarkIStrings.cancel.text)
            MarkILocale.use("sr-Latn", mapOf(copy.key to "Ćao {0}"))
            assertEquals("Ćao X", greeting("X"))
            MarkILocale.use("sr-Latn")
            MarkILocale.unregister("sr-Latn")
            assertEquals("Zdravo X", greeting("X"))
            assertEquals("Hi X", copy("X"))
        } finally {
            MarkILocale.unregister("sr-Latn")
            MarkILocale.unregister("sr-Latn-RS")
        }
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
