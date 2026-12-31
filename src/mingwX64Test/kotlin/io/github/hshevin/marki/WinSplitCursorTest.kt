@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.posix.getenv
import platform.windows.*
import kotlin.test.*

class WinSplitCursorTest {
    /** The real pointer is positioned only on an explicitly isolated desktop. */
    @Test fun aClientQueryCaptureAndRepaintUseOnlyTheActiveWindowsCursor() {
        if (getenv("MARKI_ISOLATED_POINTER")?.toKString() != "1") return
        val settings = WindowOptions("org.example.split.${GetCurrentProcessId()}", "Split cursor", colors = { palette })
        var locked = false
        var scale = 1.0
        var width = 90.0
        val columns = CursorDivider("columns")
        val rows = CursorDivider("rows", Axis.VERTICAL)
        withSystemWindow(settings, { window ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    scale = scene.density
                    columns.draw(scene, bounds, width, 60.0, if (locked) 60.0 else 180.0) {
                        width = it
                        window.invalidate()
                    }
                    rows.draw(scene, bounds, 120.0)
                }
            }
        }) { window, _ ->
            val hwnd = assertNotNull(FindWindowW(settings.id, settings.title))
            ShowWindow(hwnd, SW_SHOWNOACTIVATE)
            fun send(msg: Int, w: ULong = 0u, l: Long = 0L) = SendMessageW(hwnd, msg.toUInt(), w, l)
            fun draw() { window.invalidate(); send(WM_PAINT) }
            fun point(x: Int, y: Int) = memScoped {
                val p = alloc<POINT> { this.x = (x * scale).toInt(); this.y = (y * scale).toInt() }
                val packed = (p.y.toLong() shl 16) or (p.x.toLong() and 0xffff)
                assertNotEquals(0, ClientToScreen(hwnd, p.ptr))
                assertNotEquals(0, SetCursorPos(p.x, p.y))
                packed
            }
            val arrow = assertNotNull(LoadCursorW(null, IDC_ARROW))
            val ew = assertNotNull(LoadCursorW(null, IDC_SIZEWE))
            val ns = assertNotNull(LoadCursorW(null, IDC_SIZENS))
            val saved = GetCursor()
            try {
                draw()
                val start = point(90, 40)
                SetCursor(arrow)
                send(WM_SETCURSOR, hwnd.toLong().toULong(), HTCLIENT.toLong())
                assertEquals(ew, GetCursor())
                send(WM_LBUTTONDOWN, 0u, start)
                assertEquals(hwnd, GetCapture())
                send(WM_MOUSELEAVE)
                assertEquals(ew, GetCursor())
                assertEquals(90.0, width, 1e-8)
                val end = point(210, 120)
                send(WM_MOUSEMOVE, MK_LBUTTON.toULong(), end)
                assertEquals(180.0, width, 1e-8)
                draw()
                assertEquals(ew, GetCursor())
                send(WM_CANCELMODE)
                draw()
                assertEquals(90.0, width, 1e-8)
                assertEquals(ns, GetCursor())
                send(WM_MOUSEMOVE, 0u, point(90, 40))
                assertEquals(ew, GetCursor())
                locked = true
                draw()
                assertEquals(arrow, GetCursor())
                locked = false
                draw()
                assertEquals(ew, GetCursor())
                send(WM_LBUTTONDOWN, 0u, start)
                send(WM_MOUSEMOVE, MK_LBUTTON.toULong(), point(210, 120))
                send(WM_LBUTTONUP, 0u, end)
                draw()
                assertEquals(ns, GetCursor())
                send(WM_MOUSEMOVE, 0u, point(40, 40))
                assertEquals(arrow, GetCursor())
            } finally {
                SetCursor(saved)
                ShowWindow(hwnd, SW_HIDE)
            }
        }
    }
}
