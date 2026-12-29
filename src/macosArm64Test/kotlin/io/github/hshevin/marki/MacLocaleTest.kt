@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
@file:Suppress("DEPRECATION")

package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.darwin.NSObject
import kotlin.test.*

class MacLocaleTest {
    @Test fun applicationOwnedMenuSurvivesLanguageChangesAndRunLoopExit() = autoreleasepool {
        val app = NSApplication.sharedApplication
        val previous = app.mainMenu
        val replacement = NSMenu("Host")
        fun create() = NSMenu(MarkIStrings.edit.text)
        try {
            app.withLocalizedMenu(::create) {
                MarkILocale.use(MarkILanguage.FRENCH)
                assertEquals("Édition", app.mainMenu?.title)
            }
            assertEquals(previous, app.mainMenu)
            app.withLocalizedMenu(::create) {
                app.mainMenu = replacement
                MarkILocale.use(MarkILanguage.ENGLISH)
                assertEquals(replacement, app.mainMenu)
            }
            assertEquals(replacement, app.mainMenu)
        } finally {
            app.mainMenu = previous
            MarkILocale.use(MarkILanguage.SIMPLIFIED_CHINESE)
        }
    }

    @Test fun twoUnshownAppKitWindowsKeepTheirReaderObjectsAndEditingSelection() = autoreleasepool {
        NSApplication.sharedApplication
        val design = DesignSystem()
        val draft = TextField("input", "Name", "Draft").withLabel { DesignStrings.red.text }
        fun open(id: String, field: TextField): MacWindow {
            val options = design.options("org.example.$id", id).withTitle { MarkIStrings.edit.text }
            return MacWindow(options) { window ->
                design.content(window) {
                    row("tools") { button("save", MarkIStrings.save.text) {} }
                    textField(field)
                }
            }
        }
        val first = open("one", draft)
        val second = open("two", TextField("other", "Other"))
        fun MacWindow.paint() {
            assertFalse(native.isVisible())
            offscreen(450, 320) { owner.paint(it, Rect(0.0, 0.0, 450.0, 320.0), 1.0, false) }.close()
        }
        fun MacWindow.child(id: String) = surface.accessibilityChildren().orEmpty()
            .filterIsInstance<NSAccessibilityProtocol>().single { it.accessibilityIdentifier() == id }
        try {
            for (host in listOf(first, second)) {
                host.paint()
                (host.surface as NSObject).accessibilityAttributeValue(NSAccessibilityChildrenAttribute)
                host.paint()
            }
            val save = second.child("save")
            assertEquals("保存", save.accessibilityLabel())
            first.owner.focus(draft)
            first.paint()
            val editor = assertNotNull(first.editor)
            editor.setSelectedRange(NSMakeRange(1u, 3u))
            MarkILocale.use(MarkILanguage.FRENCH)
            first.paint()
            second.paint()
            assertEquals("Édition", first.native.title)
            assertEquals("Édition", second.native.title)
            assertSame(save, second.child("save"))
            assertEquals("Enregistrer", save.accessibilityLabel())
            assertSame(editor, first.editor)
            assertEquals("Rouge", editor.accessibilityLabel())
            assertEquals("Draft", editor.string)
            assertTrue(NSEqualRanges(NSMakeRange(1u, 3u), editor.selectedRange))
        } finally {
            first.native.close()
            second.native.close()
            MarkILocale.use(MarkILanguage.SIMPLIFIED_CHINESE)
        }
    }
}
