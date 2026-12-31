@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki.integration

import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import platform.AppKit.*
import platform.Foundation.*
import kotlin.test.*

class MacWorkspaceThemeTest {
    private fun MacWindow.draw() {
        val bitmap = assertNotNull(surface.bitmapImageRepForCachingDisplayInRect(surface.bounds))
        surface.cacheDisplayInRect(surface.bounds, bitmap)
    }

    private fun MacWindow.awaitEditor(field: TextField) {
        draw()
        val end = NSDate.dateWithTimeIntervalSinceNow(2.0)
        while (editor == null && end.timeIntervalSinceNow > 0)
            NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01))
        assertSame(field, owner.surface.editing)
        assertEquals(field.text, assertNotNull(editor).string)
    }

    @Test fun appKitCannotPressAnAdjacentButtonThroughAPanelMenu() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val design = DesignSystem()
        var calls = 0
        val host = MacWindow(design.options("test.workspace.menu", "Panel menu")) { window ->
            val ui = UiState(window, "actions", animate = false)
            window.workspace("menu") {
                panel("tools", "Tools", Dock.left(260.0), input = ui) { scene, box ->
                    ui.paint(scene, box, design.theme(window.dark)) {
                        menuButton("more", "More") { listOf(MenuEntry("info", "Info") {}) }
                    }
                }
                center { scene, box -> scene.item("run", box.copy(h = 48.0), "Run", role = Role.BUTTON) { calls++ } }
            }
        }
        fun children() = host.surface.accessibilityChildren().orEmpty().filterIsInstance<NSAccessibilityProtocol>()
        fun child(id: String) = children().single { it.accessibilityIdentifier() == id }
        try {
            host.native.alphaValue = 0.0
            host.native.ignoresMouseEvents = true
            host.native.orderFront(null)
            host.owner.surface.enableSemantics()
            host.draw()
            val previous = child("run")
            assertTrue(child("more").accessibilityPerformPress())
            host.draw()
            assertFalse(previous.accessibilityPerformPress())
            assertTrue(children().none { it.accessibilityIdentifier() == "run" })
            assertTrue(host.owner.surface.key(Key("escape")))
            host.draw()
            assertFalse(previous.accessibilityPerformPress())
            assertTrue(child("run").accessibilityPerformPress())
            assertEquals(1, calls)
        } finally { host.native.close() }
    }

    @Test fun themedInputUsesTheReceivingWindowAndKeepsConfirmedTextOnReturn() {
        val app = NSApplication.sharedApplication
        app.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val design = DesignSystem()
        val options = design.options("test.workspace.theme", "Themed editor")
        val field = TextField("file.name", "Name", "First")
        lateinit var desk: Workspace
        var current: Window? = null
        var ui: UiState? = null
        val main = MacWindow(options) { owner ->
            owner.appearance = Appearance.DARK
            owner.workspace("editor", docking = DockOptions(), style = design.theme(true).workspaceStyle()) {
                panel("file", "File", Dock.left(240.0)) { scene, box ->
                    val host = checkNotNull(window)
                    if (current !== host) {
                        ui?.clear()
                        current = host
                        ui = UiState(host, "file")
                    }
                    val theme = design.theme(host.dark)
                    assertSame(theme.palette.colors(), scene.colors)
                    ui!!.paint(scene, box, theme) { textField(field) }
                }
            }.also { desk = it }
        }
        try {
            main.native.alphaValue = 0.0
            main.native.ignoresMouseEvents = true
            main.native.orderFront(null)
            main.draw()
            main.owner.focus(field)
            main.awaitEditor(field)
            assertTrue(desk.detach("file"))
            val child = app.windows.filterIsInstance<NSWindow>()
                .single { it.title.startsWith(options.title + " · ") }.delegate as MacWindow
            child.awaitEditor(field)
            assertNull(main.editor)
            assertSame(child.owner, current)
            assertTrue(child.owner.dark)
            child.editor!!.insertText("文稿", NSMakeRange(0u, 5u))
            assertEquals("文稿", field.text)
            assertTrue(desk.dock("file", Dock.left(240.0)))
            main.awaitEditor(field)
            assertSame(main.owner, current)
            assertEquals("文稿", field.text)
            assertFalse(desk.isDetached("file"))
        } finally {
            ui?.clear()
            main.native.close()
        }
    }
}
