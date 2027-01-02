@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.marki_run
import io.github.hshevin.marki.design.*
import kotlinx.cinterop.*
import platform.windows.*
import kotlin.test.*

class WinWindowTest {
    @Test fun hiddenOwnerRestoresOnlyVisiblePalettesAndReceivesSessionEndAndQuit() {
        val id = "org.example.background.${GetCurrentProcessId()}"
        val settings = WindowOptions(id, "Owner").startHidden()
        val reasons = mutableListOf<CloseReason>()
        val paints = mutableListOf<Int>()
        var version = 0
        withSystemWindow(settings, { window ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) { paints += version }
                override fun mayClose(reason: CloseReason): Boolean {
                    reasons += reason
                    if (reason != CloseReason.WINDOW) return true
                    assertTrue(window.hide())
                    return false
                }
            }
        }) { window, _ ->
            val hwnd = assertNotNull(FindWindowW(id, settings.title))
            assertEquals(0, IsWindowVisible(hwnd))
            val desktop = assertNotNull(window.desktop)
            val child = assertNotNull(desktop.openChild(WindowOptions(id, "Child"), Rect(20.0, 20.0, 400.0, 320.0)) {
                object : WindowContent { override fun paint(scene: Scene, bounds: Rect) {} }
            })
            val palette = assertNotNull(FindWindowW(id, "Child"))
            assertEquals(0, IsWindowVisible(palette))
            window.show()
            assertNotEquals(0, IsWindowVisible(palette))
            SendMessageW(hwnd, WM_CLOSE.toUInt(), 0uL, 0)
            assertEquals(0, IsWindowVisible(hwnd))
            assertEquals(0, IsWindowVisible(palette))
            assertNotEquals(0L, SendMessageW(hwnd, WM_QUERYENDSESSION.toUInt(), 0uL, 0))
            SendMessageW(hwnd, WM_ENDSESSION.toUInt(), 0uL, 0)
            paints.clear()
            version++
            window.show()
            assertEquals(1, paints.first())
            assertNotEquals(0, IsWindowVisible(palette))
            assertTrue(child.hide())
            assertTrue(window.hide())
            window.show()
            assertEquals(0, IsWindowVisible(palette))
            assertTrue(window.hide())
            window.requestClose(CloseReason.QUIT)
            memScoped {
                val message = alloc<MSG>()
                assertNotEquals(0, PeekMessageW(message.ptr, hwnd, WM_CLOSE.toUInt(), WM_CLOSE.toUInt(), PM_REMOVE.toUInt()))
                DispatchMessageW(message.ptr)
            }
            assertEquals(0, IsWindow(hwnd))
        }
        assertEquals(listOf(CloseReason.WINDOW, CloseReason.SESSION_END, CloseReason.QUIT), reasons)
    }

    @Test fun droppedFilesAreOptInUnicodeAndIndependentOfTheShellBuffer() {
        val settings = WindowOptions("org.example.files.${GetCurrentProcessId()}", "Files", colors = { palette })
        val calls = mutableListOf<List<String>>()
        fun hwnd() = assertNotNull(FindWindowW(settings.id, settings.title))
        withSystemWindow(settings, { object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) {}
        } }) { _, _ ->
            assertEquals(0, GetWindowLongW(hwnd(), GWL_EXSTYLE) and WS_EX_ACCEPTFILES)
        }
        withSystemWindow(settings, { object : FileWindowContent {
            override fun paint(scene: Scene, bounds: Rect) {}
            override fun openFiles(paths: List<String>) = calls.add(paths)
        } }) { _, _ ->
            val target = hwnd()
            assertNotEquals(0, GetWindowLongW(target, GWL_EXSTYLE) and WS_EX_ACCEPTFILES)
            fun drop(paths: List<String>) {
                val text = paths.joinToString("\u0000", postfix = "\u0000\u0000")
                val size = sizeOf<DROPFILES>() + 2L * text.length
                val handle = assertNotNull(GlobalAlloc((GMEM_MOVEABLE or GMEM_ZEROINIT).toUInt(), size.toULong()))
                val data = assertNotNull(GlobalLock(handle))
                val header = data.reinterpret<DROPFILES>().pointed
                header.pFiles = sizeOf<DROPFILES>().toUInt()
                header.fWide = 1
                val names = checkNotNull(data.reinterpret<ByteVar>() + sizeOf<DROPFILES>()).reinterpret<UShortVar>()
                for (i in text.indices) names[i] = text[i].code.toUShort()
                GlobalUnlock(handle)
                // The receiver takes ownership and calls DragFinish even when every path is rejected.
                SendMessageW(target, WM_DROPFILES.toUInt(), handle.toLong().toULong(), 0L)
            }
            val first = "C:\\folder\\带 空格#1.txt"
            val second = "C:\\folder\\" + "long".repeat(80) + "🌊.txt"
            val remote = listOf("https://example.org/file", "relative", "C:drive-relative", "\\\\host\\share\\file",
                "\\\\?\\UNC\\host\\share\\file", "\\\\.\\device")
            drop(remote)
            assertTrue(calls.isEmpty())
            drop(listOf(first) + remote + second)
            drop(listOf(first))
            assertEquals(listOf(listOf(first, second), listOf(first)), calls)
        }
    }

    @Test fun textMetricsSurvivePrePaintHitTesting() {
        val settings = WindowOptions("org.example.metrics.${GetCurrentProcessId()}", "Measure", colors = { palette })
        val probe = TextProbe()
        withSystemWindow(settings, { probe }) { window, _ ->
            val hwnd = assertNotNull(FindWindowW(settings.id, settings.title))
            SendMessageW(hwnd, WM_PAINT.toUInt(), 0uL, 0)
            probe.check(window)
        }
    }

    @Test fun nativePointerKeepsModifiersButtonOwnershipCaptureAndWheelDirection() {
        val calls = mutableListOf<Any>()
        var scale = 0.0
        val settings = WindowOptions("org.example.pointer.${GetCurrentProcessId()}", "Pointer", colors = { palette })
        withSystemWindow(settings, {
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) { scale = scene.density }
                override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) {
                    calls.add(listOf(at, clicks, shift, middle))
                }
                override fun drag(at: Pt) { calls.add(at) }
                override fun release(at: Pt) { calls.add("released") }
                override fun cancel() { calls.add("cancelled") }
                override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) { calls.add(listOf(at, dx, dy, zoom)) }
            }
        }) { window, _ ->
            val hwnd = assertNotNull(FindWindowW(settings.id, settings.title))
            assertNotEquals(0, GetClassLongW(hwnd, GCL_STYLE).toInt() and CS_DBLCLKS)
            SendMessageW(hwnd, WM_PAINT.toUInt(), 0uL, 0)
            assertTrue(scale > 0.0)
            val point = Pt(48.0 / scale, 72.0 / scale)
            fun pack(x: Int, y: Int) = (y.toLong() shl 16) or (x.toLong() and 0xffff)
            fun send(kind: Int, flags: Int = 0) = SendMessageW(hwnd, kind.toUInt(), flags.toULong(), pack(48, 72))
            send(WM_LBUTTONDBLCLK, MK_SHIFT)
            send(WM_LBUTTONUP)
            send(WM_MBUTTONDOWN)
            send(WM_LBUTTONUP)
            assertEquals(hwnd, GetCapture())
            assertTrue(window.surface.pressed)
            send(WM_MOUSEMOVE)
            send(WM_MBUTTONUP)
            assertNotEquals(hwnd, GetCapture())
            assertEquals(listOf(listOf(point, 2, true, false), "released",
                listOf(point, 1, false, true), point, "released"), calls)

            fun interrupted(cancel: () -> Unit) {
                calls.clear()
                send(WM_LBUTTONDOWN)
                cancel()
                assertNotEquals(hwnd, GetCapture())
                assertFalse(window.surface.pressed)
                send(WM_LBUTTONUP)
                assertEquals(listOf(listOf(point, 1, false, false), "cancelled"), calls)
            }
            interrupted { ReleaseCapture() }
            interrupted { send(WM_CANCELMODE) }
            interrupted { send(WM_ACTIVATE, WA_INACTIVE) }
            interrupted { send(WM_SIZE, SIZE_MINIMIZED) }

            calls.clear()
            val screen = memScoped {
                val p = alloc<POINT> { x = 48; y = 72 }
                assertNotEquals(0, ClientToScreen(hwnd, p.ptr))
                pack(p.x, p.y)
            }
            fun wheel(flags: Int, by: Int, message: Int = WM_MOUSEWHEEL) {
                val w = (by.toUShort().toULong() shl 16) or flags.toULong()
                SendMessageW(hwnd, message.toUInt(), w, screen)
            }
            wheel(0, -120)
            wheel(MK_SHIFT, 120)
            wheel(MK_CONTROL or MK_SHIFT, 60)
            wheel(MK_CONTROL, 120, WM_MOUSEHWHEEL)
            assertEquals(listOf<Any>(listOf(point, 0.0, 36.0, false), listOf(point, -36.0, 0.0, false),
                listOf(point, 0.0, -18.0, true), listOf(point, 36.0, 0.0, false)), calls)
        }
    }

    @Test fun nativeContextMenuConvertsTheScreenPointAndExcludesOtherSources() {
        val menus = mutableListOf<Pair<Pt, String?>>()
        var scale = 0.0
        val settings = WindowOptions("org.example.context.${GetCurrentProcessId()}", "Context", colors = { palette })
        withSystemWindow(settings, {
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    scale = scene.density
                    scene.item("action", Rect(0.0, 0.0, 160.0, 110.0), "Action", role = Role.BUTTON) { fail("activated") }
                }
                override fun context(at: Pt, hit: Hit?): Boolean { menus += at to hit?.id; return true }
            }
        }) { window, _ ->
            val hwnd = assertNotNull(FindWindowW(settings.id, settings.title))
            SendMessageW(hwnd, WM_PAINT.toUInt(), 0uL, 0)
            assertTrue(scale > 0)
            fun screen(x: Int, y: Int) = memScoped {
                val p = alloc<POINT> { this.x = x; this.y = y }
                assertNotEquals(0, ClientToScreen(hwnd, p.ptr))
                (p.y.toLong() shl 16) or (p.x.toLong() and 0xffff)
            }
            fun request(point: Long, source: ULong = hwnd.toLong().toULong()) =
                SendMessageW(hwnd, WM_CONTEXTMENU.toUInt(), source, point)
            request(-1L)
            request(screen(-5, 12))
            request(screen(48, 72), 0uL)
            assertTrue(menus.isEmpty())
            request(screen(48, 72))
            val client = (72L shl 16) or 48L
            SendMessageW(hwnd, WM_RBUTTONDOWN.toUInt(), MK_RBUTTON.toULong(), client)
            SendMessageW(hwnd, WM_RBUTTONUP.toUInt(), 0uL, client)
            val expected = Pt(48.0 / scale, 72.0 / scale) to "action"
            assertEquals(listOf<Pair<Pt, String?>>(expected, expected), menus)
            assertFalse(window.surface.pressed)
            assertNotEquals(hwnd, GetCapture())
        }
    }

    @Test fun openingSelectsOnceAndUsesFieldColorsOnEachPlacement() {
        val settings = WindowOptions("org.example.colors.${GetCurrentProcessId()}", "Colors", colors = { palette })
        val field = TextField("title", "Title", "Alpha")
        var style = FieldStyle(false, Rgba(18, 52, 86), Rgba(101, 42, 13), selectAll = true)
        withSystemWindow(settings, { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    win.field(scene, field, Rect(24.0, 10.0, 220.0, 36.0), style)
                }
            }
        }) { win, _ ->
            val hwnd = assertNotNull(FindWindowW(settings.id, settings.title))
            fun draw() { SendMessageW(hwnd, WM_PAINT.toUInt(), 0uL, 0) }
            draw()
            win.focus(field)
            val input = assertNotNull(FindWindowExW(hwnd, null, "EDIT", null))
            fun colors(background: UInt, foreground: UInt) {
                val dc = assertNotNull(GetDC(input))
                try {
                    SendMessageW(hwnd, WM_CTLCOLOREDIT.toUInt(), dc.toLong().toULong(), input.toLong())
                    assertEquals(background, GetBkColor(dc))
                    assertEquals(foreground, GetTextColor(dc))
                } finally { ReleaseDC(input, dc) }
            }
            assertEquals(5L shl 16, SendMessageW(input, EM_GETSEL.toUInt(), 0uL, 0))
            colors(0x563412u, 0x0d2a65u)
            SendMessageW(input, EM_SETSEL.toUInt(), 1uL, 3)
            style = style.copy(background = style.foreground, foreground = style.background)
            draw()
            colors(0x0d2a65u, 0x563412u)
            assertEquals((3L shl 16) or 1, SendMessageW(input, EM_GETSEL.toUInt(), 0uL, 0))
            win.focus(field, selectAll = true)
            assertEquals(input, FindWindowExW(hwnd, null, "EDIT", null))
            assertEquals(5L shl 16, SendMessageW(input, EM_GETSEL.toUInt(), 0uL, 0))
        }
    }

    @Test fun nativeEditForwardsHandledCommandsWithoutRecreatingTheChildWindow() {
        val settings = WindowOptions("org.example.find.${GetCurrentProcessId()}", "Find", colors = { palette })
        val query = TextField("query", "Find", "mark", onSubmit = { fail("submitted") })
        val calls = mutableListOf<String>()
        withSystemWindow(settings, { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) = win.field(scene, query, Rect(22.0, 12.0, 180.0, 28.0))
                override fun fieldKey(field: TextField, event: Key): Boolean {
                    calls += "${field.id} ${event.name}"
                    return true
                }
            }
        }) { window, handle ->
            val hwnd = assertNotNull(FindWindowW(settings.id, settings.title))
            MainLoop.post {
                window.focus(query, selectAll = true)
                val edit = assertNotNull(FindWindowExW(hwnd, null, "EDIT", null))
                for (key in listOf(VK_RETURN, VK_ESCAPE, VK_RETURN))
                    PostMessageW(edit, WM_KEYDOWN.toUInt(), key.toULong(), 0)
                window.requestClose()
            }
            marki_run(handle)
        }
        assertEquals(listOf("query enter", "query escape", "query enter"), calls)
    }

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
            marki_run(handle)
        }
        assertEquals(listOf("space", "up space", "a", "up a", "blur"), calls)
    }

    @Test fun textAreaCreatesWrappingReadOnlyNativeEdit() {
        val design = DesignSystem()
        val settings = design.options("org.example.area.${GetCurrentProcessId()}", "Area", 360, 240)
        val field = TextField("message", "Message", "first\nsecond", multiline = true, readOnly = true)
        withSystemWindow(settings, { win -> design.content(win) { textArea(field) } }) { win, _ ->
            val hwnd = assertNotNull(FindWindowW(settings.id, settings.title))
            SendMessageW(hwnd, WM_PAINT.toUInt(), 0uL, 0L)
            win.focus(field)
            val input = assertNotNull(FindWindowExW(hwnd, null, "EDIT", null))
            val style = GetWindowLongW(input, GWL_STYLE)
            assertTrue(style and ES_MULTILINE != 0)
            assertTrue(style and ES_READONLY != 0)
            assertEquals(0, style and ES_AUTOHSCROLL)
            assertEquals(2L, SendMessageW(input, EM_GETLINECOUNT.toUInt(), 0uL, 0L))
            win.finishText()
            assertNull(FindWindowExW(hwnd, null, "EDIT", null))
        }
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
                        scene.fill(bounds, scene.colors.surface)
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
                win.surface.press(box.center)
                win.surface.release(box.center)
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
                marki_run(handle)
                assertEquals(0, IsWindow(hwnd))
            }
            assertEquals(1, closed)
            assertEquals("继续编辑", field.text)
            assertNull(FindWindowW(id, settings.title))
        }
    }

    @Test fun systemAutomationClientInvokesFromAnotherThreadAndLosesTheClosedWindow() {
        val options = WindowOptions("org.example.automation.${GetCurrentProcessId()}", "Automation", colors = { palette })
        var presses = 0
        withSystemWindow(options, {
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    scene.item("add", Rect(20.0, 20.0, 120.0, 36.0), "Add note", role = Role.BUTTON) {
                        check(MainLoop.isMainThread)
                        presses++
                    }
                }
            }
        }) { _, _ ->
            val hwnd = assertNotNull(FindWindowW(options.id, options.title))
            ShowWindow(hwnd, SW_SHOWNOACTIVATE)
            UpdateWindow(hwnd)
            automation(hwnd) {
                val pattern = invokePattern(find("Add note"))
                assertEquals(0, invoke(pattern))
                onWindow {
                    assertEquals(1, presses)
                    SendMessageW(hwnd, WM_CLOSE.toUInt(), 0uL, 0L)
                    assertEquals(0, IsWindow(hwnd))
                }
                assertTrue(invoke(pattern) < 0)
            }
            assertEquals(1, presses)
        }
    }
}
