@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import kotlin.test.*
import platform.windows.*

class WinViewTest {
    private class Host(val view: WinView, val query: ((WPARAM, LPARAM) -> LRESULT?)?)

    private fun embedded(
        content: SurfaceContent, query: ((WPARAM, LPARAM) -> LRESULT?)? = null, test: (WinView, HWND) -> Unit,
    ) {
        val window = assertNotNull(CreateWindowExW(0u, "STATIC", "", WS_POPUP.toUInt(),
            0, 0, 800, 600, null, null, GetModuleHandleW(null), null))
        val view = WinView(window, content) {}
        val ref = StableRef.create(Host(view, query))
        try {
            assertNotEquals(0, SetWindowSubclass(window, staticCFunction { hwnd, msg, w, l, _, data ->
                val owner = data.toLong().toCPointer<CPointed>()!!.asStableRef<Host>().get()
                val result = if (msg.toInt() == WM_GETOBJECT && owner.query != null) owner.query(w, l)
                    else owner.view.message(msg.toInt(), w, l)
                result ?: DefSubclassProc(hwnd, msg, w, l)
            }, 1u, ref.asCPointer().toLong().toULong()))
            test(view, window)
        } finally {
            view.surface.close()
            if (IsWindow(window) != 0) DestroyWindow(window)
            ref.dispose()
        }
    }

    @Test fun splitCursorUsesLogicalClientCoordinatesAndKeepsCaptureOutsideTheRegion() =
        embedded(object : SurfaceContent {}) { view, _ ->
            val area = Rect(37.5, 16.0, 260.0, 120.0)
            val cursor = CursorDivider("width")
            val grip = Pt(92.0, 20.0)
            val at = area.topLeft + grip
            val outside = Pt(520.0, 110.0)
            fun draw(box: Rect, cover: Rect? = null) {
                view.paint(LayoutCanvas, box, 1.5, cover) {
                    view.surface.frame(1.5) { hits, hover, pressed ->
                        val scene = Scene(LayoutCanvas, palette, 1.5, hits, hover, pressed)
                        cursor.draw(scene, Rect(0.0, 0.0, box.w, box.h), grip.x)
                    }
                }
            }
            assertNull(view.resizeCursor(at))
            draw(area)
            assertNull(view.resizeCursor(grip))
            assertEquals(Axis.HORIZONTAL, view.resizeCursor(at))
            view.press(at, 1, false, false)
            view.move(outside)
            assertEquals(Axis.HORIZONTAL, view.resizeCursor(outside))
            view.release(outside, false)
            assertNull(view.resizeCursor(outside))
            draw(area, area)
            assertNull(view.resizeCursor(at))
            val moved = area.translate(45.0, 12.0)
            draw(moved)
            assertNull(view.resizeCursor(at))
            assertEquals(Axis.HORIZONTAL, view.resizeCursor(moved.topLeft + grip))
        }

    @Test fun contextUsesTheCurrentHostOriginOnceAndRespectsTheEditorAndOverlay() {
        val menus = mutableListOf<Pair<Pt, String?>>()
        embedded(object : SurfaceContent {
            override fun context(at: Pt, hit: Hit?): Boolean { menus += at to hit?.id; return true }
        }) { view, _ ->
            val area = Rect(14.0, 24.0, 300.0, 160.0)
            val item = Rect(6.0, 10.0, 70.0, 25.0)
            val field = TextField("title", "Title", "text")
            fun draw(box: Rect, cover: Rect? = null) {
                view.paint(LayoutCanvas, box, 2.0, cover) {
                    view.surface.frame(2.0) { hits, hover, pressed ->
                        val scene = Scene(LayoutCanvas, palette, 2.0, hits, hover, pressed)
                        scene.item("item", item, "Item", role = Role.BUTTON) { fail("activated") }
                        view.surface.field(scene, field, item.translate(0.0, 45.0),
                            FieldStyle(false, palette.surface, palette.text))
                    }
                }
            }
            view.surface.focus(field)
            draw(area)
            val editor = assertNotNull(view.editor)
            val point = area.topLeft + item.center
            assertTrue(view.context(point))
            assertFalse(view.context(Pt.ZERO))
            assertFalse(view.context(point + Pt(0.0, 45.0)))
            SendMessageW(editor, WM_IME_STARTCOMPOSITION.toUInt(), 0uL, 0L)
            assertFalse(view.context(point))
            SendMessageW(editor, WM_IME_ENDCOMPOSITION.toUInt(), 0uL, 0L)
            draw(area, area)
            assertFalse(view.context(point))
            val moved = area.translate(120.0, 36.0)
            draw(moved)
            assertFalse(view.context(point))
            assertTrue(view.context(moved.topLeft + item.center))
            assertFalse(view.surface.pressed)
            assertEquals(editor, view.editor)
            assertEquals(listOf<Pair<Pt, String?>>(item.center to "item", item.center to "item"), menus)
        }
    }

