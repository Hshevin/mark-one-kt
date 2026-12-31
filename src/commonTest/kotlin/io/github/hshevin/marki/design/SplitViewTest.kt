package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class SplitViewTest {
    @Test fun minimaShareOnlyTheSpaceOutsideTheGutter() {
        val split = SplitLayout(minFirst = 50.0, minSecond = 100.0)
        val area = Rect(20.0, 10.0, 126.0, 40.0)
        val boxes = split.bounds(area, .8)
        assertEquals(area.copy(w = 40.0), boxes.first)
        assertEquals(area.copy(x = 60.0, w = 6.0), boxes.divider)
        assertEquals(area.copy(x = 66.0, w = 80.0), boxes.second)
        assertEquals(boxes.low, boxes.high)
        val limited = split.copy(maxFirst = 90.0).bounds(area.copy(w = 306.0), .9)
        assertEquals(90.0, limited.first.w)
        assertEquals(.3, limited.ratio)
        assertEquals(0.0, split.bounds(area.copy(w = 2.0), .5).second.w)
        assertFailsWith<IllegalArgumentException> { SplitLayout(divider = Double.NaN) }
    }

    @Test fun previewKeepsGrabOffsetAndEscRestoresUnclampedRatio() = ReaderHost().use { h ->
        var ratio = .1
        val commits = mutableListOf<Double>()
        val split = SplitLayout(minFirst = 60.0, minSecond = 60.0)
        h.body = {
            splitView("s", "Compare", ratio, split, onPreview = { ratio = it },
                onCommit = { commits += it; ratio = it }, first = {}, second = {})
        }
        h.paint()
        assertEquals(split.bounds(h.area, ratio).second, h.trace["s/second"])
        val at = Pt(78.0, 40.0)
        assertEquals(Axis.HORIZONTAL, h.surface.resizeCursor(at))
        h.surface.press(at)
        assertEquals(.1, ratio)
        h.surface.move(Pt(108.0, 70.0))
        assertEquals(.3, ratio, .0001)
        h.paint()
        assertTrue(h.key("escape"))
        assertEquals(.1, ratio)
        assertTrue(commits.isEmpty())
        h.paint()
        h.surface.press(at, clicks = 2)
        h.surface.release(at)
        assertEquals(listOf(.5), commits)
        assertEquals(0, h.releases)
        h.paint()
        assertTrue(h.key("f6"))
        assertTrue(h.key("right"))
        assertEquals(.55, ratio)
        h.paint()
        val node = h.node("s/divider")
        assertEquals(.2, node.info.range?.minimum)
        assertTrue(h.surface.perform(node.serial, Act.SET_VALUE, ".7"))
        assertEquals(.7, ratio)
    }

    @Test fun verticalCaptureIgnoresXAndRetiresWithItsSubject() = ReaderHost().use { h ->
        var ratio = .5
        var subject = "a"
        var count = 0
        h.body = {
            splitView("s", "Compare", ratio, SplitLayout(Axis.VERTICAL), subject,
                onPreview = { ratio = it }, onCommit = { ratio = it; count++ }, first = {}, second = {})
        }
        h.paint()
        val at = Pt(80.0, 111.0)
        h.surface.press(at)
        h.surface.release(Pt(-80.0, 131.0))
        assertEquals(.6, ratio)
        h.paint()
        h.surface.press(Pt(80.0, 132.0))
        h.surface.move(at)
        subject = "b"
        h.paint()
        h.surface.release(at)
        assertEquals(.6, ratio)
        assertEquals(1, count)
    }

    @Test fun lockedDividerIsAbsentFromKeyboardTraversal() = ReaderHost().use { h ->
        h.body = {
            splitView("s", "Compare", .5, SplitLayout(minFirst = 200.0, minSecond = 200.0),
                onPreview = { fail() }, onCommit = { fail() },
                first = { button("a", "One") {} }, second = { button("b", "Two") {} })
        }
        h.paint()
        assertNull(h.surface.resizeCursor(h.area.center))
        assertTrue(h.key("f6"))
        h.paint()
        repeat(2) { assertTrue(h.key("tab")); h.paint() }
        assertEquals(h.node("s/first/a").serial, h.surface.semantics.focus)
    }
}
