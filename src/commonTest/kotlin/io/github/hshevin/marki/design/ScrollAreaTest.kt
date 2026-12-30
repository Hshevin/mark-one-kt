package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class ScrollAreaTest {
    private class Host : SurfacePeer, AutoCloseable {
        val surface = Surface(this, object : SurfaceContent {})
        val ui = UiState(surface, animate = false)
        val first = ScrollState()
        val second = ScrollState()
        val area = Rect(17.25, 10.5, 320.0, 220.0)
        val theme = Theme(false)
        var body: Ui.() -> Unit = {}
        var declared = 0
        val views = mutableMapOf<String, ScrollViewport>()
        override fun redraw() {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
        override fun place(box: Rect, style: FieldStyle) {}
        override fun copy(text: String) = false
        override fun endEdit(): String? = null
        override fun close() = surface.close()
        init {
            surface.keyboardNavigation = true
            surface.refreshForInput = ::paint
        }
        fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }
        fun box(id: String) = node(id).info.at
        fun hit(id: String) = surface.targets.single { it.id == id }.at
        fun wheel(x: Double, y: Double, dy: Double) =
            surface.wheel(Pt(area.x + x, area.y + y), 0.0, dy)
        fun paint() {
            declared = 0
            views.clear()
            surface.frame(1.25) { hits, over, pressed ->
                val scene = Scene(MeasuredCanvas(), theme.palette.colors(), 1.25, hits, over, pressed)
                surface.describe(scene, area) {
                    ui.paint(scene, area, theme, body = body)
                }
            }
        }
        fun columns() {
            body = {
                button("top", "Fixed", size = Size(height = 40.0)) {}
                row("both", gap = Space.NONE, wrap = false, align = Align.STRETCH, size = Size.Grow) {
                    column("side", gap = Space.NONE, size = Size(width = 120.0)) {
                        button("inside", "Head", size = Size(height = 42.0)) {}
                        scrollArea("sidebar", "Sidebar", first) {
                            declared++
                            views["left"] = it
                            repeat(9) { i -> button("left-$i", "Left $i", size = Size(height = 40.0)) {} }
                        }
                        button("bottom", "Footer", size = Size(height = 38.0)) {}
                    }
                    scrollArea("main", "Main", second) {
                        declared++
                        views["right"] = it
                        repeat(20) { i -> button("right-$i", "Right $i", size = Size(height = 50.0)) {} }
                    }
                }
            }
            paint()
        }
    }

    @Test fun fixedSiblingsHaveIndependentClipsWheelBarsAndKeyboardOwners() = Host().use { h -> with(h) {
        columns()
        assertEquals(2, declared)
        assertEquals(Rect(0.0, 82.0, 110.0, 100.0), views.getValue("left").bounds)
        assertEquals(Rect(120.0, 40.0, 190.0, 180.0), views.getValue("right").bounds)
        val fixed = listOf("top", "inside", "bottom").map(::box)
        assertEquals(20.0, hit("left-2").h)
        assertEquals(hit("left-2"), box("left-2"))
        assertTrue(surface.targets.none { it.id == "left-3" })
        wheel(60.0, 10.0, 45.0)
        wheel(60.0, 187.0, 45.0)
        assertEquals(0.0, first.offset)
        wheel(60.0, 90.0, 42.5)
        wheel(150.0, 180.0, 89.0)
        assertEquals(42.5, first.offset)
        assertEquals(89.0, second.offset)
        paint()
        assertEquals(fixed, listOf("top", "inside", "bottom").map(::box))
        assertEquals(37.5, hit("left-1").h)
        assertEquals(89.0, node("main.scroll").info.range?.current)
        val bar = node("sidebar.scroll")
        assertTrue(surface.perform(bar.serial, Act.SET_VALUE, "160"))
        paint()
        assertEquals(160.0, first.offset)
        assertEquals(89.0, second.offset)
        assertTrue(surface.perform(node("right-1").serial, Act.FOCUS))
        paint()
        assertEquals(50.0, second.offset)
        assertEquals(50.0, box("right-1").h)
        assertTrue(surface.perform(node("right-2").serial, Act.FOCUS))
        assertTrue(surface.key(Key("pageDown")))
        assertEquals(203.0, second.offset)
        assertEquals(160.0, first.offset)
        assertEquals(0.0, ui.scroll.offset)
    } }

    @Test fun dragScrollThumbTracksOutsideAndEscapeRestoresTheSamePort() = Host().use { h -> with(h) {
        columns()
        val track = box("main.scroll")
        val p = Pt(track.centerX, track.top + 5)
        surface.press(p)
        surface.move(Pt(5.0, track.centerY))
        assertTrue(second.offset > 0)
        paint()
        assertTrue(surface.key(Key("escape")))
        assertEquals(0.0, second.offset)
        assertEquals(0.0, first.offset)
        assertFalse(surface.pressed)
    } }

    @Test fun nestedWheelHandsOffAtTheActualEdgeAndOnlyToAncestors() = Host().use { h -> with(h) {
        body = {
            scrollArea("outer", "Outer", first, Size(height = 160.0)) {
                button("above", "Head", size = Size(height = 60.0)) {}
                scrollArea("inner", "Inner", second, Size(height = 120.0)) {
                    repeat(5) { i -> button("nested-$i", "Row", size = Size(height = 40.0)) {} }
                }
                button("below", "End", size = Size(height = 140.0)) {}
            }
            button("last", "Last", size = Size(height = 160.0)) {}
        }
        paint()
        assertEquals(100.0, ui.scroll.maximum)
        wheel(10.0, 100.0, 80.0)
        assertEquals(second.maximum, second.offset)
        assertEquals(0.0, first.offset)
        wheel(10.0, 100.0, 22.75)
        assertEquals(22.75, first.offset)
        wheel(10.0, 150.0, -40.0)
        assertEquals(40.0, second.offset)
        wheel(10.0, 24.0, 300.0)
        assertEquals(first.maximum, first.offset)
        wheel(10.0, 100.0, 11.0)
        assertEquals(11.0, ui.scroll.offset)
    } }

    @Test fun clippedNeighborRevealsThroughTheNestedViewportsWithoutActivatingIt() = Host().use { h -> with(h) {
        var opened = 0
        body = {
            scrollArea("outer", "First", first, Size(height = 120.0)) {
                custom("lead", Size(height = 60.0)) {}
                scrollArea("inner", "Second", second, Size(height = 100.0)) {
                    navigableCollection("list", "Items", 10, CollectionNavigation(30.0) { CollectionTarget("n$it") }) {
                        repeat(10) { i ->
                            collectionItem("n$i", "Item $i", i,
                                measure = { ControlSize(50.0, 30.0) }, onPress = { opened++ }) {}
                        }
                    }
                }
            }
        }
        paint()
        assertTrue(node("n2").info.offscreen)
        assertTrue(surface.perform(node("n2").serial, Act.REVEAL))
        paint()
        assertEquals(30.0, first.offset)
        assertEquals(0.0, second.offset)
        assertEquals(hit("n2"), box("n2"))
        assertTrue(ui.focusItem("list", 9))
        paint()
        assertEquals(node("n9").serial, surface.semantics.focus)
        assertEquals(40.0, first.offset)
        assertEquals(200.0, second.offset)
        assertEquals(30.0, hit("n9").h)
        assertEquals(0, opened)
    } }

    @Test fun failedAndReplacedAreasDoNotKeepNewMetricsOrReaderActions() = Host().use { h -> with(h) {
        columns()
        val old = node("main.scroll")
        second.scrollTo(600.0)
        body = {
            scrollArea("main", "Tiny", second) {
                button("one", "One") {}
            }
            custom("fail", Size(height = 16.0)) { error("aborted draw") }
        }
        assertFailsWith<IllegalStateException> { paint() }
        assertEquals(600.0, second.offset)
        assertEquals(180.0, second.viewport)
        body = { scrollArea("main", "Tiny", second) { button("one", "One") {} } }
        paint()
        assertEquals(0.0, second.maximum)
        assertFalse(surface.perform(old.serial, Act.INCREMENT))
        assertFalse(ui.focusItem("missing", 0))
        body = {
            scrollArea("a", "A", first) {}
            scrollArea("b", "B", first) {}
        }
        assertFailsWith<IllegalArgumentException> { paint() }
        assertEquals(100.0, first.viewport)
    } }

    @Test fun readOnlyHostCanPageTheOnlyAreaAndKeepsSeparateWheelOwnership() {
        val controls = Controls {}
        val ui = UiState(animate = false)
        val left = ScrollState()
        val right = ScrollState()
        val area = Rect(12.5, 13.25, 300.0, 120.0)
        fun paint(both: Boolean) {
            val theme = Theme(false)
            val scene = controls.scene(MeasuredCanvas(), theme.palette.colors(), 1.25)
            controls.describe(scene, area) {
                ui.paint(scene, area, theme) {
                    row("panes", gap = Space.NONE, wrap = false, align = Align.STRETCH, size = Size.Grow) {
                        if (both) scrollArea("left", "Left", left) { custom("a", Size(height = 500.0)) {} }
                        scrollArea("right", "Right", right) { custom("b", Size(height = 500.0)) {} }
                    }
                }
            }
        }
        paint(true)
        assertFalse(ui.key(Key("pageDown")))
        paint(false)
        assertTrue(ui.key(Key("pageDown")))
        assertEquals(102.0, right.offset)
        paint(true)
        ui.wheel(Pt(20.5, 70.0), 0.0, 25.5, false)
        paint(true)
        assertTrue(ui.key(Key("down")))
        assertEquals(61.5, left.offset)
        assertEquals(102.0, right.offset)
        ui.clear()
        assertFalse(ui.key(Key("end")))
    }

    @Test fun readOnlyRowsHaveOneNameAndCanOnlyRevealTheNeighbors() = Host().use { h -> with(h) {
        val middle = ScrollState()
        var section = "keys"
        body = {
            button("before", "Before", size = Size(height = 40.0)) {}
            scrollArea("guide", "Guide", middle, Size(height = 90.0)) {
                collection("keys", "Commands", 20) {
                    repeat(20) { i ->
                        collectionText("entry-$i", "Command $i, F$i", i, subject = section, size = Size(height = 30.0)) {
                            text("Command $i", Rect(0.0, 0.0, 160.0, bounds.h))
                            text("F$i", Rect(160.0, 0.0, 80.0, bounds.h))
                        }
                    }
                }
            }
            button("after", "After", size = Size(height = 40.0)) {}
        }
        paint()
        val rows = surface.semantics.nodes.filter { it.parent == node("keys").serial }
        assertEquals(listOf(0, 1, 2, 3), rows.map { it.info.index })
        assertEquals(4, surface.semantics.nodes.count { it.info.role == Role.TEXT })
        for (row in rows) {
            assertEquals(Role.TEXT, row.info.role)
            assertEquals(20, row.info.count)
            assertEquals("Command ${row.info.index}, F${row.info.index}", row.info.name)
            assertEquals(if (row.info.offscreen) setOf(Act.REVEAL) else emptySet(), row.info.acts)
            assertFalse(surface.perform(row.serial, Act.PRESS))
            assertFalse(surface.perform(row.serial, Act.FOCUS))
        }
        assertTrue(surface.targets.none { it.id.startsWith("entry-") })
        assertTrue(surface.key(Key("f6")))
        assertTrue(surface.key(Key("tab")))
        paint()
        assertEquals(node("after").serial, surface.semantics.focus)
        val next = rows.last().serial
        assertTrue(surface.perform(next, Act.REVEAL))
        paint()
        assertEquals(30.0, middle.offset)
        assertFalse(node("entry-3").info.offscreen)
        assertTrue(node("entry-0").info.offscreen)
        val old = node("entry-4").serial
        section = "new"
        surface.invalidate()
        assertFalse(surface.perform(old, Act.REVEAL))
    } }

    @Test fun rowQueriesAreBoundedAndHandleFractionalGapsAndShrink() {
        val view = ScrollViewport(Rect(30.0, 60.0, 220.0, 100.0), 52.0)
        assertEquals(1..2, view.rows(8, 50.0, 4.0))
        assertEquals(0..3, view.rows(8, 50.0, 4.0, extra = 1))
        assertTrue(view.rows(0, 20.0).isEmpty())
        val end = ScrollViewport(view.bounds, 15_000_000.0)
        var queries = 0
        assertEquals(300000..300001, end.rows(1_000_000) {
            queries++
            Rect(0.0, it * 50.0, 100.0, 50.0)
        })
        assertTrue(queries < 48)
        assertEquals(0..1, end.rows(2, 50.0))
        assertTrue(view.rows(1, 10.0, top = 200.0).isEmpty())
        assertFailsWith<IllegalArgumentException> { view.rows(20, 0.0) }
    }
}
