@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import kotlin.test.*

class MacToolWindowTest {
    private fun panel(): NSPanel {
        NSApplication.sharedApplication
        return NSPanel(NSMakeRect(120.0, 180.0, 240.0, 120.0), NSWindowStyleMaskBorderless or
            NSWindowStyleMaskNonactivatingPanel, NSBackingStoreBuffered, false).apply {
            releasedWhenClosed = false
            level = NSFloatingWindowLevel
            animationBehavior = NSWindowAnimationBehaviorNone
        }
    }

    @Test fun panelRestoresItsOwnIgnoreBitWithoutChangingOpacityOrOrdering() {
        val first = panel()
        val second = panel()
        try {
            first.ignoresMouseEvents = true
            second.ignoresMouseEvents = false
            second.alphaValue = 0.72
            assertNotNull(macToolWindow(first)).use { a ->
                assertNotNull(macToolWindow(second)).use { b ->
                    assertEquals(true, a.mousePassthrough)
                    assertEquals(false, b.mousePassthrough)
                    assertTrue(a.setMousePassthrough(false))
                    assertFalse(first.ignoresMouseEvents)
                    assertTrue(b.setMousePassthrough(true))
                    assertTrue(second.ignoresMouseEvents)
                    assertTrue(b.restoreMousePassthrough())
                    assertFalse(second.ignoresMouseEvents)
                    assertTrue(b.setMousePassthrough(true))
                    second.alphaValue = 0.45
                }
                assertFalse(first.ignoresMouseEvents)
                assertFalse(second.ignoresMouseEvents)
                assertEquals(0.45, second.alphaValue, 0.001)
                assertEquals(NSFloatingWindowLevel, second.level)
                assertFalse(second.visible)
            }
            assertTrue(first.ignoresMouseEvents)
            assertNotNull(macToolWindow(second)).use { assertEquals(false, it.mousePassthrough) }
        } finally { first.close(); second.close() }
    }

    @Test fun aNativeCloseRestoresInputBeforeTheSamePanelCanBeRebound() {
        val native = panel()
        val old = assertNotNull(macToolWindow(native))
        try {
            assertTrue(old.setMousePassthrough(true))
            native.close()
            assertFalse(old.live)
            assertFalse(native.ignoresMouseEvents)
            assertNotNull(macToolWindow(native)).use { next ->
                assertTrue(next.setMousePassthrough(true))
                old.close()
                assertTrue(native.ignoresMouseEvents)
            }
            assertFalse(native.ignoresMouseEvents)
        } finally { old.close(); native.close() }
    }

    @Test fun nativePanelRetainsOwnershipAndUsesTopLeftScreenPoints() {
        val native = panel()
        try {
            val tool = assertNotNull(macToolWindow(native))
            assertNull(macToolWindow(native))
            val start = assertNotNull(tool.bounds)
            assertEquals(native.frame.useContents { Rect(origin.x, -origin.y - size.height, size.width, size.height) }, start)
            assertEquals(ResizeMode.HOST, tool.beginResize(ResizeEdge.TOP_LEFT, Pt(1.0, 1.0)))
            assertTrue(tool.resizeTo(Pt(-39.0, -19.0)))
            assertEquals(start.copy(x = start.x - 40, y = start.y - 20, w = start.w + 40, h = start.h + 20), tool.bounds)
            assertTrue(tool.endResize(cancel = true))
            assertEquals(start, tool.bounds)
            tool.close()
            assertFalse(tool.live)
            assertEquals(NSFloatingWindowLevel, native.level)
            assertFalse(native.visible)
            val again = assertNotNull(macToolWindow(native))
            assertEquals(start, again.bounds)
            native.close()
            assertFalse(again.live)
            assertNull(again.bounds)
            again.close()
        } finally { native.close() }
    }
}
