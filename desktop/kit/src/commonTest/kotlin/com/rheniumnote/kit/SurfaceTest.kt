package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Pt
import com.rheniumnote.core.geometry.Rect
import kotlin.test.*

class SurfaceTest {
    private val area = Rect(8.0, 16.0, 140.0, 28.0)
    private val button = area.translate(0.0, 48.0)
    private val style = FieldStyle(false, palette.paper, palette.text, selectAll = true)
    private val events = mutableListOf<String>()
    private var token = 0
    private var text = ""
    private var frames = 0
    private var redraws = 0
    private var duringEnd: () -> Unit = {}
    private val peer = object : SurfacePeer {
        override fun redraw() { redraws++ }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            this@SurfaceTest.token = token
            text = field.text
            events += "focus ${field.id} ${style.selectAll}"
            return true
        }
        override fun place(box: Rect, style: FieldStyle) { events += "move ${box.x} ${style.dark}" }
        override fun showEditor(visible: Boolean) { events += if (visible) "show" else "hide" }
        override fun endEdit(): String {
            events += "detach"
            duringEnd()
            return text
        }
        override fun copy(text: String) = error("unexpected copy")
    }
    private val surface = Surface(peer, object : SurfaceContent {
        override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) {
            events += "down ${hit?.id} $clicks $shift $middle"
        }
        override fun drag(at: Pt) { events += "drag" }
        override fun release(at: Pt) { events += "up" }
        override fun cancel() { events += "cancel" }
        override fun blur() { events += "blur" }
        override fun key(event: Key): Boolean { events += event.name; return true }
        override fun keyUp(event: Key) { events += "up ${event.name}" }
        override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) { events += "$dx $dy $zoom" }
    })

    private fun frame(density: Double = 1.0, content: Scene.() -> Unit) {
        surface.frame(density) { hits, hover, pressed ->
            frames++
            Scene(TestCanvas(), palette, density, hits, hover, pressed).content()
        }
    }

    @Test fun buttonResolvesBeforeEndingAnEditThatMovesTheButton() {
        var editing = true
        val title = TextField("title", "Title", onEnd = { editing = false }) { events += it }
        fun draw() = frame {
            if (editing) surface.field(this, title, area, style)
            hit("save", if (editing) button else area) { events += "save" }
        }
        surface.focus(title)
        draw()
        text = "draft"
        surface.press(button.center)
        assertSame(title, surface.editing)
        draw()
        surface.release(button.center)
        assertFalse(editing)
        draw()
        surface.release(button.center)
        assertEquals(listOf("focus title true", "detach", "draft", "save"), events)
        assertEquals(3, frames)
    }

    @Test fun escapeCancelsThePressedButtonBeforeEndingAnEdit() {
        val field = TextField("title", "Title") { events += it }
        surface.focus(field)
        frame {
            surface.field(this, field, area, style)
            button("remove", "Remove", button) { fail("cancelled action was invoked") }
        }
        text = "unfinished"
        surface.press(button.center)
        assertFalse(surface.key(Key("escape"), composing = true))
        assertTrue(surface.pressed)
        assertTrue(surface.key(Key("escape")))
        assertFalse(surface.pressed)
        surface.release(button.center)
        assertSame(field, surface.editing)
        assertEquals(listOf("focus title true"), events)
        assertTrue(surface.key(Key("escape")))
        assertNull(surface.editing)
        assertEquals(listOf("focus title true", "detach", "unfinished"), events)
    }

    @Test fun pendingFocusAndEditorEndAreBothReentrantAndTokenChecked() {
        val body = TextField("body", "Body", multiline = true) { events += it }
        val title = TextField("title", "Title", onEnd = { events += "end" },
            onSubmit = { events += "submit"; surface.focus(body) }) { events += it }
        surface.focus(title)
        assertNull(surface.editing)
        frame { surface.field(this, title, area, style) }
        val first = token
        duringEnd = { surface.changed(first, "old"); surface.finishText() }
        text = "新标题"
        for (name in listOf("enter", "escape", "tab", "f1", "s"))
            assertFalse(surface.key(Key(name, command = name == "s"), composing = true))
        assertTrue(surface.key(Key("enter")))
        assertSame(body, surface.focused)
        // Before the next frame the old title is still the only registered field.
        for (shift in listOf(false, true)) {
            assertTrue(surface.key(Key("tab", shift = shift)))
            assertSame(body, surface.focused)
            assertNull(surface.editing)
        }
        frame { surface.field(this, body, area, style) }
        surface.changed(first, "late")
        assertFalse(surface.key(Key("tab")))
        assertFalse(surface.key(Key("enter")))
        text = "one\r\ntwo"
        surface.changed(token, text)
        assertTrue(surface.key(Key("enter", command = true)))
        assertNull(surface.focused)
        assertEquals(listOf("focus title true", "detach", "新标题", "end", "submit",
            "focus body true", "one\ntwo", "detach"), events)
    }

    @Test fun movingChangingScaleAndCoveringTheEditorNeverRecreateIt() {
        val field = TextField("a", "A", "unchanged") { fail("spurious change") }
        surface.focus(field)
        fun draw(scale: Double = 1.0, style: FieldStyle = this.style) = frame(scale) {
            inside(area) { surface.field(this, field, Rect(5.0, 0.0, 160.0, 18.0), style) }
        }
        draw()
        val id = token
        draw()
        surface.cover(button)
        draw(2.0)
        surface.cover(area)
        surface.resume()
        draw(2.0, style.copy(dark = true))
        surface.cover(null)
        surface.reposition()
        assertSame(field, surface.editing)
        assertEquals(id, token)
        frame {}
        frame {}
        assertNull(surface.editing)
        assertEquals(listOf("focus a true", "move 13.0 false", "hide", "move 13.0 true",
            "show", "move 13.0 true", "detach"), events)
    }

    @Test fun knownBoundsAttachTheNextEditorBeforeAnyNewFrameOrTab() {
        val title = TextField("title", "Title")
        val body = TextField("body", "Body", multiline = true) { events += it }
        frame { surface.field(this, title, area, style) }
        surface.focus(title)
        val first = token
        surface.focus(body, button, style)
        assertSame(body, surface.editing)
        assertFalse(surface.key(Key("v", command = true)))
        surface.changed(first, "stale")
        text = "第一笔"
        surface.changed(token, text)
        for (reverse in listOf(false, true)) {
            assertFalse(surface.key(Key("tab", shift = reverse)))
            assertSame(body, surface.editing)
        }
        assertEquals(1, frames)
        frame { surface.field(this, body, button, style) }
        frame { surface.field(this, body, button.translate(10.0, 0.0), style) }
        assertEquals(text, body.text)
        surface.finishText()
        assertEquals(listOf("focus title true", "detach", "focus body true", "第一笔", "move 18.0 false", "detach"), events)
    }

    @Test fun initialBoundsCanArriveAfterARequestWithoutFinishingTheField() {
        val title = TextField("title", "Title", onEnd = { fail("pending edit ended") })
        surface.focus(title, area.copy(w = 0.0), style)
        assertSame(title, surface.focused)
        assertNull(surface.editing)
        surface.focus(title, area, style)
        assertSame(title, surface.editing)
        assertTrue(surface.key(Key("tab")))
        frame { surface.field(this, title, area, style) }
        assertEquals(listOf("focus title true"), events)
    }

    @Test fun passiveHitAndEmptySpaceUsePairedContentEvents() {
        surface.frame(2.0) { hits, _, _ -> hits += Hit("selection", area, "Text", Role.TEXT, passive = true) }
        surface.press(area.center, 2, shift = true)
        surface.move(button.center)
        surface.release(button.center, middle = true)
        assertTrue(surface.pressed)
        surface.release(button.center)
        surface.press(button.center, middle = true)
        surface.press(button.center)
        surface.blur()
        surface.move(button.center)
        surface.release(button.center)
        surface.keyUp(Key("space"))
        surface.wheel(area.center, 0.125, -72.0, true)
        assertEquals(listOf("down selection 2 true false", "drag", "up", "down null 1 false true",
            "cancel", "down null 1 false false", "cancel", "blur", "up space", "0.125 -72.0 true"), events)
    }

    @Test fun invalidationAndHoverNeverRunTheDocumentPainter() {
        frame { button("button", "Open", area) { events += "open" } }
        repeat(8) { surface.invalidate(); surface.move(area.center) }
        surface.press(area.center)
        assertTrue(surface.key(Key("escape")))
        surface.release(area.center)
        assertEquals(1, frames)
        assertTrue(events.isEmpty())
    }

    @Test fun closingCancelsAControlAndIgnoresLateNativeCallbacks() {
        frame {
            drag("handle", area, cancel = { events += "cancel handle" },
                finish = { fail("stale release") }) { events += "track" }
        }
        surface.press(area.center)
        surface.close()
        val count = redraws
        surface.close()
        surface.press(area.center)
        surface.move(button.center)
        surface.release(button.center)
        surface.keyUp(Key("space"))
        surface.blur()
        surface.wheel(area.center, 1.0, 1.0)
        surface.focus(TextField("x", "X"))
        surface.changed(token, "stale")
        surface.frame(1.0) { _, _, _ -> fail("closed surface drew") }
        assertFalse(surface.key(Key("f1")))
        assertTrue(surface.targets.isEmpty())
        assertEquals(count, redraws)
        assertEquals(listOf("track", "cancel handle"), events)
    }
}
