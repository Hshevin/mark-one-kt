package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class CollectionKeyboardTest {
    private class Step(override val ownerId: String, val id: String) : FocusDestination

    @Test fun anotherProviderCanMoveFocusWithoutCollectionMetadata() {
        Page(Mode.EMBEDDED).use { page ->
            val actions = mutableListOf<String>()
            val provider = object : FocusTarget {
                override fun move(event: Key, from: SemanticNode?, destination: FocusDestination?): Boolean {
                    if (event.name != "right" || from?.info?.id != "back") return false
                    return page.ui.binding.requestFocus(Step("history", "forward")) {}
                }

                override fun matches(scene: Scene, id: String, destination: FocusDestination) =
                    (destination as? Step)?.id == id
            }
            page.body = {
                val parent = "history"
                val group = Node(parent, "History", theme, Size(height = 48.0), draw = { _, box, _ ->
                    bind(parent, box, provider)
                    scene.describe(ControlInfo(parent, box, "History", Role.GROUP))
                    for ((i, id) in listOf("back", "forward").withIndex()) {
                        val at = Rect(box.x + i * 60, box.y, 60.0, box.h)
                        if (control(id, true, false, Role.BUTTON, null, parent).focused) page.ring = id
                        scene.item(id, at, id, parent = parent, role = Role.BUTTON) { actions += id }
                    }
                })
                add(group)
            }
            page.draw()
            page.key("f6")
            page.key("right")
            page.draw()
            assertEquals("forward", page.ring)
            assertEquals(page.node("forward").serial, page.surface.semantics.focus)
            page.key("enter")
            assertEquals(listOf("forward"), actions)
        }
    }

    private enum class Mode { WINDOW, EMBEDDED, DEFERRED }
    private class Page(val mode: Mode, var columns: Int = 1, val scale: Double = 1.0) : WindowPeer, AutoCloseable {
        val scroll = ScrollState()
        val theme = Theme(false)
        var count = 64
        var revision = 0
        var target = "files"
        var missing = -1
        var visible = true
        var disabled: Set<Int> = emptySet()
        var withMore = false
        var mixed = false
        var reads = 0
        var declared = 0
        var drawn = mutableListOf<String>()
        var opened = mutableListOf<String>()
        var renders = 0
        var ring: String? = null
        var query = TextField("search", "Search")
        var showSearch = false
        var before: Ui.() -> Unit = {}
        var area = Rect(8.0, 12.0, 370.0, 160.0)
        var dialogSubject: String? = null
        fun picker(subject: String) {
            dialogSubject = subject
            area = area.copy(h = 420.0)
            body = {
                button("behind", "Behind") { opened += "behind" }
                dialog("picker", dialogSubject != null, "Choose", subject = dialogSubject,
                    onDismiss = { dialogSubject = null }) {
                    files(Size(height = 120.0))
                }
            }
        }
        var body: Ui.() -> Unit = {
            before()
            if (showSearch) searchField(query, Size(height = 40.0))
            if (visible) files()
        }
        lateinit var ui: UiState
        val window = if (mode != Mode.WINDOW) null else Window(DesignSystem().options("keyboard", "Keyboard"), this) {
            ui = UiState(it, animate = false)
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    // Input-only layout is a separate declaration, even without a paint.
                    ring = null
                    ui.paint(scene, bounds, theme, body = body)
                }
            }
        }
        val surface = window?.surface ?: Surface(this, object : SurfaceContent {})
        init {
            if (window == null) {
                ui = UiState(surface, animate = false)
                surface.keyboardNavigation = true
            }
            if (mode == Mode.EMBEDDED) surface.refreshForInput = ::draw
        }
        override var composing = false
        override val layoutCanvas = MeasuredCanvas()
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? = null
        override fun copy(text: String) = false
        override fun paste(): String? = null
        override fun chooseFile(title: String): String? = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() {}
        override fun close() { window?.closed() ?: surface.close() }
        fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }
        fun key(name: String, shift: Boolean = false) = assertTrue(surface.key(Key(name, shift = shift)), name)
        fun draw() = paint(MeasuredCanvas())
        fun paint(canvas: Canvas) {
            renders++
            declared = 0
            ring = null
            drawn.clear()
            if (window != null) window.paint(canvas, area, scale, false)
            else surface.frame(scale) { hits, hover, down ->
                val scene = Scene(canvas, theme.palette.colors(), scale, hits, hover, down)
                surface.describe(scene, area) { ui.paint(scene, area, theme, body = body) }
            }
        }
        fun verify(index: Int, prefix: String = "") {
            val pixels = offscreen((400 * scale).toInt(), ((area.h + 40) * scale).toInt(), scale) { paint(it) }
                .use { it.copyRgba() }
            val id = "file-$index"
            val focused = node(prefix + id)
            assertEquals(id, ring)
            assertEquals(focused.serial, surface.semantics.focus)
            assertEquals(index, focused.info.index)
            assertTrue(focused.info.focused)
            assertEquals(focused.info.at, surface.targets.single { it.id == prefix + id }.at)
            val width = (400 * scale).toInt()
            for (row in surface.semantics.nodes.filter { it.info.parent == prefix + "files" && !it.info.offscreen }) {
                val p = row.info.at.center
                val at = 4 * ((p.y * scale).toInt() * width + (p.x * scale).toInt())
                assertEquals(if (row.serial == focused.serial) 231 else 30, pixels[at].toInt() and 255, row.info.id)
            }
        }
        private fun rowBox(index: Int) = if (mixed) Rect(0.0, index / 2 * 160.0 + index % 2 * 60.0,
            0.0, if (index % 2 == 0) 60.0 else 100.0) else Rect(0.0, 40.0 * index, 0.0, 40.0)

        private fun Ui.files(size: Size = Size.Grow) {
            scrollArea("body", "Files", scroll, size) { viewport ->
                val rows = (count + columns - 1) / columns
                val range = if (mixed) viewport.rows(rows, 1, ::rowBox) else viewport.rows(rows, 40.0, extra = 1)
                val n = CollectionNavigation(40.0, columns, revision = revision,
                    indexOf = { it.removePrefix("file-").toIntOrNull() ?: -1 }, rowBounds = if (mixed) ::rowBox else null) {
                    reads++
                    CollectionTarget("file-$it", target, it !in disabled)
                }
                navigableCollection("files", "Files", count, n) {
                    val positions = mutableListOf<Int>()
                    layout("grid", LayoutPolicy { m ->
                        val w = m.width / columns
                        for (i in m.indices) m.measure(i, if (positions[i] < 0) 24.0 else w - if (withMore) 24.0 else 0.0)
                        LayoutResult(if (rows == 0) 0.0 else rowBox(rows - 1).bottom) {
                            for (i in indices) {
                                val value = positions[i]
                                val index = if (value < 0) value.inv() else value
                                val x = index % columns * w + if (value < 0) w - 24.0 else 0.0
                                place(i, x, rowBox(index / columns).y)
                            }
                        }
                    }) {
                        for (r in range) for (c in 0 until columns) {
                            val i = r * columns + c
                            if (i >= count || i == missing) continue
                            declared++
                            positions += i
                            val id = "file-$i"
                            collectionItem(id, "File $i", i, enabled = i !in disabled, subject = target,
                                measure = { ControlSize(80.0, rowBox(r).h) }, onPress = { opened += id }) {
                                if (state.focused) {
                                    assertNull(ring)
                                    ring = id
                                }
                                drawn += id
                                fill(bounds, Rgba(if (state.focused) 231 else 30, 50, 60))
                            }
                            if (withMore) {
                                positions += i.inv()
                                button("more-$i", "…", size = Size(height = 32.0)) { opened += "more-$i" }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test fun aStableDialogKeepsItsOwnCollectionFocusAndImmediateActivation() {
        val prefix = "picker/body/"
        for (mode in listOf(Mode.WINDOW, Mode.EMBEDDED)) Page(mode, columns = 2).use { page -> with(page) {
            picker("first")
            draw()
            key("f6")
            key("tab")
            verify(0, prefix)
            key("down")
            verify(2, prefix)
            key("right")
            key("pageDown")
            key("enter")
            assertEquals(listOf("file-9"), opened)
            verify(9, prefix)
            assertTrue(ui.focusItem(prefix + "files", "file-48"))
            key("space")
            verify(48, prefix)
            assertEquals(listOf("file-9", "file-48"), opened)
            key("escape")
            draw()
            assertNull(dialogSubject)
        } }
    }

    @Test fun aNewReplacedOrDismissedDialogCannotInheritAPendingMove() {
        Page(Mode.EMBEDDED).use { page -> with(page) {
            draw()
            key("f6")
            key("right")
            picker("first")
            surface.invalidate()
            key("enter")
            draw()
            assertNull(surface.semantics.focus)
            assertTrue(opened.isEmpty())
            for (next in listOf("second", null)) {
                assertTrue(ui.focusItem("picker/body/files", 1))
                dialogSubject = next
                surface.invalidate()
                key("enter")
                draw()
                assertNull(surface.semantics.focus)
                assertTrue(opened.isEmpty())
            }
        } }
    }

    @Test fun explicitExitAfterAnArrowCanSynchronouslyTransferFocusWithoutAKeyUp() {
        for (mode in Mode.entries) for (exit in listOf("escape", "f6")) Page(mode).use { page -> with(page) {
            var transferred = false
            surface.onKeyboardNavigationExit = {
                assertNull(surface.focusedControlId)
                assertFalse(surface.keyboardNavigationActive)
                assertFalse(transferred)
                transferred = true
                surface.blur()
            }
            draw()
            key("f6")
            key("right")
            assertTrue(surface.keyboardNavigationActive)
            key(exit)
            assertTrue(transferred, "$mode $exit")
            draw()
            assertNull(surface.semantics.focus)
            assertTrue(opened.isEmpty())
        } }
    }

    @Test fun liveNavigationSurvivesADeferredRevealWithoutReadingOrRebuildingTheSnapshot() {
        Page(Mode.DEFERRED).use { page -> with(page) {
            draw()
            val initial = surface.semantics
            assertTrue(surface.perform(node("file-0").serial, Act.FOCUS))
            assertFalse(surface.keyboardNavigationActive)
            assertTrue(ui.focusItem("files", "file-55"))
            assertNull(surface.focusedControlId)
            val paints = renders
            repeat(8) { assertTrue(surface.keyboardNavigationActive) }
            assertEquals(paints, renders)
            assertSame(initial, surface.semantics)
            key("right")
            assertTrue(surface.keyboardNavigationActive)
            verify(56)
            assertTrue(surface.keyboardNavigationActive)
            surface.blur()
            assertFalse(surface.keyboardNavigationActive)
            draw()
            assertTrue(ui.focusItem("files", 3))
            revision++
            draw()
            assertFalse(surface.keyboardNavigationActive)
            assertNull(surface.semantics.focus)
        } }
    }

    @Test fun editingAndWithdrawalCannotRequestNativeFocusTransfer() {
        for (exit in listOf("escape", "f6")) Page(Mode.EMBEDDED).use { page -> with(page) {
            surface.onKeyboardNavigationExit = { fail("Unexpected focus transfer") }
            showSearch = true
            draw()
            key("f6")
            surface.focus(query)
            assertSame(query, surface.editing)
            surface.key(Key("escape"))
            surface.blur()
            showSearch = false
            draw()
            key("f6")
            key("right")
            visible = false
            surface.invalidate()
            surface.key(Key(exit))
            draw()
            assertNull(surface.semantics.focus)
        } }
    }

    @Test fun oneFrameMatchesPixelsReaderAndPressEvenWithoutAnInterveningPaint() {
        for (mode in listOf(Mode.WINDOW, Mode.EMBEDDED)) for (columns in listOf(1, 3)) {
            for (scale in listOf(1.0, 1.25, 2.0)) Page(mode, columns, scale).use { page ->
                with(page) {
                    draw()
                    key("f6")
                    verify(0)
                    key("right")
                    verify(1)
                    key("left")
                    repeat(3) { key("right") }
                    key("enter")
                    assertEquals(listOf("file-3"), opened)
                    key("right")
                    key("enter")
                    assertEquals(listOf("file-3", "file-4"), opened)
                    key("left")
                    verify(3)
                    key("home")
                    key("pageDown")
                    key("pageDown")
                    key("space")
                    val expected = columns * 8
                    assertEquals(listOf("file-3", "file-4", "file-$expected"), opened)
                    verify(expected)
                    assertEquals(200.0, scroll.offset)
                }
            }
        }
    }

    @Test fun disabledCellsShortLastRowAndAdditionalActionsUseDifferentOrders() {
        Page(Mode.EMBEDDED, 3).use { page -> with(page) {
            disabled = setOf(1, 5)
            withMore = true
            draw()
            key("f6")
            key("tab")
            draw()
            assertEquals(node("more-0").serial, surface.semantics.focus)
            key("tab", true)
            key("right")
            verify(2)
            key("down")
            verify(8)
            key("up")
            verify(2)
            assertTrue(ui.focusItem("files", "file-62"))
            key("down")
            verify(63)
            key("right")
            verify(63)
            key("home")
            verify(0)
            key("end")
            verify(63)
            key("escape")
            draw()
            assertNull(surface.semantics.focus)
            assertFalse(ui.focusItem("files", 5))
            assertFalse(ui.focusItem("files", "file-9999"))
        } }
    }

    @Test fun variableRowsSupportDistantTargetsWithoutReadingAllItems() {
        Page(Mode.WINDOW).use { page -> with(page) {
            count = 1_000_000
            mixed = true
            draw()
            assertTrue(ui.focusItem("files", 700_000))
            key("pageDown")
            key("pageDown")
            key("space")
            assertEquals(listOf("file-700004"), opened)
            verify(700004)
            assertTrue(declared <= 6)
            assertTrue(reads < 24)
            val neighbor = node("file-700005")
            assertEquals(setOf(Act.REVEAL), neighbor.info.acts)
            assertTrue(surface.perform(neighbor.serial, Act.REVEAL))
            draw()
            assertFalse(node("file-700005").info.offscreen)
            assertEquals(0.0, ui.scroll.offset)
        } }
    }

    @Test fun replacementOrWithdrawalCannotActivateTheOldOrNewObject() {
        val changes = listOf<Page.() -> Unit>(
            { revision++ }, { target = "other" }, { visible = false }, { missing = 1 },
            { columns = 2 }, { disabled = setOf(1) }, { count = 1 },
        )
        for (change in changes) Page(Mode.EMBEDDED).use { page -> with(page) {
            draw()
            key("f6")
            key("right")
            change()
            surface.invalidate()
            key("enter")
            draw()
            assertNull(surface.semantics.focus)
            assertTrue(opened.isEmpty())
        } }
    }

    @Test fun blurMenuAndEditorWithdrawTheDestination() {
        Page(Mode.EMBEDDED).use { page -> with(page) {
            showSearch = true
            draw()
            key("f6")
            key("down")
            surface.blur()
            draw()
            assertNull(surface.semantics.focus)
            assertTrue(ui.focusItem("files", 2))
            assertTrue(ui.showMenu("options", "Actions", Rect(12.0, 60.0, 0.0, 0.0),
                listOf(MenuEntry("action", "Open") { opened += "menu" })))
            key("escape")
            draw()
            assertFalse(ui.menuOpen)
            assertNull(surface.semantics.focus)
            assertTrue(ui.focusItem("files", 1))
            surface.focus(query)
            draw()
            assertSame(query, surface.editing)
            assertFalse(ui.focusItem("files", 2))
            composing = true
            assertFalse(surface.key(Key("right")))
            assertTrue(opened.isEmpty())
        } }
    }

    internal fun queued(pump: (() -> Boolean) -> Unit) {
        fun flush() {
            var done = false
            MainLoop.post { done = true }
            pump { done }
        }
        Page(Mode.DEFERRED).use { page -> with(page) {
            draw()
            key("f6")
            repeat(3) { key("right") }
            key("enter")
            assertTrue(opened.isEmpty())
            verify(3)
            assertTrue(opened.isEmpty())
            flush()
            assertEquals(listOf("file-3"), opened)
            draw()
            repeat(2) { key("pageDown") }
            key("space")
            verify(11)
            surface.blur()
            flush()
            assertEquals(listOf("file-3"), opened)
        } }
        Page(Mode.DEFERRED).use { page -> with(page) {
            picker("first")
            draw()
            key("f6")
            key("tab")
            key("down")
            key("pageDown")
            key("space")
            assertTrue(opened.isEmpty())
            verify(4, "picker/body/")
            flush()
            assertEquals(listOf("file-4"), opened)
            draw()
            key("right")
            key("enter")
            verify(5, "picker/body/")
            dialogSubject = "other"
            draw()
            flush()
            assertEquals(listOf("file-4"), opened)
            assertNull(surface.semantics.focus)
        } }
    }
}
