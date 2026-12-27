@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.windows.*
import kotlin.test.*

class WinLayoutInputTest {
    @Test fun movingAHiddenNativeEditorDoesNotShowItOrResetTheSelection() {
        val settings = WindowOptions("org.example.mask.${GetCurrentProcessId()}", "Mask", colors = { palette })
        val field = TextField("name", "Name", "Alpha")
        var covered = false
        withSystemWindow(settings, { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    scene.behind(if (covered) listOf(bounds) else emptyList()) {
                        win.field(scene, field, Rect(24.0, 10.0, 220.0, 36.0))
                    }
                }
            }
        }) { win, _ ->
            val hwnd = assertNotNull(FindWindowW(settings.id, settings.title))
            fun draw() { SendMessageW(hwnd, WM_PAINT.toUInt(), 0uL, 0) }
            draw()
            win.focus(field)
            val input = assertNotNull(FindWindowExW(hwnd, null, "EDIT", null))
            fun shown() = GetWindowLongW(input, GWL_STYLE) and WS_VISIBLE != 0
            SendMessageW(input, EM_SETSEL.toUInt(), 1uL, 3)
            assertTrue(shown())
            covered = true
            draw()
            win.surface.reposition()
            assertFalse(shown())
            covered = false
            draw()
            assertTrue(shown())
            assertEquals(input, FindWindowExW(hwnd, null, "EDIT", null))
            assertEquals((3L shl 16) or 1, SendMessageW(input, EM_GETSEL.toUInt(), 0uL, 0))
        }
    }
}
