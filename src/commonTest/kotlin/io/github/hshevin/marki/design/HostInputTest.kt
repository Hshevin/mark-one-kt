package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

/** Run the same input sequences with an input-only layout and a borrowed display callback. */
class HostInputTest {
    private enum class Driver { LAYOUT, FRAME, DEFER }
    private class Host(val driver: Driver) : AutoCloseable, SurfaceContent {
        var composing = false
        var paints = 0
        var contexts = 0
        var shortcuts = 0
        var intercept: ((Key) -> Boolean)? = null
        var editor = 0
        var body: Ui.() -> Unit = {}
        val theme = Theme(false)
        val area = Rect(0.0, 0.0, 420.0, 300.0)
        val surface = Surface(object : SurfacePeer {
            override fun redraw() {}
            override val composing get() = this@Host.composing
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
                editor = token
                return true
            }
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
            override fun copy(text: String) = false
        }, this)
        val ui = UiState(surface, animate = false)
        init {
            when (driver) {
                Driver.LAYOUT -> surface.relayout = { surface.layout { h, o, p -> render(h, o, p, true) } }
                Driver.FRAME -> surface.refreshForInput = ::draw
                Driver.DEFER -> Unit
            }
        }
        override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = ui.wheel(at, dx, dy, zoom)
        override fun key(event: Key): Boolean {
            if (intercept?.invoke(event) == true) return true
            if (event.command && event.name == "s") {
                shortcuts++
                return true
            }
            return ui.key(event)
        }
        override fun fieldKey(field: TextField, event: Key) = ui.fieldKey(field, event)
        override fun context(at: Pt, hit: Hit?): Boolean { contexts++; return true }
        fun draw() = surface.frame(1.25) { h, o, p -> render(h, o, p, false) }
        private fun render(h: MutableList<Hit>, o: String?, p: String?, layout: Boolean) {
            paints++
            val scene = Scene(MeasuredCanvas(), theme.palette, 1.25, h, o, p)
            scene.layoutOnly = layout
            surface.describe(scene, area) { ui.paint(scene, area, theme, body = body) }
        }
        fun point(id: String) = surface.targets.single { it.id == id }.at.center
        fun serial(id: String) = surface.semantics.nodes.single { it.info.id == id }.serial
        override fun close() { ui.clear(); surface.close() }
    }

    @Test fun textAreaLeavesWheelToParentAndEnterToTheEditor() = Host(Driver.LAYOUT).use { h ->
        var submits = 0
        val message = TextField("message", "Message", multiline = true, onSubmit = { submits++ })
        val next = TextField("next", "Next")
        h.body = {
            textArea(message)
            textField(next)
            repeat(20) { text("row.$it", "Row") }
        }
        h.surface.enableSemantics()
        h.draw()
        val surface = h.surface
        val info = surface.semantics.nodes.single { it.info.id == message.id }.info
        assertTrue(info.multiline)
        assertEquals(message.label, info.name)
        surface.wheel(h.point(message.id), 0.0, 8.0)
        assertTrue(h.ui.scroll.offset > 0)
        h.draw()
        fun click() {
            h.draw()
            val point = h.point(message.id)
            surface.press(point)
            surface.release(point)
            assertSame(message, surface.editing)
        }
        click()
        assertFalse(surface.key(Key("enter")))
        assertTrue(surface.key(Key("enter", command = true)))
        assertEquals(1, submits)
        click()
        assertTrue(surface.key(Key("tab")))
        assertSame(next, surface.editing)
        click()
        assertTrue(surface.key(Key("escape")))
        assertNull(surface.editing)
        assertEquals(1, submits)
    }

    @Test fun inputLayoutRegistersControlsWithoutCallingPainters() = Host(Driver.LAYOUT).use { h ->
        var paints = 0
        val tint = stateOf(Rgba(0, 0, 0))
        var custom = 0
        var presses = 0
        val field = TextField("name", "Name")
        h.surface.keyboardNavigation = true
        h.body = {
            control("choose", "Choose", measure = { ControlSize(100.0, 40.0) },
                onPress = { presses++ }) { paints++; fill(bounds, tint.value) }
            textField(field)
            custom("canvas", Size(height = 40.0)) { at ->
                custom++
                item("inside", at, "Inside", role = Role.BUTTON) {}
            }
        }
        h.draw()
        val nodes = h.surface.semantics.nodes
        val hits = h.surface.targets.map { it.id to it.at }
        h.surface.invalidate()
        assertTrue(h.surface.refreshActions())
        assertEquals(1, paints)
        assertEquals(1, tint.observerCount)
        assertEquals(2, custom)
        assertEquals(nodes, h.surface.semantics.nodes)
        assertEquals(hits, h.surface.targets.map { it.id to it.at })
        assertTrue(h.surface.declares(field))
        assertTrue(h.surface.perform(h.serial("choose"), Act.PRESS))
        assertEquals(1, presses)
    }

    private fun all(block: Host.() -> Unit) {
        for (driver in Driver.entries) Host(driver).use { it.block() }
    }

    @Test fun consecutiveArrowsDoNotWaitForAnExtraDisplayFrame() = all {
        val selected = stateOf(0)
        body = { list("rows", "Rows", 9, selected.value) { i -> ListRow("r$i", "Row $i") { selected.value = i } } }
        draw()
        repeat(3) { assertTrue(surface.key(Key("down"))) }
        assertEquals(if (driver == Driver.DEFER) 1 else 3, selected.value, driver.name)
        draw()
        assertTrue(surface.key(Key("down")))
        assertEquals(if (driver == Driver.DEFER) 2 else 4, selected.value)
    }

    @Test fun releaseAfterAnUnrelatedTickUsesOnlyTheCurrentCallback() = all {
        val events = mutableListOf<Int>()
        val tick = stateOf(0)
        val subject = stateOf("original")
        body = {
            val now = tick.value
            text("time", "Clock $now")
            button("pick", "Pick", subject = subject.value) { events += now }
        }
        draw()
        val at = point("pick")
        surface.press(at)
        tick.value++
        surface.release(at)
        val expected = if (driver == Driver.DEFER) emptyList() else listOf(1)
        assertEquals(expected, events, driver.name)
        draw()
        surface.press(at)
        subject.value = "replacement"
        surface.release(at)
        assertEquals(expected, events)
        assertFalse(surface.pressed)
    }

    @Test fun contextMenuAndReaderUseTheFreshFrameWithoutStaleActions() = all {
        val target = stateOf("old")
        val value = stateOf(0)
        val actions = mutableListOf<Int>()
        body = {
            val version = value.value
            button("pick", "Pick", subject = target.value) { actions += version }
        }
        surface.enableSemantics()
        draw()
        val at = Pt(8.0, 222.0)
        assertTrue(surface.context(at))
        surface.invalidate()
        assertEquals(driver != Driver.DEFER, surface.context(at), driver.name)
        draw()
        val original = serial("pick")
        value.value = 1
        assertTrue(surface.perform(original, Act.PRESS))
        val expected = if (driver == Driver.DEFER) emptyList() else listOf(1)
        assertEquals(expected, actions)
        surface.cancelPointer()
        draw()
        target.value = "new"
        if (driver != Driver.DEFER) assertFalse(surface.perform(original, Act.PRESS))
        draw()
        assertFalse(surface.perform(original, Act.PRESS))
        assertEquals(expected, actions)
    }

    @Test fun escapeAfterAMenuSelectionCancelsNewWorkWithoutReplayingAnActivation() {
        for (mode in listOf(Driver.LAYOUT, Driver.FRAME)) {
            for (key in listOf("escape", "enter", "space", "f2")) Host(mode).use { h ->
                var busy = false
                val calls = mutableListOf<String>()
                h.body = {
                    menuButton("menu", "Choose") {
                        listOf(MenuEntry("start", "Start") { busy = true })
                    }
                }
                h.intercept = { event ->
                    if (busy) {
                        calls += event.name
                        if (event.name == "escape") busy = false
                    }
                    busy || event.name == "escape"
                }
                fun click(id: String) {
                    val at = h.point(id)
                    h.surface.press(at)
                    h.surface.release(at)
                }
                h.draw()
                click("menu")
                h.draw()
                click("start")
                assertTrue(busy)
                assertFalse(h.ui.menuOpen)
                // No intervening drawing. The previous frame still had a modal.
                assertTrue(h.surface.key(Key(key)))
                assertEquals(key != "escape", busy, "$mode $key")
                assertEquals(if (key == "escape") listOf("escape") else emptyList(), calls)
            }
        }
    }

    @Test fun aMenuButtonCanHandOffToAnIndependentMenuAcrossAllLayoutDrivers() = all {
        var selected = 0
        val next = listOf(MenuEntry("apply", "Apply") { selected++ })
        body = {
            menuButton("options", "Options") {
                listOf(MenuEntry("more", "More") {
                    assertTrue(ui.showMenu("next", "Next", Rect(18.0, 14.0, 0.0, 0.0), next))
                })
            }
        }
        draw()
        surface.press(point("options"))
        surface.release(point("options"))
        draw()
        for (key in listOf("home", "enter", "home", "enter")) assertTrue(surface.key(Key(key)), "$driver $key")
        assertEquals(1, selected, driver.name)
        assertFalse(ui.menuOpen)
    }

    @Test fun keyboardNavigationIsOptInAndLeavesHostShortcutsAndCompositionAlone() = all {
        val chosen = mutableListOf<String>()
        body = {
            button("a", "A") { chosen += "a" }
            button("b", "B", enabled = false) { fail("disabled") }
            button("c", "C") { chosen += "c" }
        }
        draw()
        assertEquals(driver == Driver.LAYOUT, surface.keyboardNavigation)
        surface.keyboardNavigation = false
        assertFalse(surface.key(Key("f6")))
        assertFalse(surface.key(Key("tab")))
        assertTrue(surface.key(Key("s", command = true)))
        assertEquals(1, shortcuts)
        surface.keyboardNavigation = true
        if (driver == Driver.DEFER) draw()
        composing = true
        assertFalse(surface.key(Key("f6")))
        assertFalse(surface.key(Key("tab")))
        composing = false
        assertTrue(surface.key(Key("f6")), driver.name)
        draw()
        assertEquals("a", surface.focusedControlId)
        assertTrue(surface.key(Key("tab")))
        draw()
        assertEquals("c", surface.focusedControlId)
        assertTrue(surface.key(Key("enter")))
        assertEquals(listOf("c"), chosen)
        surface.keyboardNavigation = false
        draw()
        assertNull(surface.focusedControlId)
        assertFalse(surface.key(Key("tab")))
    }

    @Test fun aReplacedButtonNeverAcceptsADownFromThePreviousLayout() = all {
        val subject = stateOf("one")
        val log = mutableListOf<String>()
        body = {
            val value = subject.value
            button("item", value, subject = value) { log += value }
        }
        draw()
        val at = point("item")
        subject.value = "two"
        surface.press(at)
        draw()
        surface.release(at)
        assertTrue(log.isEmpty(), driver.name)
        surface.press(at)
        surface.release(at)
        assertEquals(listOf("two"), log)
    }

    @Test fun aFieldReplacedDuringPointerCaptureDoesNotReceiveTheRelease() = all {
        val field = stateOf(TextField("input", "Name"))
        body = { textField(field.value) }
        draw()
        val point = point("input")
        surface.press(point)
        field.value = TextField("input", "Name")
        draw()
        surface.release(point)
        assertNull(surface.focused, driver.name)
    }

    @Test fun compositionAllowsPureRemeasurementButNeverBorrowsAnEmbeddedCanvas() = all {
        val field = TextField("name", "Name")
        val clock = stateOf(0)
        val actions = mutableListOf<Int>()
        body = {
            val value = clock.value
            textField(field)
            button("go", "Apply") { actions += value }
            text("status", "Clock $value")
            text("more", "Details", size = Size(height = 640.0))
        }
        draw()
        surface.focus(field)
        draw()
        val at = point("go")
        composing = true
        clock.value++
        val before = paints
        surface.wheel(at, 0.0, 12.5)
        assertEquals(if (driver == Driver.LAYOUT) 12.5 else 0.0, ui.scroll.offset)
        if (driver != Driver.LAYOUT) assertEquals(before, paints)
        ui.scroll.scrollTo(0.0)
        draw()
        surface.press(at)
        clock.value++
        val pressed = paints
        assertFalse(surface.context(at))
        assertFalse(surface.key(Key("enter")))
        assertEquals(pressed, paints)
        surface.release(at)
        if (driver == Driver.LAYOUT) assertEquals(listOf(2), actions)
        else {
            assertEquals(pressed, paints)
            assertSame(field, surface.editing)
            assertTrue(actions.isEmpty())
        }
        composing = false
    }

    @Test fun aCommandCannotTargetAReplacementWithTheSameRowId() = all {
        val target = stateOf("before")
        val chosen = mutableListOf<String>()
        body = {
            val now = target.value
            list("items", "Values", 1, 0) {
                ListRow("same", "Value", subject = now) { chosen += now }
            }
        }
        draw()
        target.value = "after"
        assertTrue(surface.key(Key("space")))
        assertTrue(chosen.isEmpty(), driver.name)
        draw()
        assertTrue(surface.key(Key("space")))
        assertEquals(listOf("after"), chosen)
    }

    @Test fun aKeyboardSelectionIsTheExpectedTargetOfTheNextCommand() = all {
        val chosen = mutableListOf<Int>()
        val selected = stateOf(0)
        body = {
            list("items", "Values", 42, selected.value, Size(height = 80.0)) { i ->
                ListRow("row$i", "Row $i") { selected.value = i; chosen += i }
            }
        }
        draw()
        assertTrue(surface.key(Key("end")))
        if (driver == Driver.DEFER) draw()
        assertTrue(surface.key(Key("enter")))
        assertEquals(listOf(41, 41), chosen)
    }

    @Test fun aFieldRemovedDuringSynchronousRefreshCannotSubmitItsReplacement() = all {
        val log = mutableListOf<String>()
        val first = TextField("value", "Name", onSubmit = { log += "first" })
        val second = TextField("value", "Name", onSubmit = { log += "second" })
        val current = stateOf(first)
        body = { textField(current.value) }
        draw()
        surface.focus(first)
        draw()
        current.value = second
        assertTrue(surface.key(Key("enter")))
        draw()
        assertTrue(log.isEmpty())
        surface.focus(second)
        draw()
        assertTrue(surface.key(Key("enter")))
        assertEquals(listOf("second"), log)
    }

    @Test fun endingAnEditCannotPressAnActionThatWasRemovedOrReplaced() = all {
        for (reader in listOf(false, true)) {
            val target = stateOf("old")
            val field = TextField("edit", "Name", onEnd = { target.value = "replacement" })
            val log = mutableListOf<String>()
            body = {
                val key = target.value
                textField(field)
                button("save", "Save", subject = key) { log += key }
            }
            surface.enableSemantics()
            draw()
            surface.focus(field)
            draw()
            val pos = point("save")
            if (reader) surface.perform(serial("save"), Act.PRESS)
            else {
                surface.press(pos)
                surface.release(pos)
            }
            assertEquals("replacement", target.value)
            assertTrue(log.isEmpty(), "$driver reader=$reader ran $log")
            draw()
            surface.press(pos)
            surface.release(pos)
            assertEquals(listOf("replacement"), log)
        }
    }

    @Test fun aFailedOrReentrantRefreshCannotDispatchOldWork() = Host(Driver.FRAME).use { host ->
        with(host) {
            var calls = 0
            body = {
                list("items", "Items", 5, 1) { i -> ListRow("item$i", "Item $i") { fail("stale key") } }
            }
            draw()
            surface.refreshForInput = {
                calls++
                assertFalse(surface.context(Pt(4.0, 4.0)))
                assertFalse(surface.key(Key("enter")))
                surface.wheel(Pt(4.0, 4.0), 0.0, 12.0)
                draw()
                surface.invalidate()
            }
            surface.invalidate()
            assertTrue(surface.key(Key("enter")))
            assertEquals(1, calls)
            surface.refreshForInput = {
                calls++
                draw()
                surface.refreshForInput = null
            }
            assertFalse(surface.context(Pt(20.0, 22.0)))
            assertEquals(2, calls)
            assertEquals(0, contexts)
        }
    }

    @Test fun wheelRefreshesTheWholeClipAndNeverUsesRemovedControls() = all {
        val height = stateOf(160.0)
        surface.enableSemantics()
        body = {
            val h = height.value
            layout("crop", LayoutPolicy { m ->
                m.measure(0, m.width)
                LayoutResult(h) { place(0, 0.0, 0.0) }
            }) {
                list("items", "Choices", 80, size = Size(height = 160.0)) { ListRow("v$it", "Value $it") {} }
            }
            text("end", "End", size = Size(height = 500.0))
        }
        draw()
        height.value = 50.0
        surface.wheel(Pt(56.0, 82.0), 0.0, 24.5)
        assertEquals(if (driver == Driver.DEFER) 0.0 else 24.5, ui.scroll.offset)
        ui.scroll.scrollTo(0.0)
        draw()
        assertEquals(0.0, surface.semantics.nodes.single { it.info.id == "items-scroll" }.info.range!!.current)
    }
}
