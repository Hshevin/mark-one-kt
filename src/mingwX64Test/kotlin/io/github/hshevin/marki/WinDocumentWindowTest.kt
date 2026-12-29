@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.windows.*
import kotlin.test.*

class WinDocumentWindowTest {
    @Test fun theApplicationKeepsItsClassMessagesAndLoop() = memScoped {
        val name = "MarkI.DocumentWindow.Probe"
        val module = GetModuleHandleW(null)
        val kind = cValue<WNDCLASSW> {
            hInstance = module
            lpszClassName = name.wcstr.ptr
            lpfnWndProc = staticCFunction { window, type, w, l ->
                if (type == WM_APP.toUInt() + 108u) 263L
                else DefWindowProcW(window, type, w, l)
            }
        }
        assertNotEquals(0.toUShort(), RegisterClassW(kind.ptr))
        try {
            val child = assertNotNull(WinDocumentWindow.create(name, "Document", 360, 240))
            try {
                val hwnd = child.handle
                assertTrue(child.live)
                assertEquals(0, IsWindowVisible(hwnd))
                assertEquals(263L, SendMessageW(hwnd, WM_APP.toUInt() + 108u, 0u, 0L))
                assertTrue(child.show(false))
                assertTrue(IsWindowVisible(hwnd) != 0)
                assertTrue(child.destroy())
                assertFalse(child.live)
                assertFalse(child.destroy())
                assertFalse(child.show(false))
                assertEquals(0, IsWindow(hwnd))
                val next = assertNotNull(WinDocumentWindow.create(name, "Other", 160, 120, WS_POPUP.toUInt()))
                assertNotEquals(0, DestroyWindow(next.handle))
                assertFalse(next.live)
                assertFalse(next.destroy())
            } finally { child.destroy() }
            assertNull(WinDocumentWindow.create("MarkI.Window.Missing", "No class", 300, 200))
        } finally { assertNotEquals(0, UnregisterClassW(name, module)) }
    }
}
