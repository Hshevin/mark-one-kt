package io.github.hshevin.marki

import kotlin.test.*

class SnapTest {
    private val edges = SnapOptions(centers = false, equalSpacing = false, distances = false)
    private val spacing = SnapOptions(edges = false, centers = false)
    private fun box(x: Double, y: Double = 0.0) = Rect(x, y, 20.0, 20.0)
    private fun target(id: String, x: Double, y: Double = 110.0, priority: Int = 0) =
        SnapTarget(id, box(x, y), priority)

    @Test fun independentAxesHaveDifferentReferencesAndDrawFromTheFinalBounds() {
        val a = target("column", 100.0, 210.0)
        val b = SnapTarget("row", Rect(206.0, 59.0, 36.0, 62.0))
        val raw = box(103.0, 84.0)
        val match = SnapSession().solve(raw, listOf(a, b, SnapTarget("me", raw)), movingId = "me")
        assertEquals(box(100.0, 80.0), match.bounds)
        assertEquals(SnapMatch(SnapKind.EDGE, -3.0, 100.0, listOf("column")), match.x)
        assertEquals(SnapMatch(SnapKind.CENTER, -4.0, 90.0, listOf("row")), match.y)
        assertEquals(listOf(
            SnapGuide(Axis.HORIZONTAL, Pt(100.0, 80.0), Pt(100.0, 230.0), SnapKind.EDGE),
            SnapGuide(Axis.VERTICAL, Pt(100.0, 90.0), Pt(242.0, 90.0), SnapKind.CENTER),
        ), match.guides)
        val touching = SnapSession(edges).solve(box(123.0), listOf(a))
        assertEquals(box(120.0), touching.bounds)
    }

    @Test fun heldEdgeWinsUntilLeaveThresholdBypassAndRemovalClearTheLatch() {
        val session = SnapSession(edges)
        val targets = listOf(target("a", 100.0), target("b", 110.0))
        fun snap(x: Double, bypass: Boolean = false) = session.solve(box(x), targets, bypass = bypass)
        val one = targets.take(1)
        assertNull(session.solve(box(93.99), one).x)
        assertEquals(100.0, session.solve(box(94.0), one).bounds.x)
        assertEquals(100.0, snap(109.0).bounds.x)
        assertEquals(100.0, snap(110.0).bounds.x)
        assertEquals(110.0, snap(110.01).bounds.x)
        assertEquals(SnapResult(box(107.0)), snap(107.0, true))
        assertEquals(100.0, snap(103.0).bounds.x)
        assertNull(session.solve(box(103.0), listOf(targets[1])).x)
        assertEquals(110.0, snap(109.0).bounds.x)
        session.reset()
        assertEquals(100.0, snap(101.0).bounds.x)
        assertEquals(102.0, session.solve(box(102.0), listOf(target("a", 102.0))).bounds.x)
    }

    @Test fun orderIndependentTiesUseDistanceBandThenPriorityThenKindThenStableId() {
        val raw = box(100.0)
        val first = target("first", 101.0)
        val second = target("second", 99.0)
        val far = target("far", 103.0, priority = 99)
        val close = target("close", 102.0, priority = 1)
        val refs = listOf(first, second, far)
        val order = listOf(refs, refs.reversed(), listOf(far, first, second))
        for (targets in order) {
            assertEquals(first.id, SnapSession(edges).solve(raw, targets).x!!.targetIds.single())
            assertEquals(close.id, SnapSession(edges).solve(raw, targets + close).x!!.targetIds.single())
        }
        val grid = SnapGrid(10.0)
        assertEquals(SnapKind.EDGE, SnapSession(edges.copy(grid = grid)).solve(raw, refs).x?.kind)
        assertEquals(SnapKind.GRID, SnapSession(edges.copy(grid = grid, tie = 0.0)).solve(raw, refs).x?.kind)
    }

    @Test fun gridRemembersAnExactLineEvenWhenNeighborsBecomeCloser() {
        val options = SnapOptions(grid = SnapGrid(Pt(8.0, 25.0), Pt(3.0, -4.0)))
        val session = SnapSession(options)
        fun at(x: Double) = session.solve(box(x, 19.0), emptyList())
        assertEquals(box(-5.0, 21.0), at(-4.0).bounds)
        assertEquals(-5.0, at(3.0).bounds.x)
        assertEquals(3.0, at(5.01).bounds.x)
        assertEquals(SnapKind.GRID, at(6.0).y?.kind)
        assertEquals(SnapResult(box(2.0)), SnapSession(options.copy(enabled = false)).solve(box(2.0), emptyList()))
    }