    @Test fun aMenuMeasuredInHostCoordinatesOnlyHidesAnOverlappingNativeEditor() =
        embedded(object : SurfaceContent {}) { view, _ ->
            val host = Rect(0.0, 0.0, 730.0, 460.0)
            val area = Rect(80.0, 60.0, 610.0, 350.0)
            val field = TextField("field", "Name", "text")
            val menu = MenuSession(listOf(MenuEntry("red", "Red", swatch = Rgba(240, 20, 15)) {}))
            fun paint(anchor: Rect?) = view.paint(LayoutCanvas, area, 1.5, anchor?.let { menu.frame(it, host) }) {
                view.surface.frame(1.5) { hits, hover, pressed ->
                    view.surface.field(Scene(LayoutCanvas, palette, 1.5, hits, hover, pressed), field,
                        Rect(12.0, 24.0, 160.0, 28.0), FieldStyle(false, palette.surface, palette.text))
                }
            }
            view.surface.focus(field)
            paint(null)
            val editor = assertNotNull(view.editor)
            fun visible() = GetWindowLongW(editor, GWL_STYLE) and WS_VISIBLE != 0
            assertTrue(visible())
            paint(Rect(440.0, 52.0, 36.0, 24.0))
            assertTrue(visible())
            paint(Rect(90.0, 52.0, 36.0, 24.0))
            assertFalse(visible())
            paint(null)
            assertTrue(visible())
            assertEquals(editor, view.editor)
        }

    @Test fun findCommandsKeepTheSameEditAndDoNotSelectDuringComposition() {
        val field = TextField("query", "Find", "文🌊A", onSubmit = { fail("submitted") })
        val commands = mutableListOf<Key>()
        embedded(object : SurfaceContent {
            override fun fieldKey(field: TextField, event: Key): Boolean { commands += event; return true }
        }) { view, _ ->
            val surface = view.surface
            surface.focus(field, selectAll = true)
            assertNull(view.editor)
            assertTrue(view.key(VK_ESCAPE, false, false, false))
            assertEquals(listOf(Key("escape")), commands)
            assertSame(field, surface.focused)
            commands.clear()
            view.paint(LayoutCanvas, Rect(18.0, 32.0, 320.0, 150.0), 1.5, null) {
                surface.frame(1.5) { hits, hover, pressed ->
                    surface.field(Scene(LayoutCanvas, palette, 1.5, hits, hover, pressed), field,
                        Rect(8.0, 10.0, 180.0, 32.0), FieldStyle(false, palette.surface, palette.text))
                }
            }
            val input = assertNotNull(view.editor)
            fun selection() = SendMessageW(input, EM_GETSEL.toUInt(), 0uL, 0)
            assertEquals(4L shl 16, selection())
            SendMessageW(input, EM_SETSEL.toUInt(), 1uL, 1)
            SendMessageW(input, WM_IME_STARTCOMPOSITION.toUInt(), 0uL, 0)
            surface.focus(field, selectAll = true)
            assertFalse(view.key(VK_RETURN, false, true, false))
            SendMessageW(input, WM_IME_ENDCOMPOSITION.toUInt(), 0uL, 0)
            assertTrue(view.key(VK_RETURN, false, false, false))
            assertTrue(view.key(VK_RETURN, false, true, false))
            assertTrue(view.key(VK_ESCAPE, false, false, false))
            assertEquals(listOf(Key("enter"), Key("enter", shift = true), Key("escape")), commands)
            assertEquals((1L shl 16) or 1L, selection())
            surface.focus(field, selectAll = true)
            assertEquals(input, view.editor)
            assertEquals(4L shl 16, selection())
        }
    }

