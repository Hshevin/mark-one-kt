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
