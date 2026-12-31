package io.github.hshevin.marki

import kotlin.test.*

class TabStripTest {
    private val area = Rect(8.0, 5.0, 610.0, 35.0)
    private val style = TabStripStyle(
        minPitch = 96.0, maxPitch = 200.0, compactMaxPitch = 320.0, gap = 4.0,
        labelInset = 11.0, closeSize = 22.0, closeInset = 5.0, overflowWidth = 36.0,
    )
    private val tabs = List(10) { TabItem("doc/$it", "Same title") }

    @Test fun aCloseButtonThatLeftTheStripCannotResumeAnEarlierPress() {
        val controls = Controls {}
        var closes = 0
        fun frame(compact: Boolean): Rect? {
            val strip = TabStrip(area, tabs.take(2), tabs[1].id, style, forceCompact = compact)
            val scene = controls.scene(TestCanvas(), palette, 1.0)
            for (slot in strip.visible) {
                val tab = slot.item
                scene.item("tab/${tab.id}", slot.bounds, tab.title, subject = tab.id) { fail("tab selected") }
                scene.item("close/${tab.id}", checkNotNull(slot.close), "×", role = Role.BUTTON, subject = tab.id) { closes++ }
            }
            return strip.visible.firstOrNull { it.item == tabs.first() }?.close
        }
        val point = assertNotNull(frame(false)).center
        assertTrue(controls.press(point))
        assertNull(frame(true))
        frame(false)
        assertTrue(controls.pressed)
        assertNull(controls.pressedId)
        controls.release(point)
        assertFalse(controls.pressed)
        assertEquals(0, closes)
        assertTrue(controls.press(point))
        frame(false)
        controls.release(point)
        assertEquals(1, closes)
    }

    @Test fun equalPitchIncludesTheGapAndKeepsTitleAndCloseInHostCoordinates() {
        val first = tabs.first()
        val single = TabStrip(area, listOf(first), first.id, style)
        assertFalse(single.compact)
        assertNull(single.overflow)
        assertEquals(200.0, single.pitch)
        val slot = single.visible.single()
        assertTrue(slot.selected)
        assertEquals(Rect(8.0, 5.0, 196.0, 35.0), slot.bounds)
        assertEquals(Rect(19.0, 5.0, 153.0, 35.0), slot.label)
        assertEquals(Rect(177.0, 11.5, 22.0, 22.0), slot.close)
        assertEquals(TabHit.Body(first.id), single.hit(slot.label.center))
        assertEquals(TabHit.Close(first.id), single.hit(assertNotNull(slot.close).center))

        val second = tabs[1].copy(closable = false)
        val pair = TabStrip(area, listOf(first, second), second.id, style)
        assertEquals(single.pitch, pair.pitch)
        assertFalse(pair.visible[0].selected)
        assertTrue(pair.visible[1].selected)
        assertEquals(Rect(208.0, 5.0, 196.0, 35.0), pair.visible[1].bounds)
        assertEquals(Rect(219.0, 5.0, 174.0, 35.0), pair.visible[1].label)
        assertNull(pair.visible[1].close)
        assertEquals(TabHit.Body(second.id), pair.hit(Pt(387.0, 22.5)))
        for (x in listOf(7.0, 204.0, 206.0, 404.0, 607.0)) assertNull(pair.hit(Pt(x, 15.0)))
        assertNull(pair.hit(Pt(8.0, area.bottom)))
    }

    @Test fun minimumPitchIsInclusiveAndOnlyCompactGroupsGetAList() {
        val full = TabStrip(area.copy(w = 576.0), tabs.take(6), tabs[4].id, style)
        assertFalse(full.compact)
        assertNull(full.overflow)
        assertEquals(96.0, full.pitch)
        assertEquals(List(6) { 92.0 }, full.visible.map { it.bounds.w })
        val tight = TabStrip(area.copy(w = 575.75), tabs.take(6), tabs[4].id, style)
        assertTrue(tight.compact)
        assertSame(tabs[4], tight.visible.single().item)
        val many = TabStrip(area, tabs, tabs[8].id, style)
        assertTrue(many.compact)
        assertEquals(320.0, many.pitch)
        assertSame(tabs[8], many.visible.single().item)
        assertEquals(Rect(8.0, 5.0, 316.0, 35.0), many.visible.single().bounds)
        assertEquals(Rect(328.0, 5.0, 36.0, 35.0), many.overflow)
        assertNull(many.hit(Pt(325.0, 15.0)))
        assertEquals(TabHit.Overflow, many.hit(assertNotNull(many.overflow).center))
        assertNull(many.hit(Pt(364.0, 15.0)))
        assertEquals(164.0, TabStrip(area.copy(w = 200.0), tabs, tabs[3].id, style).pitch)
    }

    @Test fun hostCanForceCompactAndASingleTabRetainsItsCloseButton() {
        val forced = TabStrip(area, tabs.take(2), tabs[1].id, style, forceCompact = true)
        assertTrue(forced.compact)
        assertSame(tabs[1], forced.visible.single().item)
        assertNotNull(forced.overflow)
        for (width in listOf(0.5, 4.0, 19.0, 80.0, 260.0, 610.0)) {
            val one = TabStrip(area.copy(w = width), tabs.take(1), tabs[0].id, style, forceCompact = true)
            assertTrue(one.compact)
            assertNull(one.overflow)
            assertEquals(minOf(320.0, width), one.pitch)
            val slot = one.visible.single()
            val close = assertNotNull(slot.close)
            assertTrue(close.w > 0 && close.w == close.h && slot.label.right <= close.left)
            assertEquals(TabHit.Close(tabs[0].id), one.hit(close.center))
        }
    }

