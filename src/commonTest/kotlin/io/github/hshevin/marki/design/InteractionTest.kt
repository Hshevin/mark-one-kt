package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class InteractionTest {
    private val canvas = MeasuredCanvas()
    private var token = 0
    private var starts = 0
    private var selections = 0
    private var lastStyle: FieldStyle? = null
    private val peer = object : WindowPeer {
        override val layoutCanvas = canvas
        override fun copy(text: String) = false
        override fun paste(): String? = null
        override fun chooseFile(title: String): String? = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() {}
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            this@InteractionTest.token = token
            starts++
            lastStyle = style
            return true
        }
        override fun place(box: Rect, style: FieldStyle) { lastStyle = style }
        override fun selectAllText() { selections++ }
        override fun endEdit(): String? = null
    }
    private val design = DesignSystem()
    private var checked = false
    private var subject = "one"
    private val runs = mutableListOf<String>()
    private val search = TextField("search", "Search") { runs += it }
    private val win = Window(design.options("tests.design", "Design"), peer) { window ->
        design.content(window) {
            toolbar {
                iconButton("back", Icon.BACK, "Back", subject = subject) { runs += subject }
                title("title", "Contacts")
                spacer()
                searchField(search)
                button("disabled", "Save", enabled = false) { fail() }
                menuButton("menu", "Actions") {
                    listOf(MenuEntry("stop", "Stop", enabled = false) { fail() },
                        MenuEntry("go", "Go") { runs += "go" })
                }
            }
            settingsPanel("options", "Behavior") {
                switch("online", "Online", checked) { checked = it }
            }
        }
    }
    private val surface get() = win.surface
    private fun draw(width: Double = 760.0, scale: Double = 1.0, systemDark: Boolean = false) =
        win.paint(canvas, Rect(0.0, 0.0, width, 400.0), scale, systemDark)
    private fun item(id: String) = surface.semantics.nodes.single { it.info.id == id }
    private fun click(id: String) {
        val at = surface.targets.single { it.id == id }.at.center
        surface.press(at)
        surface.release(at)
    }

    @AfterTest fun close() = win.closed()

    @Test fun repeatedFindSelectsTheSameSearchEditorAndOrdinaryFocusLeavesItsSelectionAlone() {
        val find = Window(options, peer) { window ->
            val state = UiState(window)
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) =
                    state.paint(scene, bounds, design.theme(false)) { searchField(search) }
                override fun key(event: Key): Boolean {
                    if (!event.command || event.name != "f") return state.key(event)
                    window.focus(search, selectAll = true)
                    return true
                }
                override fun closed() = state.clear()
            }
        }
        try {
            val bounds = Rect(0.0, 0.0, 400.0, 120.0)
            find.paint(canvas, bounds, 1.0, false)
            assertTrue(find.surface.key(Key("f", command = true)))
            assertTrue(assertNotNull(lastStyle).selectAll)
            find.surface.changed(token, "文本")
            find.paint(canvas, bounds, 2.0, true)
            find.focus(search)
            assertEquals(0, selections)
            assertTrue(find.surface.key(Key("f", command = true, control = true)))
            assertEquals(1, selections)
            assertEquals(1, starts)
            assertEquals("文本", search.text)
            assertSame(search, find.surface.editing)
        } finally { find.closed() }
    }

    @Test fun focusFeedbackUsesTheLiveSerialAndNeverResurrectsPreviousFocus() {
        var enabled = true
        var visible = true
        var modal = false
        var duringPaint: String? = null
        val host = Window(design.options("focus", "Focus"), peer) { window ->
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    duringPaint = window.surface.focusedControlId
                    if (visible) scene.item("first", Rect(0.0, 0.0, 90.0, 36.0), "First", role = Role.BUTTON, enabled = enabled) {}
                    scene.item("second", Rect(100.0, 0.0, 90.0, 36.0), "Second", role = Role.BUTTON) {}
                    if (modal) {
                        scene.modal()
                        scene.item("close", Rect(8.0, 8.0, 90.0, 36.0), "Close", role = Role.BUTTON) {}
                    }
                }
            }
        }
        val access = host.surface
        fun paint() = host.paint(canvas, Rect(0.0, 0.0, 400.0, 300.0), 1.0, false)
        fun focusFirst() {
            val first = access.semantics.nodes.single { it.info.id == "first" }
            assertTrue(access.perform(first.serial, Act.FOCUS))
            assertEquals("first", access.focusedControlId)
        }
        try {
            paint()
            assertNull(access.focusedControlId)
            assertSame(Semantics.EMPTY, access.semantics)
            assertTrue(access.key(Key("f6")))
            assertEquals("first", access.focusedControlId)
            paint()
            assertEquals("first", duringPaint)
            repeat(3) { assertTrue(access.key(Key("tab"))) }
            assertEquals("second", access.focusedControlId)
            paint()
            assertEquals("second", duringPaint)
            assertTrue(access.key(Key("escape")))
            assertNull(access.focusedControlId)
            paint()
            focusFirst()
            access.press(Pt(5.0, 5.0))
            assertNull(access.focusedControlId)
            access.cancelPointer()
            focusFirst()
            access.blur()
            assertNull(access.focusedControlId)
            focusFirst()
            access.cover(Rect(0.0, 0.0, 20.0, 20.0))
            assertNull(access.focusedControlId)
            access.cover(null)
            paint()
            focusFirst()
            enabled = false
            paint()
            assertNull(access.focusedControlId)
            enabled = true
            paint()
            focusFirst()
            visible = false
            paint()
            assertNull(access.focusedControlId)
            visible = true
            paint()
            focusFirst()
            modal = true
            paint()
            assertNull(access.focusedControlId)
        } finally { host.closed() }
    }

    @Test fun pointerCancelAndChangingSubjectsRetireActionsIncludingReaderSerials() {
        draw()
        assertTrue(surface.semantics.nodes.isEmpty())
        surface.enableSemantics()
        draw()
        val before = item("back")
        assertEquals("Back", before.info.name)
        assertEquals(Role.BUTTON, before.info.role)
        assertEquals(emptySet(), item("disabled").info.acts)
        assertTrue(surface.targets.none { it.id == "disabled" })
        surface.press(before.info.at.center)
        assertTrue(surface.key(Key("escape")))
        surface.release(before.info.at.center)
        surface.press(before.info.at.center)
        subject = "two"
        win.invalidate()
        surface.release(before.info.at.center)
        assertFalse(surface.perform(before.serial, Act.PRESS))
        assertTrue(runs.isEmpty())
        click("back")
        assertEquals(listOf("two"), runs)
    }

    @Test fun keyboardAndScreenReaderUseTheSameSwitchAndNativeSearchField() {
        draw()
        assertTrue(surface.key(Key("f6")))
        draw()
        assertTrue(item("back").info.focused)
        assertTrue(surface.key(Key("tab")))
        draw()
        assertTrue(item("menu").info.focused)
        assertTrue(surface.key(Key("tab")))
        draw()
        assertTrue(item("online").info.focused)
        assertEquals(Role.CHECK_BOX, item("online").info.role)
        assertTrue(surface.key(Key("space")))
        draw()
        assertTrue(checked)
        assertTrue(item("online").info.selected)
        assertTrue(surface.perform(item("online").serial, Act.PRESS))
        assertFalse(checked)
        draw()
        assertTrue(surface.perform(item("search").serial, Act.SET_TEXT, "one\nline"))
        assertEquals("one line", search.text)
        assertTrue(surface.perform(item("search").serial, Act.FOCUS))
        surface.changed(token, "中文")
        assertEquals("中文", search.text)
        assertFalse(surface.key(Key("enter"), composing = true))
        assertSame(search, surface.editing)
        draw(330.0, 2.0, systemDark = true)
        assertTrue(lastStyle!!.dark)
        assertEquals(1, starts)
        assertTrue(item("search").info.nativeEditor)
        win.appearance = Appearance.LIGHT
        draw(660.0, 1.25, systemDark = true)
        assertFalse(lastStyle!!.dark)
        assertEquals(1, starts)
        assertTrue(surface.key(Key("escape")))
        assertNull(surface.editing)
    }

    @Test fun modalMenuOwnsTheTreeAndKeyboardUntilClosed() {
        surface.enableSemantics()
        draw()
        click("search")
        assertSame(search, surface.editing)
        click("menu")
        draw()
        assertNull(surface.editing)
        assertTrue(surface.semantics.nodes.none { it.info.id == "search" })
        assertEquals(Role.MENU, item("menu.menu").info.role)
        assertTrue(surface.key(Key("down")))
        draw()
        assertTrue(item("go").info.focused)
        assertTrue(surface.key(Key("enter")))
        draw()
        assertEquals(listOf("go"), runs)
        assertEquals(Role.FIELD, item("search").info.role)
        click("menu")
        draw()
        surface.blur()
        draw()
        assertTrue(surface.semantics.nodes.none { it.info.role == Role.MENU })
    }

    @Test fun consecutiveArrowKeysUseFreshRowsEvenBeforeTheNextPaint() {
        var selected = 0
        val host = Window(design.options("list", "List"), peer) { window ->
            design.content(window) {
                list("list", "List", 20, selected) { i -> ListRow("row-$i", "Item $i") { selected = i } }
            }
        }
        try {
            host.paint(canvas, Rect(0.0, 0.0, 500.0, 400.0), 1.0, false)
            repeat(7) { assertTrue(host.surface.key(Key("down"))) }
            assertEquals(7, selected)
        } finally { host.closed() }
    }

    @Test fun embeddedListIsVirtualAndReaderCanRevealItsNeighbor() {
        val state = UiState(surface)
        var selected = 0
        var queries = 0
        val area = Rect(80.0, 20.0, 260.0, 128.0)
        fun frame() = surface.frame(1.0) { targets, hover, pressed ->
            val scene = Scene(canvas, Scheme.light.colors(), 1.0, targets, hover, pressed)
            surface.describe(scene, area) {
                state.paint(scene, area, Theme(false)) {
                    list("items", "Items", 10000, selected, size = Size(height = 126.0)) { i ->
                        queries++
                        ListRow("line-$i", "Line $i", enabled = i != 1) { selected = i }
                    }
                }
            }
        }
        surface.enableSemantics()
        frame()
        assertTrue(queries in 3..5)
        assertEquals(10000, item("items").info.count)
        assertTrue(item("line-3").info.offscreen)
        assertTrue(surface.perform(item("line-3").serial, Act.REVEAL))
        frame()
        assertFalse(item("line-3").info.offscreen)
        assertTrue(state.key(Key("down")))
        assertEquals(2, selected)
        state.wheel(Pt(130.0, 60.0), 0.0, 420.0, false)
        frame()
        assertTrue(surface.semantics.nodes.none { it.info.id == "line-0" })
        assertTrue(state.key(Key("end")))
        frame()
        assertTrue(item("line-9999").info.selected)
        state.clear()
        assertFalse(state.key(Key("down")))
    }
}
