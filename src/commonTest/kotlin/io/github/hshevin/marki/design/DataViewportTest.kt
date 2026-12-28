package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class DataViewportTest {
    private val theme = Theme(false)
    private val canvas = MeasuredCanvas()
    private lateinit var controls: Controls
    private lateinit var ui: UiState
    private var trace = Trace()
    private var reads = 0
    private var cells = 0
    private var body: Ui.() -> Unit = {}

    @BeforeTest fun resetViewport() {
        // Native repeat runs retain the fixture, including enabled semantics and scroll offsets.
        controls = Controls {}
        ui = UiState()
        reads = 0
        cells = 0
    }

    private fun draw(width: Double, height: Double, semantics: Boolean = true) {
        reads = 0
        cells = 0
        trace = Trace()
        canvas.calls.clear()
        canvas.recording.labels.clear()
        canvas.recording.clips.clear()
        if (semantics) controls.enableSemantics()
        val scene = controls.scene(canvas, theme.palette.colors(), 1.25)
        val area = Rect(19.0, 31.0, width, height)
        controls.describe(scene, area) { ui.paint(scene, area, theme, trace, body) }
        assertEquals(0, canvas.recording.depth)
        assertEquals(Pt.ZERO, canvas.recording.origin)
        assertTrue(controls.hits.all { area.intersection(it.at) == it.at })
    }

    private fun find(id: String) = controls.semantics.nodes.single { it.info.id == id }
    private fun count(type: String) = trace.items.count { it.component == type }

    private fun grid(rowCount: Int, columnCount: Int): DataModel<Int> {
        val rows = IndexedRows(rowCount, { it.toIntOrNull()?.takeIf { i -> i in 0 until rowCount } ?: -1 }) {
            reads++
            it
        }
        val columns = List(columnCount) { c ->
            DataColumn<Int>("c$c", "Column $c", width = 100.0) {
                cells++
                "value-$it-$c"
            }
        }
        return DataModel(rows, columns, Int::toString)
    }

    private fun verify(rows: Int, columns: Int, neighbors: Int) {
        val laidOut = count("DataCell")
        val painted = canvas.recording.labels.count { it.startsWith("value-") }
        val measured = canvas.calls.count { it.first.startsWith("value-") }
        assertEquals(rows, count("TableRow") + count("TreeRow"))
        assertEquals(columns, count("ColumnHeader"))
        assertEquals(rows * columns, laidOut)
        assertEquals(laidOut, cells)
        assertEquals(laidOut, measured)
        assertEquals(laidOut, painted)
        assertEquals(neighbors, controls.semantics.nodes.count { it.info.offscreen })
        assertTrue(controls.semantics.nodes.filter { it.info.offscreen }.all {
            it.info.acts == setOf(Act.REVEAL) && controls.hits.none { hit -> hit.id == it.info.id }
        })
        println("MarkI data viewport rows=$rows columns=$columns reads=$reads neighbors=$neighbors " +
            "cells=$cells layout=$laidOut measure=$measured draw=$painted")
    }

    @Test fun millionByTenThousandOnlyReadsVisibleCellsAtBothEndsAndInTheMiddle() {
        val model = grid(1_000_000, 10_000)
        assertEquals(0, reads)
        body = { table("large", "Large", model, Size(height = 172.0)) }
        draw(260.0, 172.0, semantics = false)
        verify(3, 3, 0)
        // Header and body are siblings in page coordinates. Per-row nested clips misplace
        // native pixels on some fractional-DPI render targets, despite correct hit boxes.
        assertEquals(listOf(Rect(19.0, 31.0, 260.0, 172.0), Rect(19.0, 31.0, 250.0, 36.0),
            Rect(19.0, 67.0, 250.0, 126.0)), canvas.recording.clips)
        assertEquals(3, reads)
        draw(260.0, 172.0)
        verify(3, 3, 1)
        assertEquals(4, reads)
        assertEquals(1_000_000, find("large").info.count)
        assertEquals(10_000, find("large.row.0.cell.c0").info.count)
        assertEquals(Axis.VERTICAL, find("large.vertical").info.range!!.orientation)
        assertEquals(Axis.HORIZONTAL, find("large.horizontal").info.range!!.orientation)
        ui.wheel(Pt(25.0, 45.0), 450_075.0, 21_000_021.0, false)
        draw(260.0, 172.0)
        verify(4, 4, 2)
        assertEquals(6, reads)
        assertEquals(500_000, find("large.row.500000").info.index)
        assertEquals(4_500, find("large.row.500000.cell.c4500").info.index)
        assertEquals(25.0, find("large.header.c4500").info.at.w)
        assertEquals(21.0, find("large.row.500000").info.at.h)
        assertTrue(controls.perform(find("large.vertical").serial, Act.SET_VALUE, "41999874"))
        assertTrue(controls.perform(find("large.horizontal").serial, Act.SET_VALUE, "999750"))
        draw(260.0, 172.0)
        verify(3, 3, 1)
        assertEquals(4, reads)
        assertEquals(999_999, find("large.row.999999").info.index)
        assertEquals("Column 9999，value-999999-9999", find("large.row.999999.cell.c9999").info.name)
        assertTrue(controls.semantics.nodes.none { it.info.id == "large.row.0" })
        val previous = find("large.row.999996")
        assertFalse(controls.perform(previous.serial, Act.PRESS))
        assertTrue(controls.perform(previous.serial, Act.REVEAL))
        draw(260.0, 172.0)
        verify(3, 3, 2)
        assertFalse(find("large.row.999996").info.offscreen)
        assertEquals(previous.serial, find("large.row.999996").serial)
    }

    @Test fun outerScrollClipsBeforeLayoutEvenWhenTheControlIsFarLargerThanTheWindow() {
        val model = grid(1_000_000, 1)
        body = {
            custom("above", Size(height = 210.0)) {}
            table("large", "Large", model, Size(height = 42_000_036.0))
        }
        draw(250.0, 126.0)
        assertEquals(0, reads)
        assertEquals(0, cells)
        assertTrue(controls.semantics.nodes.none { it.info.id == "large" })
        assertTrue(ui.scroll.scrollTo(210.0 + 36.0 + 42.0 * 500_000))
        draw(250.0, 126.0)
        assertEquals(3, count("TableRow"))
        assertEquals(3, cells)
        assertEquals(5, reads)
        assertEquals(0, count("ColumnHeader"))
        assertTrue(controls.perform(find("large.row.500003").serial, Act.REVEAL))
        draw(250.0, 126.0)
        assertEquals(3, cells)
        assertFalse(find("large.row.500003").info.offscreen)
        assertTrue(ui.key(Key("end")))
        draw(250.0, 126.0)
        assertTrue(find("large.row.999999").info.selected)
    }

    @Test fun hundredThousandTreeNodesHaveBoundedWorkAndNoRepeatedParentWalk() {
        val rows = 100_000
        var parents = 0
        val source = IndexedRows(rows, { it.toIntOrNull()?.takeIf { i -> i in 0 until rows } ?: -1 }) {
            reads++
            it
        }
        val spec = DataColumn<Int>("number", "Number") { cells++; "value-$it" }
        val model = DataModel(source, listOf(spec), Int::toString, parent = { i ->
            parents++
            if (i % 1000 == 0) null else (i - i % 1000).toString()
        })
        assertEquals(100, model.count)
        model.expandAll()
        assertEquals(rows, model.count)
        body = { tree("files", "Files", model, Size(height = 162.0), showHeader = true) }
        draw(360.0, 162.0)
        verify(3, 1, 1)
        assertEquals(4, reads)
        assertEquals(1, count("Disclosure"))
        ui.wheel(Pt(40.0, 50.0), 0.0, 42.0 * 56_789, false)
        draw(360.0, 162.0)
        verify(3, 1, 2)
        assertEquals(5, reads)
        assertTrue(find("files.row.56789").info.name.contains("第 2 级"))
        model.setExpanded("56000", false)
        draw(360.0, 162.0)
        assertEquals(3, cells)
        assertEquals(rows, parents)
    }

    @Test fun mutuallyDependentScrollBarsClampAndDisappearAndColumnsShareSurplus() {
        val model = grid(4, 2)
        body = { table("t", "Data", model, Size(height = 204.0)) }
        draw(200.0, 204.0)
        assertTrue(controls.semantics.nodes.none { it.info.role == Role.SCROLL_BAR })
        draw(199.0, 204.0)
        assertEquals(2, controls.semantics.nodes.count { it.info.role == Role.SCROLL_BAR })
        ui.wheel(Pt(20.0, 50.0), 100.0, 100.0, false)
        draw(199.0, 204.0)
        assertEquals(11.0, find("t.horizontal").info.range!!.current)
        assertEquals(10.0, find("t.vertical").info.range!!.current)
        draw(800.0, 204.0)
        assertEquals(400.0, trace["t.header.c0"].w)
        assertEquals(trace["t.header.c1"].x, trace["t.row.3.cell.c1"].x)
        assertEquals(0, controls.semantics.nodes.count { it.info.role == Role.SCROLL_BAR })
        model.replace(emptyList())
        draw(800.0, 204.0)
        assertEquals(Role.STATUS, find("t.empty").info.role)
        assertEquals(0, count("TableRow"))
        assertEquals(0, reads)
        assertFalse(ui.key(Key("down")))
    }

    @Test fun defaultControlsAdaptToShortAndTallWindowsWithoutGrowingThePage() {
        val model = grid(100_000, 3)
        body = { table("grid", "Files", model) }
        for (height in listOf(168.0, 610.0, 248.0)) {
            draw(420.0, height)
            assertEquals(height, trace["grid"].h)
            assertEquals(0.0, ui.scroll.maximum)
            assertTrue(count("TableRow") <= (height / theme.sizes.row).toInt() + 1)
        }
        body = { tree("root", "Files", model, showHeader = false) }
        draw(420.0, 166.0)
        assertEquals(166.0, trace["root"].h)
        assertEquals(0, count("ColumnHeader"))
        assertEquals(4, count("TreeRow"))
    }

    @Test fun tinyBoxesAndExtremeOffsetsStayFinite() {
        val model = grid(Int.MAX_VALUE, 5)
        body = { table("huge", "Huge", model, Size(height = 163.5)) }
        draw(152.0, 163.5)
        ui.wheel(Pt(25.0, 45.0), Double.MAX_VALUE, Double.MAX_VALUE, false)
        draw(152.0, 163.5)
        assertEquals(Int.MAX_VALUE - 1, find("huge.row.2147483646").info.index)
        assertTrue(controls.semantics.nodes.all { it.info.at.x.isFinite() && it.info.at.y.isFinite() })
        assertTrue(ui.key(Key("end")))
        assertTrue(ui.key(Key("pageDown")))
        assertEquals(Int.MAX_VALUE - 1, model.selectedIndex)
        body = { table("huge", "Huge", model, Size(height = 1.0)) }
        draw(1.0, 1.0)
        assertEquals(0, cells)
        assertEquals(0, reads)
    }
}