    @Test fun editorFollowsTheRegionAndDpiWithoutLosingSelectionOrForwardingComposition() =
        embedded(object : SurfaceContent {}) { view, window ->
            val surface = view.surface
            val area = Rect(20.0, 40.0, 350.0, 210.0)
            val box = Rect(8.0, 10.0, 180.0, 32.0)
            val style = FieldStyle(false, Rgba(235, 235, 235), Rgba(8, 8, 8), selectAll = true)
            val values = mutableListOf<String>()
            val body = TextField("body", "Body", multiline = true) { values += it }
            val title = TextField("title", "Title", "Alpha", onEnd = { values += "ended" },
                onSubmit = { surface.focus(body) }) { values += it }
            fun draw(at: Rect = area, scale: Double = 1.0, cover: Rect? = null) {
                view.paint(LayoutCanvas, at, scale, cover) {
                    surface.frame(scale) { targets, hover, pressed ->
                        val scene = Scene(LayoutCanvas, palette, scale, targets, hover, pressed)
                        surface.focused?.let { surface.field(scene, it, box, style) }
                    }
                }
            }
            surface.focus(title)
            draw()
            val input = assertNotNull(view.editor)
            assertEquals(input, FindWindowExW(window, null, "EDIT", null))
            fun selection() = SendMessageW(input, EM_GETSEL.toUInt(), 0uL, 0L)
            assertEquals(5L shl 16, selection())
            SendMessageW(input, EM_SETSEL.toUInt(), 1uL, 3L)
            val moved = area.translate(0.0, -40.0)
            fun position() = memScoped {
                val rect = alloc<RECT>()
                GetWindowRect(input, rect.ptr)
                val pt = alloc<POINT> { x = rect.left; y = rect.top }
                ScreenToClient(window, pt.ptr)
                Pt(pt.x.toDouble(), pt.y.toDouble())
            }
            assertEquals(Pt(28.0, 50.0), position())
            draw(moved)
            assertEquals(Pt(28.0, 10.0), position())
            draw(moved, 2.0, moved)
            assertEquals(0, GetWindowLongW(input, GWL_STYLE) and WS_VISIBLE)
            draw(moved, 2.0)
            assertNotEquals(0, GetWindowLongW(input, GWL_STYLE) and WS_VISIBLE)
            assertEquals(input, view.editor)
            assertEquals(Pt(56.0, 20.0), position())
            assertEquals((3L shl 16) + 1, selection())

            SendMessageW(input, WM_IME_STARTCOMPOSITION.toUInt(), 0uL, 0L)
            SetWindowTextW(input, "pin")
            assertTrue(view.composing)
            for (vk in listOf(VK_RETURN, VK_ESCAPE, VK_TAB)) assertFalse(view.key(vk, false, false, false))
            assertTrue(values.isEmpty())
            SetWindowTextW(input, "拼")
            SendMessageW(input, WM_IME_ENDCOMPOSITION.toUInt(), 0uL, 0L)
            assertEquals(listOf("拼"), values)
            assertTrue(view.key(VK_RETURN, false, false, false))
            assertEquals(listOf("拼", "ended"), values)
            assertEquals(0, IsWindow(input))
            draw()
            val next = assertNotNull(view.editor)
            assertSame(body, surface.editing)
            assertFalse(view.key(VK_TAB, false, false, false))
            assertFalse(view.key(VK_RETURN, false, false, false))
            SetWindowTextW(next, "第一行\r\n第二行")
            assertTrue(view.key(VK_RETURN, true, false, false))
            assertEquals(listOf("拼", "ended", "第一行\n第二行"), values)
            assertNull(view.editor)
            assertNull(FindWindowExW(window, null, "EDIT", null))
            assertNotEquals(0, IsWindow(window))
        }

    @Test fun uncoveringAnEditorKeepsFocusInTheActiveWindowOrSiblingControl() =
        embedded(object : SurfaceContent {}) { view, parent ->
            val outside = GetSystemMetrics(SM_XVIRTUALSCREEN) - 1000
            val other = assertNotNull(CreateWindowExW(WS_EX_TOOLWINDOW.toUInt(), "STATIC", "", WS_POPUP.toUInt(),
                outside, 0, 200, 100, null, null, GetModuleHandleW(null), null))
            try {
                SetWindowPos(parent, null, outside, 0, 400, 250, (SWP_NOZORDER or SWP_SHOWWINDOW).toUInt())
                SetActiveWindow(parent)
                SetFocus(parent)
                val field = TextField("title", "Title")
                val area = Rect(0.0, 0.0, 400.0, 250.0)
                val box = Rect(12.0, 16.0, 220.0, 30.0)
                view.surface.focus(field)
                view.paint(LayoutCanvas, area, 1.0, null) {
                    view.surface.frame(1.0) { hits, hover, pressed ->
                        val scene = Scene(LayoutCanvas, palette, 1.0, hits, hover, pressed)
                        view.surface.field(scene, field, box, FieldStyle(false, palette.surface, palette.text))
                    }
                }
                val input = assertNotNull(view.editor)
                assertEquals(input, GetFocus())
                view.surface.cover(area)
                ShowWindow(other, SW_SHOW)
                SetActiveWindow(other)
                SetFocus(other)
                assertEquals(other, GetFocus())
                view.surface.cover(null)
                assertNotEquals(0, IsWindowVisible(input))
                view.surface.focus(field, selectAll = true)
                assertEquals(other, GetFocus())

                SetActiveWindow(parent)
                val sibling = assertNotNull(CreateWindowExW(0u, "EDIT", "", (WS_CHILD or WS_VISIBLE).toUInt(),
                    1, 1, 80, 20, parent, null, GetModuleHandleW(null), null))
                SetFocus(sibling)
                view.surface.cover(area)
                view.surface.cover(null)
                view.surface.focus(field, selectAll = true)
                assertEquals(sibling, GetFocus())
                SetFocus(parent)
                view.surface.resume()
                assertEquals(input, GetFocus())
            } finally { DestroyWindow(other) }
        }