    @Test fun equalGapsCanBeInsertedOrRepeatedInAllDirections() {
        val refs = listOf(target("a", 0.0, 20.0), target("b", 80.0, 20.0))
        for ((proposal, expected) in listOf(43.0 to 40.0, -78.0 to -80.0, 164.0 to 160.0)) {
            val result = SnapSession(spacing).solve(box(proposal, 20.0), refs)
            assertEquals(expected, result.bounds.x)
            assertEquals(SnapKind.SPACING, result.x?.kind)
            assertEquals(listOf("a", "b"), result.x?.targetIds)
            assertEquals(2, result.guides.size)
            assertTrue(result.distances.all { it.equal })
            val gap = if (expected == 40.0) 20.0 else 60.0
            assertEquals(listOf(gap, gap), result.distances.map { it.value })
            val column = refs.map { target(it.id, 20.0, it.bounds.x) }
            val vertical = SnapSession(spacing).solve(box(20.0, proposal), column)
            assertEquals(expected, vertical.bounds.y)
            assertNull(vertical.x)
            assertEquals(listOf(gap, gap), vertical.distances.map { it.value })
        }
        val offRow = SnapSession(spacing).solve(box(42.0, 110.0), refs)
        assertNull(offRow.x)
        assertTrue(offRow.distances.isEmpty())
        assertTrue(SnapSession(spacing.copy(distances = false)).solve(box(42.0, 20.0), refs).distances.isEmpty())
    }

    @Test fun measurementsUseNearestVisibleNeighborsAndIgnoreArtboardAndSelf() {
        val raw = box(50.0, 50.0)
        val targets = listOf(SnapTarget("board", box(27.0, 50.0), measure = false),
            target("self", 28.0, 50.0), target("a", 0.0, 50.0), target("b", 20.0, 50.0),
            target("above", 50.0, 5.0), target("off", 29.0, 0.0))
        val result = SnapSession(spacing).solve(raw, targets, movingId = "self")
        assertEquals(raw, result.bounds)
        assertEquals(listOf(10.0, 25.0), result.distances.map { it.value })
        assertTrue(result.distances.none { it.equal })
    }

    @Test fun logicalThresholdsAreStableAcrossDpiZoomAndPan() {
        for (density in listOf(1.0, 1.25, 2.0, 3.0)) for (zoom in listOf(.25, 1.0, 2.0, 4.0)) {
            val origin = Pt(40.0, -20.0)
            val transform = SnapTransform.fromPixels(zoom * density, density, origin * density)
            val original = Pt(-46.0, 30.0)
            assertEquals(original, transform.document(transform.screen(original)))
            val raw = Rect(90.0, 0.0, 100.0, 100.0)
            val reference = listOf(SnapTarget("ref", raw.translate(6.0 / zoom, 900.0)))
            val session = SnapSession(edges)
            val result = session.solve(raw, reference, transform.zoom)
            assertEquals(6.0, result.x!!.delta * zoom)
            assertEquals(10.0, session.solve(raw.translate(-4 / zoom, 0.0), reference, zoom).x!!.delta * zoom)
            assertNull(session.solve(raw.translate(-4.1 / zoom, 0.0), reference, zoom).x)
        }
    }

    @Test fun invalidInputsCannotPoisonTheNextGesture() {
        assertFailsWith<IllegalArgumentException> { SnapOptions(leave = 5.0) }
        assertFailsWith<IllegalArgumentException> { SnapGrid(0.0) }
        assertFailsWith<IllegalArgumentException> { SnapTransform.fromPixels(1.0, Double.NaN) }
        val s = SnapSession()
        assertFailsWith<IllegalArgumentException> { s.solve(box(2.0), emptyList(), zoom = 0.0) }
        assertFailsWith<IllegalArgumentException> { s.solve(box(Double.NaN), emptyList()) }
        val target = target("x", 2.0)
        assertFailsWith<IllegalArgumentException> { s.solve(box(1.0), listOf(target, target)) }
        assertEquals(2.0, s.solve(box(1.0), listOf(target)).bounds.x)
    }
}