    @Test fun theSnapshotSurvivesRenameRemovalReorderAndAStaleSelection() {
        val order = tabs.take(2).toMutableList()
        val before = TabStrip(area, order, order[0].id)
        order[0] = order[0].copy(title = "Renamed")
        order.reverse()
        val after = TabStrip(area, order, tabs[0].id)
        order.clear()
        assertEquals("Same title", before.visible.first().item.title)
        assertEquals("Renamed", after.visible.last().item.title)
        assertTrue(after.visible.last().selected)
        assertEquals(TabHit.Body(tabs[0].id), before.hit(area.topLeft))
        assertEquals(TabHit.Body(tabs[1].id), after.hit(area.topLeft))
        assertEquals(TabHit.Body(tabs[0].id), after.hit(Pt(area.x + after.pitch, area.y)))
        assertTrue(TabStrip(area, tabs.take(2), "gone").visible.none { it.selected })
        for (missing in listOf(null, "gone")) {
            val compact = TabStrip(area, tabs, missing, style)
            assertTrue(compact.visible.isEmpty())
            assertEquals(0.0, compact.pitch)
            assertEquals(TabHit.Overflow, compact.hit(area.topLeft))
        }
    }

    @Test fun emptyAndUndersizedHostsNeverOfferPhantomTargets() {
        val empty = TabStrip(area, emptyList(), null, forceCompact = true)
        assertNull(empty.overflow)
        assertTrue(empty.visible.isEmpty())
        assertEquals(0.0, empty.pitch)
        for (dimension in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            for (box in listOf(area.copy(w = dimension), area.copy(h = dimension))) {
                val strip = TabStrip(box, tabs, tabs.first().id)
                assertTrue(strip.visible.isEmpty())
                assertNull(strip.overflow)
                assertNull(strip.hit(area.topLeft))
            }
        }
        val small = TabStrip(area.copy(w = 22.0), tabs, tabs.first().id, style)
        assertTrue(small.visible.isEmpty())
        assertEquals(area.copy(w = 22.0), small.overflow)
        assertEquals(TabHit.Overflow, small.hit(area.topLeft))
        assertNull(small.hit(Pt(Double.NaN, area.y)))
    }

    @Test fun fractionalPitchesNeverClaimTheHostsRightEdgeOrTheNextTab() {
        val box = Rect(8.25, 5.5, 374.0, 33.5)
        val strip = TabStrip(box, tabs.take(3), tabs[2].id)
        assertEquals(374.0 / 3, strip.pitch)
        assertNull(strip.hit(Pt(box.right, box.centerY)))
        for (slot in strip.visible) {
            assertEquals(TabHit.Body(slot.item.id), strip.hit(slot.bounds.topLeft))
            assertTrue(slot.bounds.right <= box.right)
            assertEquals(strip.pitch, slot.bounds.w, 1e-10)
        }
    }

    @Test fun aNativeDragCanTakeOverAndReplacementTabsNeverInheritAPress() {
        val controls = Controls {}
        val calls = mutableListOf<TabHit>()
        fun layout(item: TabItem): TabStrip {
            val strip = TabStrip(area, listOf(item), item.id, style)
            val slot = strip.visible.single()
            val scene = controls.scene(TestCanvas(), palette, 1.5)
            scene.item("tab/${item.id}", slot.bounds, item.title, selected = slot.selected) {
                calls += TabHit.Body(item.id)
            }
            slot.close?.let { at ->
                scene.item("close/${item.id}", at, "Close ${item.title}", role = Role.BUTTON) {
                    calls += TabHit.Close(item.id)
                }
            }
            return strip
        }
        val old = layout(tabs[0])
        val body = old.visible.single().label.center
        assertEquals(TabHit.Body(tabs[0].id), old.hit(body))
        assertTrue(controls.press(body))
        controls.cancel() // Native drag takes ownership.
        controls.release(body)
        val close = assertNotNull(old.visible.single().close).center
        assertTrue(controls.press(close))
        val replacement = layout(tabs[1])
        controls.release(close)
        assertTrue(calls.isEmpty())
        assertTrue(controls.press(close))
        controls.release(close)
        assertEquals(listOf(replacement.hit(close)), calls)
    }

    @Test fun invalidIdentitiesAndMetricsAreRejected() {
        assertFailsWith<IllegalArgumentException> { TabItem(" ", "Empty id") }
        assertFailsWith<IllegalArgumentException> { TabStrip(area, listOf(tabs[0], tabs[0].copy(title = "Other")), null) }
        assertFailsWith<IllegalArgumentException> { style.copy(minPitch = 0.0) }
        assertFailsWith<IllegalArgumentException> { style.copy(maxPitch = 80.0) }
        assertFailsWith<IllegalArgumentException> { style.copy(compactMaxPitch = Double.NaN) }
        assertFailsWith<IllegalArgumentException> { style.copy(gap = style.minPitch) }
        assertFailsWith<IllegalArgumentException> { style.copy(closeInset = -1.0) }
        assertFailsWith<IllegalArgumentException> { style.copy(closeSize = 0.0) }
        assertFailsWith<IllegalArgumentException> { style.copy(labelInset = Double.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { style.copy(overflowWidth = 0.0) }
    }
}