    @Test fun explicitFindRestoresFocusToTheVisibleEditorOnlyFromItsActiveParent() =
        embedded(object : SurfaceContent {}) { view, parent ->
            val outside = GetSystemMetrics(SM_XVIRTUALSCREEN) - 1000
            SetWindowPos(parent, null, outside, 0, 440, 180, (SWP_NOZORDER or SWP_SHOWWINDOW).toUInt())
            SetActiveWindow(parent)
            SetFocus(parent)
            val field = TextField("query", "Find", "draft")
            val box = Rect(10.0, 20.0, 152.0, 30.0)
            val style = FieldStyle(false, palette.surface, palette.text)
            view.surface.focus(field, box, style)
            val input = assertNotNull(view.editor)
            assertEquals(input, GetFocus())
            val sibling = assertNotNull(CreateWindowExW(0u, "EDIT", "Other", (WS_CHILD or WS_VISIBLE).toUInt(),
                190, 20, 100, 30, parent, null, GetModuleHandleW(null), null))
            SetFocus(sibling)
            view.surface.focus(field, selectAll = true)
            assertEquals(sibling, GetFocus())
            DestroyWindow(sibling)
            SetFocus(parent)
            SendMessageW(input, EM_SETSEL.toUInt(), 1uL, 2L)
            view.surface.focus(field)
            assertEquals(parent, GetFocus())
            assertEquals((2L shl 16) or 1L, SendMessageW(input, EM_GETSEL.toUInt(), 0uL, 0L))
            view.surface.focus(field, selectAll = true)
            assertEquals(input, GetFocus(), "Find again must restore the existing editor")
            assertEquals(input, view.editor)
            assertEquals(5L shl 16, SendMessageW(input, EM_GETSEL.toUInt(), 0uL, 0L))
            SetFocus(null)
            assertNull(GetFocus())
            view.surface.focus(field, selectAll = true)
            assertEquals(input, GetFocus())
            view.surface.cover(box)
            view.surface.focus(field, selectAll = true)
            assertEquals(0, IsWindowVisible(input))
            assertEquals(parent, GetFocus())
            view.surface.cover(null)
            SetFocus(parent)
            SendMessageW(input, WM_IME_STARTCOMPOSITION.toUInt(), 0uL, 0L)
            view.surface.focus(field, selectAll = true)
            assertEquals(parent, GetFocus())
            SendMessageW(input, WM_IME_ENDCOMPOSITION.toUInt(), 0uL, 0L)
        }

