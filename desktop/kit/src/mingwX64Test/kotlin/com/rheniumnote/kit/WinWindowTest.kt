@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Rect
import com.rheniumnote.kit.system.kit_run
import platform.windows.*
import kotlin.test.*

class WinWindowTest {
    @Test fun windowDeliversReleasesAndFocusLossThroughTheNativeLoop() {
        val calls = mutableListOf<String>()
        val id = "org.example.keys.${GetCurrentProcessId()}"
        val settings = WindowOptions(id, "Key events", colors = { palette })
        withSystemWindow(settings, {
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {}
                override fun key(event: Key): Boolean { calls += event.name; return true }
                override fun keyUp(event: Key) { calls += "up ${event.name}" }
                override fun blur() { calls += "blur" }
            }
        }) { window, handle ->
            val hwnd = assertNotNull(FindWindowW(id, settings.title))
            MainLoop.post {
                calls.clear()
                for (key in listOf(VK_SPACE, 'A'.code)) {
                    PostMessageW(hwnd, WM_KEYDOWN.toUInt(), key.toULong(), 0)
                    PostMessageW(hwnd, WM_KEYUP.toUInt(), key.toULong(), 0)
                }
                PostMessageW(hwnd, WM_CANCELMODE.toUInt(), 0uL, 0)
                PostMessageW(hwnd, WM_ACTIVATE.toUInt(), WA_INACTIVE.toULong(), 0)
                window.requestClose()
            }
            kit_run(handle)
        }
        assertEquals(listOf("space", "up space", "a", "up a", "blur"), calls)
    }

    @Test fun nativeEditCompositionAndVetoSurviveARepaintAndASecondWindow() {
        val id = "org.example.kit.${GetCurrentProcessId()}"
        val settings = WindowOptions(id, "Kit window test", colors = { palette })
        repeat(2) {
            var closed = 0
            var frames = 0
            val values = mutableListOf<String>()
            val field = TextField("note", "Note", multiline = true) { values += it }
            val box = Rect(10.0, 50.0, 330.0, 96.0)
            var accept = false
            withSystemWindow(settings, { win ->
                object : WindowContent {
                    override fun paint(scene: Scene, bounds: Rect) {
                        frames++
                        scene.fill(bounds, scene.colors.paper)
                        win.field(scene, field, box)
                    }
                    override fun mayClose(reason: CloseReason) = accept
                    override fun closed() { closed++ }
                }
            }) { win, handle ->
                val hwnd = assertNotNull(FindWindowW(id, settings.title))
                fun draw() { SendMessageW(hwnd, WM_PAINT.toUInt(), 0uL, 0L) }
                fun editor() = FindWindowExW(hwnd, null, "EDIT", null)
                draw()
                assertTrue(frames > 0)
                win.press(box.center)
                win.release(box.center)
                val input = assertNotNull(editor())
                draw()
                assertEquals(input, editor())
                SendMessageW(input, WM_IME_STARTCOMPOSITION.toUInt(), 0uL, 0L)
                SetWindowTextW(input, "pin")
                assertTrue(values.isEmpty())
                SetWindowTextW(input, "拼\r\n第二行")
                SendMessageW(input, WM_IME_ENDCOMPOSITION.toUInt(), 0uL, 0L)
                assertEquals(listOf("拼\n第二行"), values)
                SendMessageW(hwnd, WM_CLOSE.toUInt(), 0uL, 0L)
                assertNull(editor())
                assertTrue(IsWindow(hwnd) != 0)
                assertEquals(0, closed)
                draw()
                win.focus(field)
                SetWindowTextW(assertNotNull(editor()), "继续编辑")
                accept = true
                win.requestClose()
                kit_run(handle)
                assertEquals(0, IsWindow(hwnd))
            }
            assertEquals(1, closed)
            assertEquals("继续编辑", field.text)
            assertNull(FindWindowW(id, settings.title))
        }
    }
}
