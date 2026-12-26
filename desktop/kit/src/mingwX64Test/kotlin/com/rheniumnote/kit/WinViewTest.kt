@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Pt
import com.rheniumnote.core.geometry.Rect
import com.rheniumnote.core.model.Rgba
import kotlinx.cinterop.*
import kotlin.test.*
import platform.windows.*

class WinViewTest {
    private fun embedded(content: SurfaceContent, test: (WinView, HWND) -> Unit) {
        val window = assertNotNull(CreateWindowExW(0u, "STATIC", "", WS_POPUP.toUInt(),
            0, 0, 800, 600, null, null, GetModuleHandleW(null), null))
        val view = WinView(window, content) {}
        val ref = StableRef.create(view)
        try {
            assertNotEquals(0, SetWindowSubclass(window, staticCFunction { hwnd, msg, w, l, _, data ->
                val owner = data.toLong().toCPointer<CPointed>()!!.asStableRef<WinView>().get()
                owner.message(msg.toInt(), w, l) ?: DefSubclassProc(hwnd, msg, w, l)
            }, 1u, ref.asCPointer().toLong().toULong()))
            test(view, window)
        } finally {
            view.surface.close()
            DestroyWindow(window)
            ref.dispose()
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
            assertTrue(view.key(VK_OEM_5, true, false, false))
            assertTrue(view.key(VK_SPACE, false, false, false))
            view.keyUp(VK_SPACE)
            assertEquals(listOf(listOf(p, 2, true, true), Pt(12.0, 30.0), p,
                listOf(p, -72.0, 0.0, false), listOf(p, 0.0, -18.0, true), listOf(p, 72.0, 0.0, false),
                Key("\\", command = true, control = true), Key("space"), "space"), events)
        }
    }
}
