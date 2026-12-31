package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class DocumentGeometryTest {
    private val area = Rect(8.0, 5.0, 610.0, 35.0)
    private val tabs = List(10) { DocumentTab("doc/$it", "Same title") }
    private val style = DocumentTabStyle()

    @Test fun equalPitchesIncludeGapsAndOnlyClosableDocumentsReserveAnAction() {
        val pair = DocumentTabs(listOf(tabs[0], tabs[1].copy(closable = false)), tabs[1].id).bounds(area)
        val first = pair.visible.first()
        assertEquals(Rect(8.0, 5.0, 196.0, 35.0), first.bounds)
        assertEquals(Rect(176.0, 5.0, 28.0, 35.0), first.close)
        assertSame(first, pair.tabAt(assertNotNull(first.close).center))
        assertEquals(Rect(208.0, 5.0, 196.0, 35.0), pair.visible[1].bounds)
        assertNull(pair.visible[1].close)
        assertEquals(tabs[1].id, pair.tabAt(Pt(387.0, 22.5))?.id)
        for (x in listOf(7.0, 204.0, 206.0, 404.0, 607.0)) assertNull(pair.tabAt(Pt(x, 15.0)))
        assertNull(pair.tabAt(Pt(8.0, area.bottom)))
    }

    @Test fun compactLimitsIncludeTheExactMinimumAndKeepOneCloseTargetEvenAtHalfAPixel() {
        val six = DocumentTabs(tabs.take(6), tabs[4].id)
        assertEquals(List(6) { 92.0 }, six.bounds(area.copy(w = 576.0)).visible.map { it.bounds.w })
        assertEquals(4, six.bounds(area.copy(w = 575.75)).visible.single().index)
        val many = DocumentTabs(tabs, tabs[8].id)
        val normal = many.bounds(area)
        assertEquals(Rect(8.0, 5.0, 316.0, 35.0), normal.visible.single().bounds)
        assertEquals(Rect(328.0, 5.0, 36.0, 35.0), normal.overflow)
        assertEquals(172.0, many.bounds(area.copy(w = 200.0)).overflow?.x)
        for (width in listOf(.5, 4.0, 19.0, 80.0, 260.0, 610.0)) {
            val one = DocumentTabs(tabs.take(1), tabs[0].id, forceCompact = true).bounds(area.copy(w = width))
            assertNull(one.overflow)
            val slot = one.visible.single()
            val close = assertNotNull(slot.close)
            assertTrue(close.w > 0 && close.right <= area.x + width)
            assertSame(slot, one.tabAt(close.center))
        }
    }

    @Test fun documentsSnapshotTitleOrderAndIdentityAndRejectPhantomTargets() {
        val order = tabs.take(2).toMutableList()
        val before = DocumentTabs(order, order.first().id)
        order[0] = order[0].copy(title = "Renamed")
        order.reverse()
        val after = DocumentTabs(order, tabs[0].id)
        order.clear()
        assertEquals("Same title", before.items[0].title)
        assertEquals("Renamed", after.items.last().title)
        assertEquals(tabs[0].id, before.bounds(area).tabAt(area.topLeft)?.id)
        assertEquals(tabs[1].id, after.bounds(area).tabAt(area.topLeft)?.id)
        assertEquals(tabs[0].id, after.bounds(area).tabAt(Pt(area.x + style.maxPitch, area.y))?.id)
        for (missing in listOf(null, "gone")) {
            val compact = DocumentTabs(tabs, missing).bounds(area)
            assertTrue(compact.visible.isEmpty())
            assertEquals(area.topLeft, compact.overflow?.topLeft)
        }
        for (dimension in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            for (box in listOf(area.copy(w = dimension), area.copy(h = dimension))) {
                val strip = before.bounds(box)
                assertTrue(strip.visible.isEmpty())
                assertNull(strip.overflow)
                assertNull(strip.tabAt(area.topLeft))
            }
        }
        val fractional = Rect(8.25, 5.5, 374.0, 33.5)
        val strip = DocumentTabs(tabs.take(3), null, style.copy(gap = 0.0)).bounds(fractional)
        assertNull(strip.tabAt(Pt(fractional.right, fractional.y)))
        for (slot in strip.visible) {
            assertSame(slot, strip.tabAt(slot.bounds.topLeft))
            assertTrue(slot.bounds.right <= fractional.right)
            assertEquals(374.0 / 3, slot.bounds.w, 1e-10)
        }
    }

    @Test fun nativeTakeoverAndReplacementRetireTheBodyAndClosePress() = ReaderHost().use { h ->
        val calls = mutableListOf<String>()
        var doc = tabs[0]
        h.body = {
            documentTabs("docs", "All", DocumentTabs(listOf(doc), doc.id),
                onSelect = { calls += "select $it" }, onClose = { calls += it })
        }
        h.paint()
        val slot = DocumentTabs(listOf(doc), doc.id).bounds(h.area.copy(h = 36.0)).visible.single()
        val body = slot.bounds.center
        h.surface.press(body)
        h.surface.cancelPointer()
        h.surface.release(body)
        val close = assertNotNull(slot.close).center
        h.surface.press(close)
        doc = tabs[1]
        h.paint()
        h.surface.release(close)
        assertTrue(calls.isEmpty())
        h.surface.press(close)
        h.surface.release(close)
        assertEquals(listOf(doc.id), calls)
    }

    @Test fun insertionUsesFullPitchesAndExcludesTheCaptionAndOuterEdges() {
        val box = Rect(8.25, 5.5, 390.75, 33.5)
        val strip = DocumentTabs(tabs.take(3), null, reserved = 16.5).bounds(box)
        fun at(x: Double) = strip.insertionAt(Pt(x, box.y))
        assertNull(at(8.24))
        assertEquals(0, at(8.25))
        assertEquals(0, at(70.62))
        assertEquals(1, at(70.625))
        assertEquals(1, at(131.0))
        assertEquals(2, at(195.375))
        assertEquals(3, at(382.49))
        assertNull(at(382.5))
        assertNull(strip.insertionAt(Pt(box.x, box.y - .01)))
        assertNull(strip.insertionAt(Pt(box.x, box.bottom)))
        assertEquals(2, DocumentTabs(tabs.take(2), null).bounds(area).insertionAt(area.topLeft + Pt(600.0, 1.0)))
        val empty = DocumentTabs(emptyList(), null, insertion = 0)
        assertEquals(0, empty.bounds(area).insertionAt(area.center))
        assertNull(empty.bounds(area.copy(w = 0.0)).insertionAt(area.topLeft))
        for (invalid in listOf(-1, tabs.size + 1))
            assertFailsWith<IllegalArgumentException> { DocumentTabs(tabs, null, insertion = invalid) }
    }

    @Test fun compactInsertionDistinguishesTheCurrentDocumentFromTheEndOfTheList() {
        val compact = DocumentTabs(tabs, tabs[4].id, reserved = 50.0).bounds(area)
        fun at(x: Double) = compact.insertionAt(Pt(x, area.y))
        assertEquals(4, at(8.0))
        assertEquals(4, at(167.99))
        assertEquals(5, at(168.0))
        assertEquals(5, at(327.99))
        assertEquals(10, at(328.0))
        assertEquals(10, at(567.99))
        assertNull(at(568.0))
        assertEquals(10, DocumentTabs(tabs, null).bounds(area).insertionAt(area.topLeft))
        assertEquals(10, DocumentTabs(tabs, tabs[0].id).bounds(area.copy(w = 30.0)).insertionAt(area.topLeft))
        assertEquals(8.0, compact.insertionLine(4)?.left)
        assertEquals(326.0, compact.insertionLine(5)?.centerX)
        assertEquals(364.0, compact.insertionLine(10)?.centerX)
    }

    @Test fun invalidIdentitiesAndMetricsAreRejected() {
        assertFailsWith<IllegalArgumentException> { DocumentTab(" ", "Empty id") }
        assertFailsWith<IllegalArgumentException> { DocumentTabs(listOf(tabs[0], tabs[0].copy(title = "Other")), null) }
        assertFailsWith<IllegalArgumentException> { style.copy(minPitch = 0.0) }
        assertFailsWith<IllegalArgumentException> { style.copy(maxPitch = 80.0) }
        assertFailsWith<IllegalArgumentException> { style.copy(compactPitch = Double.NaN) }
        assertFailsWith<IllegalArgumentException> { style.copy(gap = style.minPitch) }
        assertFailsWith<IllegalArgumentException> { style.copy(closeWidth = 0.0) }
        assertFailsWith<IllegalArgumentException> { style.copy(overflowWidth = 0.0) }
    }
}
