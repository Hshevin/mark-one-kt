@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.windows.*
import platform.posix.getenv
import kotlin.test.*

class WinToolWindowTest {
    private fun panel(ex: Int = WS_EX_TOOLWINDOW or WS_EX_NOACTIVATE or WS_EX_LAYERED): HWND =
        assertNotNull(CreateWindowExW(ex.toUInt(), "STATIC", "MarkI tool", WS_POPUP.toUInt(),
            110, 210, 300, 150, null, null, GetModuleHandleW(null), null))

    @Test fun unlayeredAndChildWindowsCannotBeTurnedIntoTransparentTools() {
        val native = panel(WS_EX_NOACTIVATE)
        try {
            val flags = GetWindowLongW(native, GWL_EXSTYLE)
            assertNotNull(winToolWindow(native)).use { tool ->
                assertNull(tool.mousePassthrough)
                assertFalse(tool.setMousePassthrough(true))
                assertEquals(flags, GetWindowLongW(native, GWL_EXSTYLE))
            }
            val button = assertNotNull(CreateWindowExW(0u, "BUTTON", "child", WS_CHILD.toUInt(),
                0, 0, 20, 30, native, null, GetModuleHandleW(null), null))
            assertNull(winToolWindow(button))
        } finally { DestroyWindow(native) }
    }

    @Test fun onlyTheTransparentBitIsBorrowedEvenWhenOtherWindowStateChanges() = memScoped {
        for (initial in listOf(0, WS_EX_TRANSPARENT)) {
            val native = panel(WS_EX_TOOLWINDOW or WS_EX_NOACTIVATE or WS_EX_LAYERED or WS_EX_TOPMOST or initial)
            try {
                val attrs = (LWA_ALPHA or LWA_COLORKEY).toUInt()
                assertNotEquals(0, SetLayeredWindowAttributes(native, 0x00238147u, 147u, attrs))
                fun flags() = GetWindowLongW(native, GWL_EXSTYLE)
                val entry = flags()
                assertNotNull(winToolWindow(native)).use { tool ->
                    assertEquals(initial != 0, tool.mousePassthrough)
                    assertTrue(tool.setMousePassthrough(initial == 0))
                    assertEquals(entry xor WS_EX_TRANSPARENT, flags())
                    SetWindowLongW(native, GWL_EXSTYLE, flags() or WS_EX_ACCEPTFILES)
                    assertTrue(tool.restoreMousePassthrough())
                    assertEquals(entry or WS_EX_ACCEPTFILES, flags())
                    assertTrue(tool.setMousePassthrough(initial == 0))
                }
                assertEquals(entry or WS_EX_ACCEPTFILES, flags())
                val key = alloc<UIntVar>()
                val alpha = alloc<UByteVar>()
                val modes = alloc<UIntVar>()
                assertNotEquals(0, GetLayeredWindowAttributes(native, key.ptr, alpha.ptr, modes.ptr))
                assertEquals(0x00238147u, key.value)
                assertEquals(147.toUByte(), alpha.value)
                assertEquals(attrs, modes.value)
                assertEquals(0, IsWindowVisible(native))
            } finally { DestroyWindow(native) }
        }
    }

    /** Only run this hit-test on a dedicated desktop, where the test owns both windows. */
    @Test fun physicalPointMovesToTheUnderlyingWindowAndBack() = memScoped {
        if (getenv("MARKI_ISOLATED_POINTER")?.toKString() != "1") return@memScoped
        val kind = "MarkI.ToolWindow.HitProbe"
        val instance = GetModuleHandleW(null)
        val definition = cValue<WNDCLASSW> {
            hInstance = instance
            lpszClassName = kind.wcstr.ptr
            lpfnWndProc = staticCFunction { hwnd, msg, wp, lp -> DefWindowProcW(hwnd, msg, wp, lp) }
        }
        assertNotEquals(0.toUShort(), RegisterClassW(definition.ptr))
        defer { UnregisterClassW(kind, instance) }
        fun create(ex: Int): HWND {
            val hwnd = assertNotNull(CreateWindowExW((ex or WS_EX_NOACTIVATE).toUInt(), kind, kind,
                WS_POPUP.toUInt(), 80, 90, 230, 180, null, null, instance, null))
            defer { DestroyWindow(hwnd) }
            return hwnd
        }
        val lower = create(0)
        val upper = create(WS_EX_LAYERED or WS_EX_TOPMOST)
        assertNotEquals(0, SetLayeredWindowAttributes(upper, 0u, 220u, LWA_ALPHA.toUInt()))
        ShowWindow(lower, SW_SHOWNOACTIVATE)
        ShowWindow(upper, SW_SHOWNOACTIVATE)
        val point = cValue<POINT> { x = 150; y = 150 }
        assertEquals(upper, WindowFromPoint(point))
        assertNotNull(winToolWindow(upper)).use { tool ->
            assertTrue(tool.setMousePassthrough(true))
            assertEquals(lower, WindowFromPoint(point))
            assertTrue(tool.restoreMousePassthrough())
            assertEquals(upper, WindowFromPoint(point))
            assertTrue(tool.setMousePassthrough(true))
        }
        assertEquals(upper, WindowFromPoint(point))
    }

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
