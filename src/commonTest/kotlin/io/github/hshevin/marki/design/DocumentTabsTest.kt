package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class DocumentTabsTest {
    private val items = List(3) { DocumentTab("$it", "Doc $it") }
    private val row = Rect(10.5, 4.0, 288.0, 36.0)

    @Test fun hostKeepsCaptionGapsAndFractionalEdges() {
        val tabs = DocumentTabs(items, "1", reserved = 100.0)
        val boxes = tabs.bounds(row.copy(w = 388.0))
        assertFalse(boxes.compact)
        assertNull(boxes.overflow)
        assertEquals(92.0, boxes.visible.first().bounds.w)
        assertEquals("1", boxes.tabAt(Pt(106.5, 10.0))?.id)
        assertTrue(boxes.draggable(Pt(104.0, 10.0)))
        assertFalse(boxes.draggable(Pt(row.right, 10.0)))
        assertTrue(tabs.bounds(row.copy(w = 387.9)).compact)
        val fractional = DocumentTabs(items, null, DocumentTabStyle(gap = 0.0)).bounds(row.copy(w = 301.0))
        assertNull(fractional.tabAt(Pt(311.5, 16.0)))
        assertEquals("2", fractional.tabAt(fractional.visible.last().bounds.topLeft)?.id)
    }

    @Test fun snapshotDoesNotRetargetHiddenOrMissingSelection() {
        val source = items.toMutableList()
        val tabs = DocumentTabs(source, "2", forceCompact = true)
        source.clear()
        assertEquals(2, tabs.bounds(row).visible.single().index)
        assertTrue(DocumentTabs(items, "lost", forceCompact = true).bounds(row).visible.isEmpty())
        assertNull(DocumentTabs(emptyList(), null).bounds(row).overflow)
        assertEquals(12.0, tabs.bounds(row.copy(w = 12.0)).overflow?.w)
        assertNull(tabs.bounds(row.copy(w = 0.0)).overflow)
        val lone = DocumentTabs(items.take(1), null, forceCompact = true).bounds(row.copy(w = 16.0))
        assertEquals(16.0, lone.visible.single().close?.w)
        assertFailsWith<IllegalArgumentException> { DocumentTabs(items + items.first(), null) }
        assertFailsWith<IllegalArgumentException> { DocumentTabStyle(gap = 1000.0) }
    }

    @Test fun arrowsMoveFocusAndCloseNeverResumesAnInterruptedPress() = ReaderHost().use { host ->
        var selected = "0"
        var closed: String? = null
        var compact = false
        host.body = {
            documentTabs("docs", "All", DocumentTabs(items, selected, forceCompact = compact),
                onSelect = { selected = it }, onClose = { closed = it })
        }
        host.paint()
        assertTrue(host.key("f6"))
        host.paint()
        assertTrue(host.key("right"))
        host.paint()
        assertTrue(host.key("space"))
        host.paint()
        assertEquals("1", selected)
        val tab = host.node("docs/tab.1").info
        assertTrue(tab.selected)
        assertEquals(1, tab.index)
        assertEquals(3, tab.count)
        val close = host.node("docs/close.0").info.at.center
        host.surface.press(close)
        compact = true
        host.paint()
        compact = false
        host.paint()
        host.surface.release(close)
        assertNull(closed)
        val button = host.node("docs/close.1")
        assertTrue(button.info.name.contains("Doc 1"))
        assertTrue(host.surface.perform(button.serial, Act.PRESS))
        assertEquals("1", closed)
    }

    @Test fun dragSelectsOnceAndReportsSurfaceCoordinatesWithoutChangingOrder() = ReaderHost().use { host ->
        val selected = mutableListOf<String>()
        val drops = mutableListOf<DocumentDrop>()
        host.body = {
            documentTabs("docs", "All", DocumentTabs(items, selected.lastOrNull()),
                onSelect = { selected += it }, onClose = {}, onDrop = { drops += it })
        }
        host.paint()
        val targets = host.surface.targets.map { it.id }
        assertEquals(targets.size, targets.distinct().size)
        val at = host.node("docs/tab.0").info.at.center
        val to = host.node("docs/tab.1").info.at.center
        host.surface.press(at)
        host.paint()
        host.surface.release(to)
        assertEquals(listOf("0"), selected)
        assertEquals(DocumentDrop("0", "1", to, false), drops.single())
        host.paint()
        host.surface.press(at)
        host.surface.release(Pt(40.0, -90.0))
        assertTrue(drops.last().outside)
        host.paint()
        host.surface.press(at)
        host.surface.move(to)
        assertTrue(host.key("escape"))
        assertEquals(2, drops.size)
    }

    @Test fun dragSurvivesSelectionAndRedrawAndClearsBeforeDropping() = ReaderHost().use { h ->
        var selected = "2"
        val events = mutableListOf<DocumentDrop?>()
        val drops = mutableListOf<DocumentDrop>()
        h.body = {
            documentTabs("docs", "All", DocumentTabs(items, selected), onSelect = { selected = it }, onClose = {},
                onDrag = { events += it }, onDrop = { assertNull(events.last()); drops += it })
        }
        h.paint()
        val from = h.node("docs/tab.0").info.at.center
        val to = h.node("docs/tab.1").info.at.center
        val outside = Pt(22.5, -91.25)
        h.surface.press(from)
        assertEquals("0", selected)
        h.paint()
        h.surface.move(from + Pt(3.99, 0.0))
        assertTrue(events.isEmpty())
        val start = from + Pt(4.0, 0.0)
        h.surface.move(start)
        assertEquals(DocumentDrop("0", "0", start, false), events.single())
        h.paint()
        h.surface.move(to)
        assertEquals(DocumentDrop("0", "1", to, false), events.last())
        h.paint()
        h.surface.release(outside)
        val end = DocumentDrop("0", null, outside, true)
        assertEquals(end, drops.single())
        assertEquals(listOf(end, null), events.drop(2))
    }

    @Test fun dragAloneIgnoresClicksAndClearsOnceOnInterruption() = ReaderHost().use { h ->
        val events = mutableListOf<DocumentDrop?>()
        var shown = true
        h.body = {
            if (shown) documentTabs("docs", "All", DocumentTabs(items, "0"),
                onSelect = {}, onClose = {}, onDrag = { events += it })
        }
        h.paint()
        val at = h.node("docs/tab.0").info.at.center
        val to = at + Pt(6.0, 0.0)
        h.surface.press(at)
        h.surface.release(at + Pt(2.0, 0.0))
        assertTrue(events.isEmpty())
        repeat(4) { mode ->
            h.paint()
            h.surface.press(at)
            h.surface.move(to)
            h.paint()
            when (mode) {
                0 -> assertTrue(h.key("escape"))
                1 -> h.surface.cancelPointer()
                2 -> {
                    h.surface.release(to)
                    h.paint()
                }
                else -> { shown = false; h.paint() }
            }
            assertNull(events.last())
            h.surface.release(to)
            h.surface.cancelPointer()
            assertEquals(listOf(DocumentDrop("0", "0", to, false), null), events)
            events.clear()
        }
    }

    @Test fun dragAndReorderShareCaptureAndEscapeRestoresTheOriginalIndex() = ReaderHost().use { h ->
        var order = items
        val moves = mutableListOf<Int>()
        val events = mutableListOf<DocumentDrop?>()
        h.body = {
            documentTabs("docs", "All", DocumentTabs(order, "0"), onSelect = {}, onClose = {},
                onMove = { id, index ->
                    moves += index
                    order = order.toMutableList().apply { add(index, removeAt(indexOfFirst { it.id == id })) }
                }, onDrag = { events += it }, onDrop = { fail("cancelled") })
        }
        h.paint()
        val from = h.node("docs/tab.0").info.at.center
        val to = h.node("docs/tab.2").info.at.center
        h.surface.press(from)
        h.surface.move(to)
        h.paint()
        assertEquals("0", order.last().id)
        assertTrue(h.key("escape"))
        h.surface.release(to)
        assertEquals(listOf(2, 0), moves)
        assertEquals(items, order)
        assertEquals(listOf(DocumentDrop("0", "2", to, false), null), events)
    }

    @Test fun insertionPaintsOverCustomTabsWithoutChangingTargetsOrSemantics() = ReaderHost().use { h ->
        val fills = mutableListOf<Rect>()
        val recording = TestCanvas()
        val canvas = object : Canvas by MeasuredCanvas(recording) {
            override fun fill(box: Rect, color: Rgba) {
                if (color == Scheme.light.accent) fills += box.translate(recording.origin.x, recording.origin.y)
            }
        }
        fun paint(index: Int?) {
            fills.clear()
            h.surface.frame(1.25) { hits, over, pressed ->
                val scene = Scene(canvas, Scheme.light, 1.25, hits, over, pressed)
                h.surface.describe(scene, h.area) {
                    h.ui.paint(scene, h.area, Theme(false)) {
                        documentTabs("docs", "All", DocumentTabs(items, "0", insertion = index),
                            onSelect = {}, onClose = {}, drawTab = { _, _ -> fill(bounds, background) })
                    }
                }
            }
        }
        paint(null)
        assertTrue(fills.isEmpty())
        val targets = h.surface.targets.map { it.id to it.at }
        val nodes = h.surface.semantics.nodes.map { it.info.id to it.info.at }
        val strip = h.node("docs").info.at
        for (index in 0..items.size) {
            paint(index)
            val line = fills.single()
            assertEquals(if (index == 0) strip.x else strip.x + index * strip.w / 3 - 3, line.x)
            assertEquals(strip.copy(x = line.x, w = 2.0), line)
            assertEquals(targets, h.surface.targets.map { it.id to it.at })
            assertEquals(nodes, h.surface.semantics.nodes.map { it.info.id to it.info.at })
        }
    }

    @Test fun overflowUsesFullCollectionIndicesAndListsAllDocuments() = ReaderHost().use { host ->
        val many = List(100) { DocumentTab("doc-$it", "Very long ".repeat(16) + it) }
        var selected = "doc-98"
        host.body = {
            documentTabs("docs", "All", DocumentTabs(many, selected), onSelect = { selected = it }, onClose = {})
        }
        host.paint()
        assertEquals(98, host.node("docs/tab.doc-98").info.index)
        assertEquals(100, host.node("docs").info.count)
        assertTrue(host.surface.perform(host.node("docs/all").serial, Act.PRESS))
        host.paint()
        assertTrue(host.ui.menuOpen)
        val menu = host.node("docs/all.menu").info
        assertEquals(100, menu.count)
        host.surface.wheel(menu.at.center, 0.0, 88.0)
        host.paint()
        assertTrue(host.node("docs/all.menu-scroll").info.range!!.current > 0)
        assertTrue(host.key("end"))
        host.paint()
        assertTrue(host.key("enter"))
        assertEquals("doc-99", selected)
    }
}
