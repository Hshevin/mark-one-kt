package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class ViewportInteractionTest {
    private val bounds = Rect(12.0, 17.0, 320.0, 160.0)
    private val theme = Theme(true)
    private var token = 0
    private var starts = 0
    private var ends = 0
    private var body: Ui.() -> Unit = {}
    private val peer = object : SurfacePeer {
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle): Boolean {
            this@ViewportInteractionTest.token = token
            starts++
            return true
        }
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? { ends++; return null }
        override fun copy(text: String) = false
    }
    private lateinit var host: Surface
    private lateinit var ui: UiState
    private val nodes get() = host.semantics.nodes
    private fun node(id: String) = nodes.single { it.info.id == id }
    private fun key(name: String) = assertTrue(host.key(Key(name)), name)

    @BeforeTest fun mount() {
        token = 0
        starts = 0
        ends = 0
        host = Surface(peer)
        ui = UiState(host, animate = false)
        host.attach(ui)
        host.enableSemantics()
        host.relayout = { paint(layout = true) }
    }

    private fun paint(layout: Boolean = false): List<String> {
        val canvas = MeasuredCanvas()
        val draw = { hits: MutableList<Hit>, hover: String?, down: String? ->
            val scene = Scene(canvas, theme.palette.colors(), 1.25, hits, hover, down)
            scene.layoutOnly = layout
            host.describe(scene, bounds) { ui.paint(scene, bounds, theme, body = body) }
        }
        if (layout) host.layout(draw) else host.frame(1.25, draw)
        assertEquals(0, canvas.recording.depth)
        return canvas.recording.labels
    }

    @AfterTest fun close() {
        ui.clear()
        host.close()
        body = {}
    }

    @Test fun tabEditorAndReaderFollowOnlyVisibleRowsThroughScrollAndInputRefresh() {
        val fields = List(64) { i -> TextField("field.$i", "Field $i") }
        val actions = mutableListOf<Int>()
        body = {
            for ((i, field) in fields.withIndex()) {
                row("row.$i", gap = Space.NONE, align = Align.STRETCH, wrap = false, size = Size(height = 40.0)) {
                    textField(field, Size(width = 140.0))
                    button("open.$i", "Open $i", size = Size.Grow) { actions += i }
                }
            }
        }
        // The fifth row contributes potential text overhang, but it is not a Tab stop.
        assertEquals((0..4).flatMap { listOf("Field $it", "Open $it") }, paint())
        assertEquals((0..3).map { "field.$it" }, nodes.filter { it.info.role == Role.FIELD }.map { it.info.id })
        val old = node("field.0").serial
        key("tab")
        assertSame(fields.first(), host.editing)
        host.changed(token, "Edited")
        host.wheel(bounds.center, 0.0, 14.5)
        paint()
        assertEquals(1, starts)
        assertEquals(0, ends)
        assertEquals(bounds.top, host.editingBounds?.top)
        assertEquals(old, node("field.0").serial)
        host.wheel(bounds.center, 0.0, 1465.5)
        paint()
        assertNull(host.editing)
        assertEquals(1, ends)
        assertFalse(host.perform(old, Act.SET_TEXT, "Stale"))
        assertEquals(listOf(37, 38, 39, 40).map { "Field $it" },
            nodes.filter { it.info.role == Role.FIELD }.map { it.info.name })
        key("f6")
        assertEquals("open.37", host.focusedControlId)
        key("tab")
        assertEquals("open.38", host.focusedControlId)
        key("space")
        assertEquals(listOf(38), actions)
        key("escape")
        key("home")
        // No display pass between Home and Tab. The input layout must refresh the same viewport.
        key("tab")
        assertSame(fields.first(), host.editing)
        assertEquals("Edited", fields.first().text)
        assertEquals(2, starts)
    }

    @Test fun scrollingBeforeReleaseRetiresBothThePressedTargetAndItsReaderAction() {
        val actions = mutableListOf<Int>()
        body = {
            repeat(64) { i -> button("item.$i", "Item $i", size = Size(height = 40.0)) { actions += i } }
        }
        paint()
        val before = node("item.0")
        val at = before.info.at.center
        host.press(at)
        host.wheel(bounds.center, 0.0, 400.0)
        host.release(at)
        assertTrue(actions.isEmpty())
        assertFalse(host.perform(before.serial, Act.PRESS))
        assertEquals("item.10", host.targets.hitAt(at)?.id)
        host.press(at)
        host.release(at)
        assertEquals(listOf(10), actions)
    }

    @Test fun menusDismissWithTheirAnchorAndScrollableDialogsOwnTheTopLayer() {
        var open = false
        var selected = -1
        body = {
            repeat(40) { i ->
                menuButton("menu.$i", "Menu $i", size = Size(height = 40.0)) {
                    listOf(MenuEntry("pick", "Pick $i") { selected = i })
                }
            }
            dialog("dialog", open, "Choose", onDismiss = { open = false }) {
                repeat(30) { i -> button("choice.$i", "Choice $i") { selected = i } }
            }
        }
        paint()
        assertTrue(host.perform(node("menu.0").serial, Act.PRESS))
        paint()
        val entry = node("pick")
        assertTrue(nodes.none { it.info.id == "menu.0" })
        assertTrue(ui.scroll.scrollTo(480.0))
        paint()
        assertNull(ui.popup)
        assertFalse(host.perform(entry.serial, Act.PRESS))
        assertEquals(-1, selected)
        assertTrue(host.perform(node("menu.12").serial, Act.PRESS))
        paint()
        key("down")
        key("enter")
        assertEquals(12, selected)
        open = true
        val first = paint()
        assertTrue(first.count { it.startsWith("Choice") } in 1..3)
        assertTrue(nodes.none { it.info.id == "menu.12" })
        key("end")
        val last = paint()
        assertTrue("Choice 29" in last && "Choice 0" !in last)
        assertTrue(host.perform(node("dialog/body/choice.29").serial, Act.PRESS))
        assertEquals(29, selected)
        key("escape")
        paint()
        assertFalse(open)
        assertEquals("Menu 12", node("menu.12").info.name)
    }

    @Test fun aVirtualListKeepsItsBindingAndReaderNeighborWhileTheOuterPageScrolls() {
        var selected = 0
        var reads = 0
        body = {
            repeat(32) { i -> button("before.$i", "Before $i") {} }
            list("list", "Virtual", 10000, selected, Size(height = 126.0)) { i ->
                reads++
                ListRow("item.$i", "Item $i") { selected = i }
            }
            repeat(32) { i -> button("after.$i", "After $i") {} }
        }
        paint()
        assertEquals(0, reads)
        key("end")
        assertEquals(9999, selected)
        reads = 0
        assertEquals(3, paint().count { it.startsWith("Item") })
        assertEquals(4, reads)
        assertTrue(node("item.9999").info.selected)
        val neighbor = node("item.9996")
        assertEquals(setOf(Act.REVEAL), neighbor.info.acts)
        assertTrue(host.perform(neighbor.serial, Act.REVEAL))
        paint()
        assertFalse(node("item.9996").info.offscreen)
        assertEquals(neighbor.serial, node("item.9996").serial)
    }

    @Test fun aTableOrTreeOutsideThePageRemainsReachableWithoutReadingHiddenCells() {
        var cells = 0
        val column = DataColumn<Int>("value", "Value") { cells++; "Cell $it" }
        val model = DataModel(List(100) { it }, listOf(column), Int::toString)
        for (tree in listOf(false, true)) {
            ui.clear()
            body = {
                repeat(32) { i -> button("before.$i", "Before $i") {} }
                if (tree) tree("grid", "Tree", model, Size(height = 120.0), showHeader = true)
                else table("grid", "Table", model, Size(height = 120.0))
            }
            cells = 0
            paint()
            assertEquals(0, cells)
            key("end")
            cells = 0
            assertEquals(2, paint().count { it.startsWith("Cell") })
            assertEquals(2, cells)
            assertTrue(node("grid.row.99").info.selected)
            assertEquals(setOf(Act.REVEAL), node("grid.row.97").info.acts)
        }
    }

    @Test fun nativeAttachmentsSurviveScrollingWithoutDrawingHiddenPlaceholders() {
        val view = Rect(0.0, 0.0, 200.0, 112.0)
        val views = List(512) { NativeViewHost { null } }
        var attempts = 0
        host.installNativeViews { attempts++; null }
        fun show(index: Int, trace: Trace? = null) {
            val top = index * view.h
            val page = view.copy(y = -top, h = views.size * view.h)
            var outside = 0
            var fallbacks = 0
            val recording = TestCanvas()
            val output = object : Canvas by recording {
                override fun fill(box: Rect, color: Rgba) {
                    if (box.top >= top + view.h || box.bottom <= top) outside++
                }
                override fun circle(center: Pt, radius: Double, color: Rgba) {
                    if (center.y - radius >= top + view.h || center.y + radius <= top) outside++
                }
            }
            host.frame(1.0) { hits, hover, pressed ->
                val scene = Scene(output, theme.palette.colors(), 1.0, hits, hover, pressed)
                host.describe(scene, view) {
                    ui.paint(scene, page, theme, trace) {
                        for ((i, child) in views.withIndex()) {
                            nativeView("v.$i", "View $i", child, Size(height = view.h)) {
                                fallbacks++
                                "Fallback $i"
                            }
                        }
                    }
                }
            }
            assertEquals("v.$index", nodes.single().info.id)
            assertEquals("Fallback $index", nodes.single().info.value)
            // A custom fallback must be inspected before deciding whether its ink can reach us.
            assertEquals(views.size, fallbacks)
            if (trace == null) {
                assertEquals(0, outside)
                assertEquals(listOf("Fallback $index"), recording.labels)
            } else {
                assertEquals(views.size, trace.labels.size)
                assertTrue(outside > 0)
            }
            println("native viewport count=${views.size} index=$index diagnostics=${trace != null} " +
                "offscreenShapes=$outside labels=${recording.labels.size} fallbacks=$fallbacks")
        }
        try {
            show(0)
            show(views.lastIndex)
            // Losing the offscreen registration would detach the first host and cause a retry.
            assertEquals(NativeViewState.UNAVAILABLE, views.first().state)
            show(0)
            show(0, Trace())
            assertEquals(2, attempts)
        } finally { views.forEach { it.close() } }
    }

    @Test fun offscreenExitCaptureStillIncludesTheNativeFallback() {
        val page = UiState(MotionClock { 0L })
        val child = NativeViewHost { fail("A preview must not attach a native child") }
        val view = Rect(0.0, 0.0, 180.0, 80.0)
        var fallbacks = 0
        fun draw(show: Boolean) = offscreen(180, 80) { canvas ->
            val scene = Scene(canvas, theme.palette.colors(), 1.0, mutableListOf(), null, null)
            page.paint(scene, view, theme) {
                custom("before", Size(height = 160.0)) {}
                animatedVisibility("group", show, exit = fadeOut(100)) {
                    nativeView("child", "Child", child, Size(height = 80.0)) {
                        fallbacks++
                        "Preview"
                    }
                }
            }
        }.use { it.pixel(12, 40) }
        try {
            assertEquals(theme.palette.background, draw(true))
            assertTrue(page.scroll.scrollTo(page.scroll.maximum))
            assertEquals(theme.palette.surface, draw(false))
            assertEquals(1, fallbacks)
        } finally {
            page.clear()
            child.close()
        }
    }
}
