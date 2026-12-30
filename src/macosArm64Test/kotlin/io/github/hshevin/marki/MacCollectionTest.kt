@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
@file:Suppress("DEPRECATION")

package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import kotlin.test.*
import platform.AppKit.*
import platform.Foundation.*

class MacCollectionTest {
    @Test fun unshownViewUsesFreshActionsAndTheSameAccessibilityFocusAsTheRenderedPixels() {
        NSApplication.sharedApplication.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        val page = KeyboardProbe()
        val host = MacWindow(DesignSystem().options("org.example.collection", "Collection"), page::content)
        fun send(code: Int, label: String) {
            host.surface.keyDown(assertNotNull(NSEvent.keyEventWithType(NSEventTypeKeyDown, NSMakePoint(0.0, 0.0),
                0uL, NSProcessInfo.processInfo.systemUptime, host.native.windowNumber, null, label, label, false, code.toUShort())))
        }
        fun draw(index: Int? = null) {
            val data = offscreen(600, 320, 2.0) { host.owner.paint(it, Rect(0.0, 0.0, 300.0, 160.0), 2.0, false) }
                .use { it.copyRgba() }
            if (index == null) return
            val surface = host.owner.surface
            page.checkFocus(surface, index)
            val item = assertIs<NSAccessibilityElement>(host.surface.accessibilityFocusedUIElement())
            assertEquals("Row $index", item.accessibilityLabel())
            assertTrue(item.isAccessibilityFocused())
            val at = surface.targets.single { it.id == "i$index" }.at.center
            assertEquals(233, data[4 * ((at.y * 2).toInt() * 600 + (at.x * 2).toInt())].toInt() and 255)
        }
        try {
            host.surface.accessibilityChildren()
            draw()
            send(97, "\uF709")
            send(124, "\uF703")
            draw(1)
            send(115, "\uF729")
            repeat(3) { send(124, "\uF703") }
            send(36, "\r")
            repeat(2) { send(121, "\uF72D") }
            send(49, " ")
            draw(11)
            assertEquals(listOf(3, 11), page.opened)
        } finally { host.native.close() }
    }
}