    @Test fun embeddedPointerUsesLocalUnitsAndRestoresTheHostsDrawingState() {
        val events = mutableListOf<Any>()
        val content = object : SurfaceContent {
            override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) {
                events.add(listOf(at, clicks, shift, middle))
            }
            override fun drag(at: Pt) { events.add(at) }
            override fun release(at: Pt) { events.add(at) }
            override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) { events.add(listOf(at, dx, dy, zoom)) }
            override fun key(event: Key): Boolean { events.add(event); return true }
            override fun keyUp(event: Key) { events.add(event.name) }
        }
        embedded(content) { view, _ ->
            val canvas = TestCanvas()
            val area = Rect(14.0, 40.0, 400.0, 250.0)
            assertFailsWith<IllegalStateException> {
                view.paint(canvas, area, 1.5, null) {
                    assertEquals(area.topLeft, canvas.origin)
                    assertEquals(area, canvas.clips.single())
                    error("lost target")
                }
            }
            assertEquals(0, canvas.depth)
            assertEquals(Pt.ZERO, canvas.origin)
            view.paint(canvas, area, 1.5, null) {}
            val p = Pt(10.0, 25.0)
            val at = area.topLeft + p
            view.press(at, 2, true, true)
            view.release(at, false)
            view.move(at + Pt(2.0, 5.0))
            view.release(at, true)
            view.wheel(at, 1.0, false, true, false)
            view.wheel(at, 0.5, true, false, false)
            view.wheel(at, 1.0, false, false, true)
            assertTrue(view.key(VK_OEM_2, true, false, false))
            assertTrue(view.key(VK_OEM_5, true, false, false))
            assertTrue(view.key(VK_SPACE, false, false, false))
            view.keyUp(VK_SPACE)
            for (vk in listOf(VK_F3, VK_F6, VK_F9, VK_F11, VK_OEM_PLUS, VK_ADD, VK_SUBTRACT)) view.keyUp(vk)
            assertEquals(listOf(listOf(p, 2, true, true), Pt(12.0, 30.0), p,
                listOf(p, -72.0, 0.0, false), listOf(p, 0.0, -18.0, true), listOf(p, 72.0, 0.0, false),
                Key("/", command = true, control = true), Key("\\", command = true, control = true),
                Key("space"), "space", "f3", "f6", "f9", "f11", "+", "+", "-"), events)
        }
    }

    @Test fun automationReadsProgressWithoutLiveAnnouncements() =
        embedded(object : SurfaceContent {}) { view, window ->
            val surface = view.surface
            val box = Rect(0.0, 0.0, 220.0, 48.0)
            surface.enableSemantics()
            view.paint(LayoutCanvas, box, 1.0, null) {
                surface.frame(1.0) { hits, over, down ->
                    val scene = Scene(LayoutCanvas, palette, 1.0, hits, over, down)
                    surface.describe(scene, box) {
                        scene.describe(ControlInfo("send", box, "Sending", Role.STATUS, readOnly = true,
                            range = ControlRange(0.0, 1.0, .5, 0.0, Axis.HORIZONTAL)))
                        scene.describe(ControlInfo("wait", box, "Waiting", Role.STATUS, readOnly = true,
                            range = ControlRange(0.0, 0.0, 0.0, 0.0, Axis.HORIZONTAL)))
                    }
                }
            }
            automation(window) {
                assertEquals(50012, type(find("Sending")))
                assertEquals(50012, type(find("Waiting")))
                val bar = first(fragment(view.access))
                assertProgress(bar)
                assertNull(optionalPattern(assertNotNull(next(bar)), 10003))
            }
        }

    @Test fun automationReadsSliderRoleAndAdjustsAValueOnTheWindowThread() =
        embedded(object : SurfaceContent {}) { view, window ->
            val surface = view.surface
            var value = 35.0
            val box = Rect(0.0, 0.0, 220.0, 48.0)
            surface.enableSemantics()
            view.paint(LayoutCanvas, box, 1.0, null) {
                surface.frame(1.0) { hits, over, down ->
                    val scene = Scene(LayoutCanvas, palette, 1.0, hits, over, down)
                    surface.describe(scene, box) {
                        scene.rangeInput("quality", "Quality", box, RangeInput(
                            ControlRange(0.0, 100.0, value, 5.0, Axis.HORIZONTAL), { p, _ -> p.x },
                            { check(MainLoop.isMainThread); value = it },
                        ))
                    }
                }
            }
            automation(window) {
                assertEquals(50015, type(find("Quality")))
                val track = first(fragment(view.access))
                assertEquals(1, orientation(track))
                val provider = pattern(track, 10003)
                assertTrue(setRange(provider, 110.0) < 0)
                assertEquals(0, setRange(provider, 62.5))
                onWindow { assertEquals(62.5, value) }
            }
        }

    @Test fun automationAdjustsHorizontalScrollingAndTheVerticalSplitter() =
        embedded(object : SurfaceContent {}) { view, window ->
            val surface = view.surface
            val area = Rect(0.0, 0.0, 480.0, 220.0)
            val columns = CursorDivider("split")
            var width = 90.0
            val scroll = ScrollState().apply { layout(700.0, 200.0) }
            fun draw() {
                view.paint(LayoutCanvas, area, 1.0, null) {
                    surface.frame(1.0) { hits, over, down ->
                        val scene = Scene(LayoutCanvas, palette, 1.0, hits, over, down)
                        surface.describe(scene, area) {
                            columns.draw(scene, area, width, 50.0, area.w - 100.0) { width = it }
                            scroll.bar(scene, "bar", "Code", Rect(120.0, 205.0, 150.0, 9.0), Axis.HORIZONTAL) {}
                        }
                    }
                }
            }
            surface.enableSemantics()
            draw()
            automation(window) {
                val split = first(fragment(view.access))
                val bar = assertNotNull(next(split))
                assertEquals(2, orientation(split))
                assertEquals(1, orientation(bar))
                val divider = pattern(split, 10003)
                assertTrue(setRange(divider, .01) < 0)
                assertEquals(0, setRange(divider, (112.5 - 4) / (area.w - 8)))
                assertEquals(0, setRange(pattern(bar, 10003), 45.0))
                onWindow {
                    assertEquals(112.5, width, 1e-8)
                    assertEquals(45.0, scroll.offset)
                }
            }
        }

    @Test fun automationKeepsTheSameButtonWhenTheLanguageChanges() = embedded(object : SurfaceContent {}) { view, window ->
        val surface = view.surface
        val area = Rect(20.0, 40.0, 320.0, 210.0)
        fun draw() {
            view.paint(LayoutCanvas, area, 1.0, null) {
                surface.frame(1.0) { hits, over, down ->
                    val scene = Scene(LayoutCanvas, palette, 1.0, hits, over, down)
                    surface.describe(scene, area) {
                        scene.item("save", Rect(30.0, 50.0, 128.0, 40.0), MarkIStrings.save.text, role = Role.BUTTON) {}
                    }
                }
            }
        }
        try {
            surface.enableSemantics()
            MarkILocale.use("de-AT")
            draw()
            automation(window) {
                val save = find("Speichern")
                onWindow { MarkILocale.use("ja-JP"); draw() }
                assertEquals("保存", name(save))
                onWindow {
                    MarkILocale.register("it", mapOf(MarkIStrings.save.key to "Salva"))
                    MarkILocale.use("it-CH")
                    draw()
                }
                assertEquals("Salva", name(save))
            }
        } finally {
            MarkILocale.unregister("it")
            MarkILocale.use(MarkILanguage.SIMPLIFIED_CHINESE)
        }
    }

    @Test fun automationUsesLiveBoundsPatternsAndTheCurrentTabOnly() = embedded(object : SurfaceContent {}) { view, window ->
        val surface = view.surface
        val area = Rect(20.0, 40.0, 320.0, 210.0)
        val style = FieldStyle(false, palette.surface, palette.text)
        val secret = TextField("secret", "Password", "initial", password = true)
        val locked = TextField("author", "Author", "Original", readOnly = true)
        var subject = "first"
        var pressed = 0
        var scale = 1.0
        var offset = 0.0
        fun draw() {
            view.paint(LayoutCanvas, area, scale, null) {
                surface.frame(scale) { hits, over, down ->
                    val scene = Scene(LayoutCanvas, palette, scale, hits, over, down)
                    surface.describe(scene, Rect(0.0, 0.0, area.w, area.h)) {
                        scene.inside(Rect(8.0, 10.0, 42.0, 26.0)) {
                            scene.item("choose", Rect(-4.0, -2.0, 100.0, 40.0), "选择", role = Role.BUTTON, subject = subject) {
                                check(MainLoop.isMainThread)
                                pressed++
                            }
                        }
                        val list = Rect(0.0, 40.0, 220.0, 40.0)
                        scene.describe(ControlInfo("list", list, "Notes", Role.LIST))
                        scene.item("row", list, "Note", parent = "list", selected = true, index = 0, count = 1) {}
                        scene.describe(ControlInfo("bar", Rect(220.0, 40.0, 8.0, 40.0), "Position", Role.SCROLL_BAR,
                            range = ControlRange(0.0, 10.0, offset, 1.0), acts = setOf(Act.SET_VALUE))) { _, value ->
                            offset = value!!.toDouble()
                            true
                        }
                        surface.field(scene, secret, Rect(0.0, 90.0, 190.0, 30.0), style)
                        surface.field(scene, locked, Rect(0.0, 130.0, 190.0, 30.0), style)
                    }
                }
            }
        }
        surface.enableSemantics()
        draw()
        val base = memScoped {
            val p = alloc<POINT> { x = 0; y = 0 }
            assertNotEquals(0, ClientToScreen(window, p.ptr))
            p.x to p.y
        }
        automation(window) {
            val element = find("选择")
            assertEquals(50000, type(element))
            for (dpi in listOf(1.0, 1.5, 2.0)) {
                onWindow { scale = dpi; draw() }
                assertEquals(listOf(base.first + (28 * dpi).toInt(), base.second + (50 * dpi).toInt(),
                    base.first + (70 * dpi).toInt(), base.second + (76 * dpi).toInt()), bounds(element))
            }
            val root = fragment(view.access)
            val button = first(root)
            val press = pattern(button, 10000)
            val list = assertNotNull(next(button))
            assertTrue(selected(pattern(first(list), 10010)))
            val bar = assertNotNull(next(list))
            val range = pattern(bar, 10003)
            assertTrue(setRange(range, 11.0) < 0)
            assertEquals(0, setRange(range, 4.5))
            assertEquals(0, invoke(press))
            onWindow {
                assertEquals(1, pressed)
                assertEquals(4.5, offset)
                draw()
            }
            val password = assertNotNull(next(bar))
            val value = pattern(password, 10002)
            assertProtected(value)
            assertTrue(setText(pattern(assertNotNull(next(password)), 10002), "discard") < 0)
            assertEquals(0, setText(value, "changed"))
            onWindow {
                assertEquals("changed", secret.text)
                assertEquals("Original", locked.text)
                subject = "replacement"
                surface.focus(secret)
                draw()
            }
            val unavailable = 0x80040201.toInt()
            assertEquals(unavailable, invoke(press))
            assertEquals(unavailable, setText(value, "expired"))
            assertNull(next(assertNotNull(next(bar)))) // Only the read-only field follows the bar.
            val replacement = pattern(first(root), 10000)
            onWindow { view.access.hide() }
            assertEquals(unavailable, invoke(replacement))
        }
        assertEquals(1, pressed)
    }

    @Test fun nativeReadOnlyAndPasswordStylesSurviveFocusChanges() = embedded(object : SurfaceContent {}) { view, _ ->
        val locked = TextField("owner", "Owner", "Original", readOnly = true)
        val secret = TextField("secret", "Password", "Secret", password = true)
        val box = Rect(0.0, 0.0, 180.0, 32.0)
        val style = FieldStyle(false, palette.surface, palette.text, selectAll = true)
        view.surface.focus(locked, box, style)
        val readOnly = assertNotNull(view.editor)
        assertNotEquals(0, GetWindowLongW(readOnly, GWL_STYLE) and ES_READONLY)
        SendMessageW(readOnly, WM_CHAR.toUInt(), 'x'.code.toULong(), 0)
        assertEquals("Original".length, GetWindowTextLengthW(readOnly))
        view.surface.focus(secret, box, style)
        val password = assertNotNull(view.editor)
        assertNotEquals(0, GetWindowLongW(password, GWL_STYLE) and ES_PASSWORD)
        assertNotEquals(0L, SendMessageW(password, EM_GETPASSWORDCHAR.toUInt(), 0uL, 0))
        SetWindowTextW(password, "changed")
        view.surface.finishText()
        assertEquals("Original", locked.text)
        assertEquals("changed", secret.text)
    }

    @Test fun aHostOwnedMultilineEditHasItsOwnAccessibleName() = embedded(object : SurfaceContent {}) { _, window ->
        SetWindowPos(window, null, GetSystemMetrics(SM_XVIRTUALSCREEN) - 1000, 0, 400, 200,
            (SWP_NOZORDER or SWP_SHOWWINDOW).toUInt())
        SetActiveWindow(window)
        val input = assertNotNull(CreateWindowExW(0u, "EDIT", "Draft", (WS_CHILD or WS_VISIBLE or ES_MULTILINE).toUInt(),
            0, 0, 180, 80, window, null, GetModuleHandleW(null), null))
        try {
            assertTrue(WinView.observeEditor(input, "评论"))
            SetFocus(input)
            assertEquals(input, GetFocus())
            automation(input) { assertEquals("评论", windowName()) }
        } finally { DestroyWindow(input) }
    }

    @Test fun oneAutomationRootKeepsTheTitleDocumentAndSidebarAliveIndependently() {
        lateinit var access: WinAccess
        embedded(object : SurfaceContent {}, { w, l -> access.query(w, l) }) { view, window ->
            val merged = AccessRegions()
            access = WinAccess(window, merged)
            val area = Rect(0.0, 0.0, 400.0, 250.0)
            val box = Rect(2.0, 3.0, 100.0, 26.0)
            val tabs = Controls {}
            val side = Controls {}
            val title = AccessRegion("tabs", tabs)
            val body = AccessRegion("body", view.surface, Pt(12.0, 40.0), "first")
            val panel = AccessRegion("side", side, Pt(250.0, 40.0))
            val calls = mutableListOf<String>()
            val base = memScoped {
                val p = alloc<POINT> { x = 0; y = 0 }
                assertNotEquals(0, ClientToScreen(window, p.ptr))
                p.x to p.y
            }
            fun Controls.draw(name: String, run: () -> Unit) {
                val scene = scene(LayoutCanvas, palette, 2.0)
                describe(scene, area) { scene.item("open", box, name, role = Role.BUTTON, action = run) }
            }
            val current = body.copy(subject = "second")
            try {
                // No child requests another frame on the first WM_GETOBJECT.
                tabs.enableSemantics()
                view.surface.enableSemantics()
                side.enableSemantics()
                tabs.draw("Documents") { calls += "tabs" }
                side.draw("Close sidebar") {
                    calls += "side"
                    merged.update(listOf(title, current))
                    access.sync()
                }
                view.surface.frame(2.0) { hits, over, down ->
                    val scene = Scene(LayoutCanvas, palette, 2.0, hits, over, down)
                    view.surface.describe(scene, area) { scene.item("open", box, "Body", role = Role.BUTTON) { calls += "body" } }
                }
                merged.update(listOf(title, body, panel))
                access.place(area, 2.0)
                access.sync()
                assertSame(Semantics.EMPTY, merged.semantics)
                automation(window) {
                    val sidebar = find("Close sidebar")
                    assertEquals(listOf(base.first + 504, base.second + 86, base.first + 704, base.second + 138),
                        bounds(sidebar))
                    val root = fragment(access)
                    val first = first(root)
                    val doc = assertNotNull(next(first))
                    val old = pattern(doc, 10000)
                    val close = pattern(assertNotNull(next(doc)), 10000)
                    val unavailable = 0x80040201.toInt()
                    onWindow {
                        assertEquals(0, invoke(old))
                        merged.update(listOf(title, current, panel))
                        access.sync()
                    }
                    assertEquals(unavailable, invoke(old))
                    assertEquals(0, invoke(close))
                    onWindow { assertEquals(listOf("side"), calls) }
                    assertEquals(unavailable, invoke(close))
                    val live = assertNotNull(next(first))
                    assertNull(next(live))
                    assertEquals(0, invoke(pattern(live, 10000)))
                    assertEquals(0, invoke(pattern(first, 10000)))
                    onWindow { assertEquals(listOf("side", "body", "tabs"), calls) }
                }
            } finally {
                access.hide()
                merged.clear()
            }
        }
    }

    @Test fun hidingTheProviderAlsoCancelsAnInvokeAlreadyWaitingForAnEmbeddedFrame() =
        embedded(object : SurfaceContent {}) { view, window ->
            val area = Rect(0.0, 0.0, 190.0, 60.0)
            val surface = view.surface
            var calls = 0
            fun draw() = view.paint(LayoutCanvas, area, 1.0, null) {
                surface.frame(1.0) { hits, over, down ->
                    val scene = Scene(LayoutCanvas, palette, 1.0, hits, over, down)
                    surface.describe(scene, area) { scene.item("remove", area, "Remove document", role = Role.BUTTON) { calls++ } }
                }
            }
            surface.enableSemantics()
            draw()
            val serial = surface.semantics.nodes.single().serial
            automation(window) {
                find("Remove document")
                val old = pattern(first(fragment(view.access)), 10000)
                onWindow {
                    surface.invalidate()
                    assertEquals(0, invoke(old))
                }
                onWindow {
                    // The provider has already accepted the queued action, but the surface
                    // is waiting for its next layout. Hide it before the UI loop can deliver it.
                    assertFalse(surface.perform(serial, Act.PRESS))
                    draw()
                    view.access.hide()
                }
                onWindow {
                    assertEquals(0, calls)
                    draw()
                }
                assertEquals(0x80040201.toInt(), invoke(old))
            }
            automation(window) {
                find("Remove document")
                val current = pattern(first(fragment(view.access)), 10000)
                onWindow {
                    surface.invalidate()
                    assertEquals(0, invoke(current))
                }
                onWindow { draw() }
                onWindow { assertEquals(1, calls) }
            }
        }

    @Test fun retiringATabDropsQueuedInvokesAndAnInvokeCanDestroyItsOwnWindow() =
        embedded(object : SurfaceContent {}) { view, window ->
            val area = Rect(0.0, 0.0, 200.0, 100.0)
            var calls = 0
            fun draw() = view.paint(LayoutCanvas, area, 1.0, null) {
                view.surface.frame(1.0) { hits, over, down ->
                    val scene = Scene(LayoutCanvas, palette, 1.0, hits, over, down)
                    view.surface.describe(scene, area) {
                        scene.item("close", area, "Close tab", role = Role.BUTTON) {
                            calls++
                            view.surface.close()
                            DestroyWindow(window)
                        }
                    }
                }
            }
            view.surface.enableSemantics()
            draw()
            val unavailable = 0x80040201.toInt()
            automation(window) {
                find("Close tab")
                val old = pattern(first(fragment(view.access)), 10000)
                onWindow {
                    // Queue the wake-up and retire the tab before dispatching the next message.
                    assertEquals(0, invoke(old))
                    view.access.hide()
                    view.surface.blur()
                    draw()
                }
                assertEquals(unavailable, invoke(old))
                onWindow { assertEquals(0, calls) }
            }
            automation(window) {
                find("Close tab")
                val current = pattern(first(fragment(view.access)), 10000)
                assertEquals(0, invoke(current))
                onWindow {
                    assertEquals(1, calls)
                    assertEquals(0, IsWindow(window))
                }
                assertEquals(unavailable, invoke(current))
            }
        }
}
