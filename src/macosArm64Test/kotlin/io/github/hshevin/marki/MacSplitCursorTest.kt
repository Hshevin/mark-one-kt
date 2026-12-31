@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import kotlin.test.*

class MacSplitCursorTest {
    @Test fun nativeTrackingAndDragResolveBothSystemCursorsWithoutActivatingTheApp() {
        NSApplication.sharedApplication
        val columns = CursorDivider("width")
        val rows = CursorDivider("height", Axis.VERTICAL)
        val host = MacWindow(options) { window ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    columns.draw(scene, bounds, 90.0) { window.invalidate() }
                    rows.draw(scene, bounds, 120.0)
                }
            }
        }
        val native = host.native
        val view = host.surface
        val surface = host.owner.surface
        val cursors = mutableListOf<NSCursor?>()
        val sink = assertNotNull(surface.cursor.changed)
        surface.cursor.changed = { axis -> cursors.add(axis?.macResizeCursor()); sink(axis) }
        fun paint() = host.owner.paint(TestCanvas(), Rect(0.0, 0.0, 400.0, 300.0), 2.0, false)
        fun mouse(type: NSEventType, x: Double, y: Double) = checkNotNull(
            NSEvent.mouseEventWithType(type, view.convertPoint(NSMakePoint(x, y), toView = null), 0u,
                NSProcessInfo.processInfo.systemUptime, native.windowNumber, null, 0, 1, 1f))
        try {
            assertFalse(native.isKeyWindow())
            assertTrue(view.trackingAreas.filterIsInstance<NSTrackingArea>().any { it.options and NSTrackingCursorUpdate != 0uL })
            paint()
            view.cursorUpdate(mouse(NSEventTypeMouseMoved, 90.0, 50.0))
            assertEquals(NSCursor.resizeLeftRightCursor, cursors.last())
            view.mouseDown(mouse(NSEventTypeLeftMouseDown, 90.0, 50.0))
            view.mouseDragged(mouse(NSEventTypeLeftMouseDragged, 250.0, 120.0))
            paint()
            assertEquals(1, cursors.size)
            view.mouseUp(mouse(NSEventTypeLeftMouseUp, 250.0, 120.0))
            paint()
            assertEquals(NSCursor.resizeUpDownCursor, cursors.last())
            view.mouseMoved(mouse(NSEventTypeMouseMoved, 270.0, 135.0))
            assertNull(cursors.last())
            assertFalse(native.isKeyWindow())
        } finally { native.close() }
    }
}
