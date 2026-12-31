package io.github.hshevin.marki

import kotlin.test.*

class SurfaceTest {
    private val area = Rect(8.0, 16.0, 140.0, 28.0)
    private val button = area.translate(0.0, 48.0)
    private val style = FieldStyle(false, palette.surface, palette.text, selectAll = true)
    private val events = mutableListOf<String>()
    private var token = 0
    private var text = ""
    private var frames = 0
    private var redraws = 0
    private var duringEnd: () -> Unit = {}
    private val peer = object : SurfacePeer {
        override var composing = false
        override fun redraw() { redraws++ }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            this@SurfaceTest.token = token
            text = field.text
            events += "focus ${field.id} ${style.selectAll}"
            return true
        }
        override fun place(box: Rect, style: FieldStyle) { events += "move ${box.x} ${style.dark}" }
        override fun selectAllText() { events += "select" }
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

    @Test fun aButtonReappearingAfterAHiddenFrameCannotActivateOrReleaseIntoTheDocument() {
        val search = TextField("search", "Search")
        fun draw(show: Boolean) = frame {
            surface.field(this, search, area, style)
            if (show) hit("close", button) { events += "close" }
        }
        surface.focus(search)
        draw(true)
        events.clear()
        surface.press(button.center)
        draw(false)
        draw(true)
        surface.move(button.center)
        surface.release(button.center)
        assertTrue(events.isEmpty())
        assertSame(search, surface.editing)
        assertFalse(surface.pressed)
        surface.close()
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
            item("remove", button, "Remove", role = Role.BUTTON) { fail("cancelled action was invoked") }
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

    @Test fun fieldCommandsRetainTheEditorAndRespectCompositionCaptureAndModalInput() {
        val commands = mutableListOf<Key>()
        val query = TextField("q", "Search", "abc", onEnd = { events += "end" }, onSubmit = { events += "submit" })
        var handle = true
        val view = Surface(peer, object : SurfaceContent {
            override fun fieldKey(field: TextField, event: Key): Boolean {
                assertSame(query, field)
                commands += event
                return handle
            }
        })
        val enter = Key("enter")
        val previous = enter.copy(shift = true)
        val escape = Key("escape")
        view.focus(query, selectAll = true)
        view.frame(1.0) { hits, hover, pressed ->
            val scene = Scene(TestCanvas(), palette, 1.0, hits, hover, pressed)
            view.field(scene, query, area, style.copy(selectAll = false))
            scene.item("action", button, "Action", role = Role.BUTTON) { fail("activated") }
        }
        val original = token
        view.press(button.center)
        assertTrue(view.key(escape))
        assertFalse(view.pressed)
        peer.composing = true
        view.focus(query, selectAll = true)
        assertFalse(view.key(enter))
        peer.composing = false
        assertFalse(view.key(escape, composing = true))
        view.overlay(Controls {})
        assertFalse(view.key(enter))
        view.overlay(null)
        view.cover(area)
        assertFalse(view.key(escape))
        view.focus(query, selectAll = true)
        view.cover(null)
        assertFalse(view.key(Key("a", command = true)))
        assertTrue(commands.isEmpty())
        view.focus(query)
        view.focus(query, selectAll = true)
        view.changed(original, "next")
        assertTrue(view.key(enter))
        assertTrue(view.key(previous))
        assertTrue(view.key(escape))
        assertEquals(listOf(enter, previous, escape), commands)
        assertEquals(listOf("focus q true", "hide", "show", "select"), events)
        assertEquals(original, token)
        assertSame(query, view.editing)
        handle = false
        assertTrue(view.key(enter))
        assertNull(view.editing)
        assertEquals(listOf("detach", "end", "submit"), events.takeLast(3))
        view.close()
    }

    @Test fun aRequestedEmbeddedFieldReceivesCommandsBeforeItsFirstPlacement() {
        val query = TextField("find", "Find", onEnd = { events += "end" }, onSubmit = { fail("submitted") })
        lateinit var view: Surface
        var finding = true
        view = Surface(peer, object : SurfaceContent {
            override fun fieldKey(field: TextField, event: Key): Boolean {
                assertSame(query, field)
                assertNull(view.editing)
                events += event.name + if (event.shift) " shift" else ""
                if (event.name == "escape") {
                    finding = false
                    view.finishText()
                }
                return true
            }
        })
        view.focus(query, selectAll = true)
        assertSame(query, view.focused)
        assertTrue(view.key(Key("enter", shift = true)))
        assertSame(query, view.focused)
        assertTrue(view.key(Key("escape")))
        assertFalse(finding)
        assertNull(view.focused)
        assertEquals(listOf("enter shift", "escape", "end"), events)
        view.close()
    }

    @Test fun pendingCommandsStillRespectCompositionCoversAndAnExpiredRequest() {
        val query = TextField("find", "Find")
        val view = Surface(peer, object : SurfaceContent {
            override fun fieldKey(field: TextField, event: Key): Boolean = fail("blocked field action")
        })
        view.focus(query)
        peer.composing = true
        assertFalse(view.key(Key("escape")))
        peer.composing = false
        assertFalse(view.key(Key("enter"), composing = true))
        view.cover(area)
        assertFalse(view.key(Key("escape")))
        view.cover(null)
        view.overlay(Controls {})
        assertFalse(view.key(Key("enter")))
        view.overlay(null)
        assertSame(query, view.focused)
        view.frame(1.0) { _, _, _ -> assertFalse(view.key(Key("enter"))) }
        assertNull(view.focused)
        assertFalse(view.key(Key("escape")))
        view.close()
        assertFalse(view.key(Key("enter")))
    }

    @Test fun decliningAPendingCommandEndsOnlyTheOriginalFocusRequest() {
        val query = TextField("find", "Find", onEnd = { events += "end" }, onSubmit = { events += "submit" })
        var reopen = true
        lateinit var view: Surface
        view = Surface(peer, object : SurfaceContent {
            override fun fieldKey(field: TextField, event: Key): Boolean {
                if (reopen) {
                    reopen = false
                    view.finishText()
                    view.focus(field)
                }
                return false
            }
        })
        view.focus(query)
        assertTrue(view.key(Key("enter")))
        assertSame(query, view.focused)
        assertEquals(listOf("end"), events)
        assertTrue(view.key(Key("enter")))
        assertNull(view.focused)
        assertEquals(listOf("end", "end", "submit"), events)
        view.close()
    }

    @Test fun aFieldCallbackCanEndOrReplaceEvenTheSameEditorWithoutASecondSubmit() {
        val field = TextField("query", "Find", onSubmit = { fail("stale submit") })
        lateinit var view: Surface
        view = Surface(peer, object : SurfaceContent {
            override fun fieldKey(field: TextField, event: Key): Boolean {
                view.finishText()
                if (event.name == "enter") view.focus(field, area, style)
                return false
            }
        })
        view.focus(field, area, style)
        val original = token
        assertTrue(view.key(Key("enter")))
        assertSame(field, view.editing)
        assertNotEquals(original, token)
        assertTrue(view.key(Key("escape")))
        assertNull(view.editing)
        assertEquals(listOf("focus query true", "detach", "focus query true", "detach"), events)
        view.close()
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

    @Test fun contextUsesTheTopHitWithoutActivatingItOrEnteringANestedMenu() {
        assertFalse(surface.context(area.center)) // default implementation
        val calls = mutableListOf<Pair<Pt, Hit?>>()
        lateinit var view: Surface
        view = Surface(peer, object : SurfaceContent {
            override fun context(at: Pt, hit: Hit?): Boolean {
                calls += at to hit
                assertFalse(view.context(at))
                return hit != null
            }
        })
        val action = Hit("action", area, "Action", Role.BUTTON, { fail("activated") })
        val text = Hit("text", area.copy(w = 42.0), "Text", Role.TEXT, passive = true)
        view.frame(2.0) { hits, _, _ ->
            hits += action
            hits += text
            assertFalse(view.context(area.center))
        }
        assertTrue(view.context(text.at.center))
        assertTrue(view.context(area.center))
        assertFalse(view.context(button.center))
        assertFalse(view.pressed)
        view.release(area.center)
        view.invalidate()
        assertFalse(view.context(area.center))
        view.frame(1.0) { _, _, _ -> }
        assertFalse(view.context(area.center))
        view.close()
        assertFalse(view.context(area.center))
        assertEquals(listOf(text.at.center to text, area.center to action, button.center to null, area.center to null), calls)
    }

    @Test fun menusRespectCompositionCoversAndExistingCaptureWithoutEndingTheEditor() {
        val field = TextField("field", "Field", "value")
        val view = Surface(peer, object : SurfaceContent {
            override fun context(at: Pt, hit: Hit?): Boolean { events += "menu"; return true }
            override fun cancel() { events += "cancel" }
        })
        view.focus(field)
        view.frame(1.0) { hits, hover, pressed ->
            val scene = Scene(TestCanvas(), palette, 1.0, hits, hover, pressed)
            view.field(scene, field, area, style)
            scene.item("action", button, "Action", role = Role.BUTTON) { fail("activated") }
        }
        peer.composing = true
        assertFalse(view.context(button.center))
        peer.composing = false
        view.cover(area)
        assertFalse(view.context(button.center))
        view.cover(null)
        view.overlay(Controls {})
        assertFalse(view.context(button.center))
        view.overlay(null)
        view.press(button.center)
        assertFalse(view.context(button.center))
        assertEquals("action", view.pressedId)
        view.cancelPointer()
        assertTrue(view.context(button.center))
        assertSame(field, view.editing)
        assertEquals(listOf("focus field true", "hide", "show", "menu"), events)
        view.press(button.center, middle = true)
        assertFalse(view.context(button.center))
        assertTrue(view.pressed)
        view.cancelPointer()
        view.release(button.center, middle = true)
        assertEquals(listOf("detach", "cancel"), events.takeLast(2))
        view.close()
    }

    @Test fun invalidationAndHoverNeverRunTheDocumentPainter() {
        frame { item("button", area, "Open", role = Role.BUTTON) { events += "open" } }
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
