@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.windows.*
import kotlin.test.*

class WinLayoutInputTest {
    @Test fun firstPlacementRevealsShortTextAndTheEndOfLongTextWithoutResettingLaterSelections() {
        val settings = WindowOptions("org.example.caret.${GetCurrentProcessId()}", "Caret", colors = { palette })
        var field = TextField("short", "Name", "CancelCheck")
        var all = false
        var covered = false
        var x = 12.0
        withSystemWindow(settings, { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    scene.behind(if (covered) listOf(bounds) else emptyList()) {
                        win.field(scene, field, Rect(x, 22.0, 230.0, 32.0),
                            FieldStyle(false, palette.surface, palette.text, selectAll = all))
                    }
                }
            }
        }) { win, _ ->
            val hwnd = assertNotNull(FindWindowW(settings.id, settings.title))
            fun draw() { SendMessageW(hwnd, WM_PAINT.toUInt(), 0uL, 0) }
            for (long in listOf(false, true)) for (select in listOf(false, true)) {
                val text = if (long) "wide text ".repeat(20) + "tail" else "CancelCheck"
                field = TextField("value", "Name", text)
                all = select
                draw()
                win.focus(field)
                val input = assertNotNull(FindWindowExW(hwnd, null, "EDIT", null))
                fun selection() = SendMessageW(input, EM_GETSEL.toUInt(), 0uL, 0)
                fun position(i: Int) = SendMessageW(input, EM_POSFROMCHAR.toUInt(), i.toULong(), 0).toShort().toInt()
                val width = memScoped {
                    val rect = alloc<RECT>()
                    assertTrue(GetClientRect(input, rect.ptr) != 0)
                    rect.right
                }
                val end = text.length.toLong()
                assertEquals(text.length, GetWindowTextLengthW(input))
                assertEquals((end shl 16) or (if (select) 0L else end), selection())
                val first = position(0)
                val last = position(text.lastIndex)
                val note = "long=$long selectAll=$select first=$first last=$last width=$width"
                if (!long) assertTrue(first in 0 until width, note)
                assertTrue(last in 0 until width, note)
                SendMessageW(input, EM_SETSEL.toUInt(), 2uL, 5)
                SendMessageW(input, EM_SCROLLCARET.toUInt(), 0uL, 0)
                val before = position(2)
                x += 10
                draw()
                covered = true
                draw()
                win.surface.reposition()
                covered = false
                draw()
                assertEquals(input, FindWindowExW(hwnd, null, "EDIT", null))
                assertEquals((5L shl 16) or 2, selection())
                assertEquals(before, position(2), note)
                win.finishText()
                assertEquals(text, field.text)
            }
        }
    }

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
