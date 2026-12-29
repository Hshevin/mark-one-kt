@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.windows.*
import kotlin.test.*

class WinToolWindowTest {
    private fun panel(ex: Int = WS_EX_TOOLWINDOW or WS_EX_NOACTIVATE or WS_EX_LAYERED): HWND =
        assertNotNull(CreateWindowExW(ex.toUInt(), "STATIC", "MarkI tool", WS_POPUP.toUInt(),
            110, 210, 300, 150, null, null, GetModuleHandleW(null), null))

    @Test fun nativePixelsAreNotScaledAgainAndRebindingCannotResurrectAHandle() {
        val native = panel()
        try {
            val tool = assertNotNull(winToolWindow(native))
            assertNull(winToolWindow(native))
            val start = Rect(110.0, 210.0, 300.0, 150.0)
            assertEquals(start, tool.bounds)
            val sx = GetWindowLongW(native, GWL_EXSTYLE)
            assertEquals(ResizeMode.HOST, tool.beginResize(ResizeEdge.TOP_LEFT, Pt(2.0, 2.0)))
            assertTrue(tool.resizeBy(Pt(-49.75, -24.75)))
            assertEquals(Rect(60.0, 185.0, 350.0, 175.0), tool.bounds)
            assertFalse(tool.resizeBy(Pt(-1e14, 0.0)))
            assertEquals(Pt(350.0, 175.0), tool.size)
            assertTrue(tool.endResize(cancel = true))
            assertEquals(start, tool.bounds)
            assertEquals(0, IsWindowVisible(native))
            assertEquals(sx, GetWindowLongW(native, GWL_EXSTYLE))
            tool.close()
            assertFalse(tool.live)
            assertNotEquals(0, IsWindow(native))
            val stale = assertNotNull(winToolWindow(native))
            assertEquals(ResizeMode.HOST, stale.beginResize(ResizeEdge.RIGHT, Pt(298.0, 50.0)))
            assertNotEquals(0, DestroyWindow(native))
            assertFalse(stale.live)
            val next = panel()
            try {
                val other = assertNotNull(winToolWindow(next))
                assertFalse(stale.resizeBy(Pt(30.0, 0.0)))
                stale.close()
                assertEquals(start, other.bounds)
                other.close()
            } finally { DestroyWindow(next) }
        } finally { if (IsWindow(native) != 0) DestroyWindow(native) }
    }
}
