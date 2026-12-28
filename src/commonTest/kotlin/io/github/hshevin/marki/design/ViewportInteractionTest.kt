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
        assertEquals(8, paint().size)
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
}
