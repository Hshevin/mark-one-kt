package io.github.hshevin.marki

import io.github.hshevin.marki.design.ListViewport

import kotlin.test.*

class SemanticsTest {
    private val bounds = Rect(0.0, 0.0, 500.0, 300.0)
    private val box = Rect(10.0, 20.0, 120.0, 32.0)
    private val style = FieldStyle(false, palette.surface, palette.text)
    private val changes = mutableListOf<Semantics>()
    private val events = mutableListOf<String>()
    private var composing = false
    private var native = ""
    private var draws = 0
    private val peer = object : WindowPeer {
        override fun redraw() { draws++ }
        override val composing get() = this@SemanticsTest.composing
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            native = field.text
            return true
        }
        override fun place(box: Rect, style: FieldStyle) = Unit
        override fun endEdit() = native
        override fun copy(text: String) = false
        override fun paste(): String? = null
        override fun chooseFile(title: String): String? = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() = Unit
        override fun semanticsChanged(old: Semantics, next: Semantics) {
            assertSame(changes.lastOrNull() ?: Semantics.EMPTY, old)
            changes += next
        }
        override fun detachSemantics() { events += "detach" }
    }

    private val view = Surface(peer, object : SurfaceContent {
        override fun activate(hit: Hit) {
            events += "activate"
            hit.run()
        }
    })

    private fun frame(draw: Scene.() -> Unit) {
        view.frame(1.5) { hits, hover, down ->
            val scene = Scene(TestCanvas(), palette, 1.5, hits, hover, down)
            view.describe(scene, bounds) { scene.draw() }
        }
    }

    private fun node(id: String) = view.semantics.nodes.single { it.info.id == id }

    @Test fun collectionIsLazyAndOnlyDescriptionsSurviveInPublishedFrames() {
        var observing = false
        fun draw(value: String) = frame {
            observing = describing
            item("next", box, "Next", role = Role.BUTTON, hint = "Go forward") { events += value }
        }
        draw("unobserved")
        assertFalse(observing)
        assertSame(Semantics.EMPTY, view.semantics)
        view.enableSemantics()
        view.enableSemantics()
        assertEquals(1, draws)
        draw("first")
        assertTrue(observing)
        val before = view.semantics
        val next = node("next")
        assertEquals("Go forward", next.info.hint)
        draw("current")
        assertSame(before, view.semantics)
        assertEquals(1, changes.size)
        assertTrue(view.perform(next.serial, Act.PRESS))
        assertEquals(listOf("activate", "current"), events)
        view.close()
        view.close()
        assertFalse(view.perform(next.serial, Act.PRESS))
        assertTrue(view.semantics.nodes.isEmpty())
        assertEquals(1, events.count { it == "detach" })
    }

    @Test fun replacingTheSubjectOrParentRevokesItsActionsEvenWhenIdsAndTitlesAreReused() {
        fun draw(document: String, selection: String, enabled: Boolean = true) = frame {
            describe(ControlInfo("bar", bounds, "Tools", Role.GROUP, subject = document))
            scope(selection) {
                item("remove", box, "Remove", parent = "bar", enabled = enabled) { fail("stale action") }
            }
        }
        view.enableSemantics()
        draw("one", "a")
        val old = node("remove")
        assertEquals(node("bar").serial, old.parent)
        view.press(box.center)
        draw("one", "b")
        view.release(box.center)
        val changed = node("remove")
        assertNotEquals(old.serial, changed.serial)
        assertFalse(view.perform(old.serial, Act.PRESS))
        draw("two", "b")
        assertNotEquals(changed.serial, node("remove").serial)
        assertFalse(view.perform(changed.serial, Act.PRESS))
        draw("two", "b", enabled = false)
        val disabled = node("remove")
        assertTrue(disabled.info.acts.isEmpty())
        assertFalse(view.perform(disabled.serial, Act.PRESS))
        frame {}
        draw("two", "b")
        assertNotEquals(disabled.serial, node("remove").serial)
        assertTrue(events.isEmpty())
    }

    /** Pump the real UI loop of each backend. A queued action must not run in its draw callback. */
    internal fun deferredActions(pump: (() -> Boolean) -> Unit) {
        view.enableSemantics()
        fun draw(owner: String, value: String) = frame {
            item("remove", box, "Remove", role = Role.BUTTON, subject = owner) { events += value }
        }
        fun drain() {
            var done = false
            MainLoop.post { done = true }
            pump { done }
        }
        fun queue() {
            val serial = node("remove").serial
            view.invalidate()
            assertTrue(view.perform(serial, Act.PRESS))
            assertFalse(view.perform(serial, Act.PRESS))
        }
        draw("a", "stale")
        queue()
        draw("a", "invalidated before delivery")
        view.invalidate()
        drain()
        assertTrue(events.isEmpty())
        draw("a", "fresh")
        assertTrue(events.isEmpty())
        drain()
        assertEquals(listOf("activate", "fresh"), events)
        draw("a", "old")
        queue()
        draw("a", "retired after posting")
        view.invalidate()
        draw("b", "replacement")
        // The old request must release its slot at publication, even if a redraw or save
        // notification arrives before its posted callback runs.
        assertTrue(view.perform(node("remove").serial, Act.PRESS))
        drain()
        assertEquals(listOf("activate", "fresh", "activate", "replacement"), events)
        draw("b", "new")
        queue()
        draw("b", "defocused")
        view.blur()
        drain()
        queue()
        view.cover(bounds)
        view.cover(null)
        draw("b", "covered")
        drain()
        frame {
            modal()
            item("remove", box, "Remove", role = Role.BUTTON, subject = "b") { fail("dismissed modal") }
        }
        queue()
        draw("b", "under the modal")
        drain()
        assertEquals(listOf("activate", "fresh", "activate", "replacement"), events)
        // The same surface and the same local button can be reused for another document.
        // Even if no native sync happened in between, a pending press belongs to the old mount.
        val merged = AccessRegions()
        val body = AccessRegion("body", view, subject = "one")
        merged.update(listOf(body))
        merged.enableSemantics()
        val first = merged.semantics.nodes.single().serial
        view.invalidate()
        assertTrue(merged.perform(first, Act.PRESS))
        draw("b", "posted before replacement")
        merged.update(listOf(body.copy(subject = "two")))
        drain()
        assertFalse(merged.perform(first, Act.PRESS))
        val second = merged.semantics.nodes.single().serial
        view.invalidate()
        assertTrue(merged.perform(second, Act.PRESS))
        merged.clear()
        merged.update(listOf(body))
        // A retired request cannot occupy the new region's only pending slot.
        assertTrue(merged.perform(merged.semantics.nodes.single().serial, Act.PRESS))
        draw("b", "new document")
        drain()
        assertEquals(listOf("activate", "fresh", "activate", "replacement", "activate", "new document"), events)
        draw("b", "close")
        queue()
        draw("b", "closed")
        view.close()
        drain()
        assertEquals(listOf("activate", "fresh", "activate", "replacement", "activate", "new document", "detach"), events)
    }

    @Test fun changingTheDocumentWhileEndingAnEditCannotFocusItsReplacement() {
        val merged = AccessRegions()
        val region = AccessRegion("doc", view, subject = "page 1")
        val first = TextField("one", "Before", onEnd = {
            merged.update(listOf(region.copy(subject = "page 2")))
        })
        val second = TextField("two", "After")
        merged.update(listOf(region))
        merged.enableSemantics()
        view.focus(first)
        frame {
            view.field(this, first, box, style)
            view.field(this, second, box.translate(0.0, 40.0), style)
        }
        val target = merged.semantics.nodes.single { it.info.id == "doc/two" }
        assertFalse(merged.perform(target.serial, Act.FOCUS))
        assertNull(view.focused)
        view.close()
    }

    internal fun deferredTextChange(pump: (() -> Boolean) -> Unit) {
        val first = TextField("first", "First", onEnd = { events += "end" })
        val next = TextField("next", "Next", onEnd = { events += "saved" }) { events += it }
        fun draw() = frame {
            view.field(this, first, box, style)
            view.field(this, next, box.translate(0.0, 40.0), style)
        }
        view.enableSemantics()
        view.focus(first)
        draw()
        assertTrue(view.perform(node("next").serial, Act.SET_TEXT, "new value"))
        assertNull(view.editing)
        assertEquals(listOf("end"), events)
        draw()
        var done = false
        MainLoop.post { done = true }
        pump { done }
        assertEquals(listOf("end", "new value", "saved"), events)
        assertEquals("new value", next.text)
        view.close()
    }

    internal fun delayedHint(pump: (() -> Boolean) -> Unit) {
        fun draw(subject: String): List<String> {
            val canvas = TestCanvas()
            view.frame(1.0) { hits, over, down ->
                val scene = Scene(canvas, palette, 1.0, hits, over, down)
                view.describe(scene, bounds) {
                    scene.item("save", box, "Save", role = Role.BUTTON, subject = subject, hint = "Save $subject") {}
                }
            }
            return canvas.labels
        }
        view.enableSemantics()
        draw("one")
        view.move(box.center)
        assertEquals(listOf("Save"), draw("two"))
        view.move(box.center)
        val waiting = draws
        pump { draws > waiting }
        assertEquals(listOf("Save", "Save two"), draw("two"))
        assertEquals("save", view.targets.single().id)
        assertEquals("save", view.semantics.nodes.single().info.id)
        view.wheel(box.center, 0.0, 8.0)
        assertEquals(listOf("Save"), draw("two"))
        view.close()
    }

    @Test fun clippedAndAmbiguousControlsCannotAcquireAnAction() {
        view.enableSemantics()
        frame {
            inside(box) {
                item("same", box, "first", role = Role.BUTTON) { fail() }
                item("same", box, "second", role = Role.BUTTON) { fail() }
                describe(ControlInfo("label", Rect(100.0, 2.0, 64.0, 28.0), "Label", Role.TEXT))
                describe(ControlInfo("orphan", box, "Missing parent", Role.TEXT, parent = "same"))
                shield("screen", box) { fail() }
                hit("outside", Rect(122.0, 0.0, 30.0, 28.0)) { fail() }
            }
        }
        val label = view.semantics.nodes.single()
        assertEquals("label", label.info.id)
        assertEquals(Rect(110.0, 22.0, 20.0, 28.0), label.info.at)
        assertFalse(view.perform(label.serial, Act.PRESS))
    }

    @Test fun theSameIdCannotTransferAReaderActionOrMousePressAcrossModalLayers() {
        view.enableSemantics()
        fun draw(depth: Int) = frame {
            repeat(depth) { modal() }
            item("confirm", box, "Confirm", role = Role.BUTTON) { events += "layer $depth" }
        }
        draw(0)
        for (depth in listOf(1, 2, 1, 0)) {
            val previous = node("confirm").serial
            view.press(box.center)
            draw(depth)
            view.release(box.center)
            val live = node("confirm").serial
            assertNotEquals(previous, live)
            assertFalse(view.perform(previous, Act.PRESS))
            draw(depth)
            assertEquals(live, node("confirm").serial)
            assertTrue(events.isEmpty())
        }
        assertTrue(view.perform(node("confirm").serial, Act.PRESS))
        assertEquals(listOf("activate", "layer 0"), events)
        view.close()
    }

    @Test fun aPopupReplacesAllFieldsAndTabCannotReopenTheEditorBelow() {
        val field = TextField("title", "Title", onEnd = { events += "end" })
        var popup = false
        val host = Window(options, peer) { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    win.field(scene, field, box)
                    if (popup) {
                        scene.modal()
                        scene.shield("shade", bounds)
                        scene.item("save", box, "Save", role = Role.MENU_ITEM) {}
                    }
                }
                override fun key(event: Key): Boolean { events += event.name; return true }
            }
        }
        val surface = host.surface
        surface.enableSemantics()
        fun paint() = host.paint(TestCanvas(), bounds, 1.0, false)
        paint()
        val title = surface.semantics.nodes.single()
        assertTrue(surface.perform(title.serial, Act.FOCUS))
        assertSame(field, surface.editing)
        popup = true
        paint()
        assertNull(surface.editing)
        assertEquals("save", surface.semantics.nodes.single().info.id)
        assertFalse(surface.perform(title.serial, Act.SET_TEXT, "late"))
        assertTrue(surface.key(Key("tab")))
        assertNull(surface.editing)
        assertEquals(listOf("end", "tab"), events)
    }

    @Test fun fieldReplacementAndCompositionProtectTheCurrentEditor() {
        view.enableSemantics()
        fun title() = TextField("title", "Title", onEnd = { events += "end" }) { events += it }
        val first = title()
        val next = title()
        frame { view.field(this, first, box, style) }
        val old = node("title")
        frame { view.field(this, next, box, style) }
        val active = node("title")
        assertNotEquals(old.serial, active.serial)
        assertFalse(view.perform(old.serial, Act.SET_TEXT, "wrong"))
        assertTrue(view.perform(active.serial, Act.SET_TEXT, "one\r\ntwo"))
        assertEquals("one two", next.text)
        assertEquals(listOf("one two", "end"), events)
        frame { view.field(this, next, box, style) }
        assertTrue(view.perform(active.serial, Act.FOCUS))
        frame {
            view.field(this, next, box, style)
            item("done", box.translate(0.0, 40.0), "Done", role = Role.BUTTON) { events += "submit" }
        }
        val done = node("done").serial
        assertTrue(node("title").info.nativeEditor)
        assertFalse(view.perform(active.serial, Act.SET_TEXT, "ignored"))
        native = "confirmed"
        composing = true
        assertFalse(view.perform(done, Act.PRESS))
        assertFalse(view.key(Key("escape")))
        assertSame(next, view.editing)
        composing = false
        assertTrue(view.perform(done, Act.PRESS))
        assertEquals(listOf("confirmed", "end", "activate", "submit"), events.takeLast(4))
    }

    @Test fun focusOnTheSubmitButtonDoesNotEndTheEditUntilTheButtonIsPressed() {
        val title = TextField("title", "Title", onEnd = { events += "end" }, onSubmit = { events += "submit" })
        view.enableSemantics()
        fun draw() = frame {
            view.field(this, title, box, style)
            if (view.focused === title) item("done", box.translate(0.0, 40.0), "Done", role = Role.BUTTON) { title.onSubmit() }
        }
        view.focus(title)
        draw()
        val done = node("done").serial
        assertTrue(view.perform(done, Act.FOCUS))
        draw()
        assertSame(title, view.editing)
        assertEquals(done, view.semantics.focus)
        assertEquals(listOf("done"), view.semantics.nodes.filter { it.info.focused }.map { it.info.id })
        assertTrue(view.perform(done, Act.PRESS))
        assertEquals(listOf("end", "activate", "submit"), events)
    }

    @Test fun aPendingEditorHasOnlyOneOwnerOnItsFirstFrame() {
        val title = TextField("note", "Title")
        view.enableSemantics()
        view.focus(title)
        assertNull(view.editing)
        frame { view.field(this, title, box, style) }
        assertSame(title, view.editing)
        assertTrue(node("note").info.nativeEditor)
        assertFalse(view.perform(node("note").serial, Act.SET_TEXT, "duplicate input"))
    }

    @Test fun aRemovedSceneRetiresItsControlsAndClosingInPaintCannotPublishAgain() {
        view.enableSemantics()
        frame { hit("old", box) { fail() } }
        val id = node("old").serial
        view.frame(1.0) { _, _, _ -> }
        assertTrue(view.semantics.nodes.isEmpty())
        assertFalse(view.perform(id, Act.PRESS))
        frame {
            hit("gone", box) { fail() }
            view.close()
        }
        assertTrue(view.semantics.nodes.isEmpty())
        assertEquals(listOf("detach"), events)
    }

    @Test fun passwordsNeverEnterCanvasTextOrPublishedValuesAndReadOnlyFieldsCannotChange() {
        assertFailsWith<IllegalArgumentException> { TextField("bad", "Bad", multiline = true, password = true) }
        val password = TextField("secret", "Secret", "do not expose", password = true)
        val locked = TextField("number", "Number", "1234", readOnly = true)
        val win = Window(options, peer) { host ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    host.field(scene, password, box)
                    host.field(scene, locked, box.translate(0.0, 40.0))
                }
            }
        }
        val canvas = TestCanvas()
        win.surface.enableSemantics()
        win.paint(canvas, bounds, 1.0, false)
        val (secure, number) = win.surface.semantics.nodes
        assertTrue(secure.info.password)
        assertNull(secure.info.value)
        assertTrue(canvas.labels.first().all { it == '•' })
        assertFalse(win.surface.semantics.toString().contains(password.text))
        assertEquals("1234", number.info.value)
        assertFalse(win.surface.perform(number.serial, Act.SET_TEXT, "bad"))
        assertTrue(win.surface.perform(number.serial, Act.FOCUS))
        native = "bad"
        win.finishText()
        assertEquals("1234", locked.text)
    }

    @Test fun f6TraversesEnabledButtonsWhileTabNormallyMovesBetweenTextFields() {
        val field = TextField("title", "Title")
        val host = Window(options, peer) { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    win.field(scene, field, box)
                    scene.item("one", box.translate(0.0, 40.0), "One", role = Role.BUTTON) { events += "one" }
                    scene.item("no", box.translate(0.0, 80.0), "No", role = Role.BUTTON, enabled = false) { fail() }
                    scene.item("two", box.translate(0.0, 120.0), "Two", role = Role.BUTTON) { events += "two" }
                }
            }
        }
        val keys = host.surface
        host.paint(TestCanvas(), bounds, 1.0, false)
        assertTrue(keys.key(Key("tab")))
        assertSame(field, keys.editing)
        assertTrue(keys.key(Key("f6")))
        assertNull(keys.editing)
        assertTrue(keys.key(Key("tab", shift = true)))
        assertTrue(keys.key(Key("space")))
        assertEquals(listOf("two"), events)
        assertTrue(keys.key(Key("escape")))
        assertTrue(keys.key(Key("tab")))
        assertSame(field, keys.editing)
    }

    @Test fun documentCommandsFollowTheTabOnReorderAndNeverJumpToItsReplacement() {
        var tabs = listOf(TabItem("a", "Draft"), TabItem("b", "Draft"), TabItem("c", "Draft"))
        var width = 460.0
        val window = Window(options, peer) { win ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    val bar = Rect(5.0, 4.0, width, 32.0)
                    val strip = TabStrip(bar, tabs, "b")
                    scene.describe(ControlInfo("tabs", bar, "Documents", Role.LIST))
                    for (slot in strip.visible) {
                        val item = slot.item
                        scene.item("select/${item.id}", slot.bounds, item.title, slot.selected, parent = "tabs",
                            subject = item.id, count = tabs.size, index = tabs.indexOf(item)) {
                            events += "select ${item.id}"
                        }
                        slot.close?.let {
                            scene.item("close/${item.id}", it, "Close ${item.title}", role = Role.BUTTON, subject = item.id) {
                                tabs = tabs.filterNot { tab -> tab.id == item.id }
                                events += "close ${item.id}"
                                win.invalidate()
                            }
                        }
                    }
                    strip.overflow?.let { scene.item("list", it, "All", role = Role.BUTTON) { events += "list" } }
                }
            }
        }
        val keys = window.surface
        fun paint() = window.paint(TestCanvas(), bounds, 1.0, false)
        fun send(name: String, reverse: Boolean = false) = assertTrue(keys.key(Key(name, shift = reverse)))
        paint()
        send("f6")
        send("tab")
        paint()
        val close = keys.semantics.nodes.single { it.info.focused }
        assertEquals("close/a", close.info.id)
        tabs = listOf(tabs[2], tabs[1], tabs[0].copy(title = "Changed"))
        paint()
        assertEquals(close.serial, keys.semantics.focus)
        assertEquals("Close Changed", keys.semantics.nodes.single { it.info.focused }.info.name)
        send("enter")
        send("space") // The layout is dirty. No button has inherited the closed tab's focus.
        assertEquals(listOf("close a"), events)
        assertFalse(keys.perform(close.serial, Act.PRESS))
        send("tab")
        paint()
        val old = keys.semantics.nodes.single { it.info.focused }
        assertEquals("select/c", old.info.id)
        width = 112.0
        paint()
        assertNull(keys.semantics.focus)
        assertFalse(keys.perform(old.serial, Act.PRESS))
        val current = keys.semantics.nodes.single { it.info.selected }
        assertEquals("select/b", current.info.id)
        assertEquals(1, current.info.index)
        assertEquals(2, current.info.count)
        assertEquals(keys.semantics.nodes.first().serial, current.parent)
        send("tab", reverse = true)
        send("space")
        width = 24.0
        paint()
        assertEquals("list", keys.semantics.nodes.single { it.info.focused }.info.id)
        width = 460.0
        paint()
        assertNull(keys.semantics.focus)
        send("enter")
        send("escape")
        assertEquals(listOf("close a", "list"), events)
        assertFalse(keys.perform(old.serial, Act.PRESS))
        keys.close()
    }

    @Test fun listNavigationAfterF6DoesNotActivateThePreviouslyFocusedRow() {
        val list = ListViewport()
        var selected = 0
        val host = Window(options, peer) { win ->
            object : WindowContent {
                fun row(index: Int) = ListRow("row-$index", "Row $index") {
                    selected = index
                    win.invalidate()
                }
                override fun paint(scene: Scene, bounds: Rect) {
                    scene.item("new", box, "New", role = Role.BUTTON) { fail() }
                    list.layout(scene, "notes", "Notes", box.translate(0.0, 40.0).copy(h = 140.0),
                        3, 32.0, selected, ::row, win::invalidate) { _, _, _ -> }
                }
                override fun key(event: Key) = list.key(event, 3, 32.0, selected, ::row)
            }
        }
        fun key(name: String) {
            assertTrue(host.surface.key(Key(name)))
            host.paint(TestCanvas(), bounds, 1.0, false)
        }
        host.paint(TestCanvas(), bounds, 1.0, false)
        key("f6")
        key("tab")
        assertEquals("row-0", host.surface.semantics.nodes.single { it.info.focused }.info.id)
        key("down")
        assertEquals(1, selected)
        key("enter")
        assertEquals(1, selected)
    }

    @Test fun aTranslatedPanelReplacesTheHostAndItsOldProvidersExpireOnDismissal() {
        view.enableSemantics()
        val panel = Controls {}
        fun document() = frame { item("close", box, "Document", role = Role.BUTTON) { fail() } }
        document()
        val doc = node("close").serial
        view.cover(bounds)
        assertTrue(view.semantics.nodes.isEmpty())
        view.overlay(panel, box.topLeft)
        val scene = panel.scene(TestCanvas(), palette, 1.0)
        panel.describe(scene, bounds) { scene.item("close", box, "Help", role = Role.BUTTON) { events += "dismiss" } }
        view.overlay(panel, box.topLeft)
        val help = node("close")
        assertEquals(box.translate(box.x, box.y), help.info.at)
        assertFalse(view.perform(doc, Act.PRESS))
        assertTrue(view.perform(help.serial, Act.PRESS))
        assertEquals(listOf("dismiss"), events)
        view.overlay(null)
        view.cover(null)
        document()
        assertNotEquals(doc, node("close").serial)
        assertFalse(view.perform(help.serial, Act.PRESS))
    }
}
