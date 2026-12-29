package io.github.hshevin.marki

import kotlin.native.concurrent.*
import kotlin.test.*

class ToolWindowTest {
    private val start = Rect(-230.5, 19.25, 200.0, 100.0)

    @Test fun cornersWinAndThicknessUsesTheSameUnitsAsTheFrame() {
        for (scale in listOf(1.0, 1.25, 1.5, 2.0)) {
            val box = Rect(start.x, start.y, 200 * scale, 100 * scale)
            fun hit(x: Double, y: Double) = ResizeEdge.hit(box, box.topLeft + Pt(x, y) * scale, 5 * scale)
            assertEquals(ResizeEdge.TOP_LEFT, hit(0.0, 4.99))
            assertEquals(ResizeEdge.TOP_RIGHT, hit(200.0, 0.0))
            assertEquals(ResizeEdge.BOTTOM_LEFT, hit(1.0, 100.0))
            assertEquals(ResizeEdge.BOTTOM_RIGHT, hit(199.0, 96.0))
            assertEquals(ResizeEdge.LEFT, hit(0.1, 18.0))
            assertEquals(ResizeEdge.RIGHT, hit(199.0, 50.0))
            assertEquals(ResizeEdge.TOP, hit(120.0, 0.0))
            assertEquals(ResizeEdge.BOTTOM, hit(5.0, 98.0))
            assertNull(hit(-0.1, 20.0))
            assertNull(hit(200.1, 20.0))
            assertNull(hit(5.0, 5.0))
            assertNull(hit(50.0, 40.0))
        }
        val thin = Rect(0.0, 0.0, 3.0, 420.0)
        assertEquals(ResizeEdge.RIGHT, ResizeEdge.hit(thin, Pt(1.75, 200.0), 4.0))
        assertEquals(ResizeEdge.LEFT, ResizeEdge.hit(thin, Pt(1.25, 200.0), 4.0))
        assertNull(ResizeEdge.hit(thin, Pt.ZERO, 0.0))
        assertNull(ResizeEdge.hit(thin, Pt.ZERO, Double.NaN))
        assertNull(ResizeEdge.hit(thin.copy(w = 0.0), Pt.ZERO, 2.0))
    }

    @Test fun totalMotionAnchorsTheOppositeEdgeAndCannotFlipTheWindow() {
        val limits = ResizeLimits(Pt(24.0, 36.0), Pt(512.0, 480.0))
        for (edge in ResizeEdge.entries) {
            val x = edge.dx
            val y = edge.dy
            for (distance in listOf(-5000.0, -0.375, 0.0, 8.5, 2000.0)) {
                val r = edge.resize(start, Pt(x * distance, y * distance), limits)
                assertEquals(if (x == 0) 200.0 else (200 + distance).coerceIn(24.0, 512.0), r.w)
                assertEquals(if (y == 0) 100.0 else (100 + distance).coerceIn(36.0, 480.0), r.h)
                assertEquals(start.centerX - x * start.w / 2, r.centerX - x * r.w / 2, 1e-9)
                assertEquals(start.centerY - y * start.h / 2, r.centerY - y * r.h / 2, 1e-9)
            }
        }
        val narrow = ResizeEdge.LEFT.resize(start.copy(w = 30.0, h = 420.0), Pt(60.0, 100.0), limits)
        assertEquals(24.0, narrow.w)
        assertEquals(420.0, narrow.h)
    }

    @Test fun aFixedAspectUsesBothAxesOnlyForCornersAndRespectsBothBounds() {
        val wide = ResizeLimits(Pt(12.0, 40.0), Pt(600.0, 160.0), 2.0)
        assertEquals(Rect(start.x, start.y - 5, 220.0, 110.0), ResizeEdge.RIGHT.resize(start, Pt(20.0, 70.0), wide))
        assertEquals(220.0, ResizeEdge.BOTTOM_RIGHT.resize(start, Pt(25.0, 0.0), wide).w)
        for (ratio in listOf(2.0, 0.5, 1.0, 3.0 / 420)) {
            val limits = ResizeLimits(Pt(3.0, 40.0), Pt(600.0, 900.0), ratio)
            for (edge in ResizeEdge.entries) for (d in listOf(3000.0, -3000.0, 11.25)) {
                val r = edge.resize(start, Pt(edge.dx * d, edge.dy * d), limits)
                assertTrue(r.w in 3.0..600.0 && r.h in 40.0..900.0)
                assertEquals(ratio, r.w / r.h, 1e-10)
                assertEquals(start.centerX - edge.dx * 100, r.centerX - edge.dx * r.w / 2, 1e-9)
                assertEquals(start.centerY - edge.dy * 50, r.centerY - edge.dy * r.h / 2, 1e-9)
            }
        }
        assertFailsWith<IllegalArgumentException> { ResizeLimits(Pt.ZERO) }
        assertFailsWith<IllegalArgumentException> { ResizeLimits(maximum = Pt(Double.NaN, 5.0)) }
        assertFailsWith<IllegalArgumentException> { ResizeLimits(aspectRatio = Double.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { ResizeLimits(Pt(24.0, 420.0), Pt(300.0, 500.0), 3.0 / 420) }
        assertFailsWith<IllegalArgumentException> { ResizeEdge.TOP.resize(start, Pt(Double.NaN, 1.0)) }
        assertNull(Rect(0.0, 0.0, Int.MAX_VALUE + 1.0, 30.0).integerToolFrame())
        assertEquals(Rect(0.0, 5.0, 1.0, 1.0), Rect(-0.5, 4.5, 1.0, 1.0).integerToolFrame())
    }

    private class Host(var frame: Rect, override val resizeMode: ResizeMode = ResizeMode.HOST) : ToolPeer {
        var onPlace: () -> Unit = {}
        var onToggle: (Boolean) -> Unit = { mousePassthrough = it }
        var changes = 0
        override var mousePassthrough: Boolean? = null
        override fun applyMousePassthrough(enabled: Boolean) {
            changes++
            onToggle(enabled)
        }
        var requests = 0
        var releases = 0
        var moves = 0
        override var live = true
        override val size get() = Pt(frame.w, frame.h)
        override val bounds get() = frame.takeIf { resizeMode == ResizeMode.HOST }
        override fun place(frame: Rect): Boolean {
            moves++
            this.frame = frame
            onPlace()
            return true
        }
        override fun requestResize(edge: ResizeEdge, button: Int, timestamp: UInt): Boolean {
            requests++
            return edge == ResizeEdge.TOP && button == 1 && timestamp == 93u
        }
        override fun close() { releases++ }
    }

    @Test fun localMotionAfterMovingTheOriginDoesNotAccumulateAndCancelRestores() {
        val peer = Host(start)
        val tool = ToolWindow(peer)
        val press = Pt(1.0, 2.0)
        val edge = assertNotNull(tool.hit(press, 6.0))
        assertEquals(ResizeMode.UNAVAILABLE, tool.beginResize(edge, Pt(-0.1, 0.0)))
        assertEquals(ResizeMode.HOST, tool.beginResize(edge, press))
        assertEquals(ResizeMode.UNAVAILABLE, tool.beginResize(ResizeEdge.BOTTOM, Pt.ZERO))
        assertTrue(tool.resizeTo(press + Pt(30.0, 20.0)))
        assertEquals(Pt(170.0, 80.0), tool.size)
        assertTrue(tool.resizeTo(press + Pt(5.0, 0.0)))
        assertEquals(Pt(165.0, 80.0), tool.size)
        assertTrue(tool.resizeBy(Pt(35.0, 20.0)))
        assertEquals(Pt(165.0, 80.0), tool.size)
        assertFalse(tool.resizeBy(Pt(10.0, Double.NEGATIVE_INFINITY)))
        assertTrue(tool.endResize(cancel = true))
        assertEquals(start, tool.bounds)
        assertFalse(tool.resizeTo(press))
        assertFalse(tool.endResize())
        tool.close()
        tool.close()
        assertEquals(1, peer.releases)
        assertFalse(tool.live)
        assertNull(tool.size)
        assertNull(tool.bounds)
        assertNull(tool.hit(press, 6.0))
        assertEquals(ResizeMode.UNAVAILABLE, tool.beginResize(edge, press))
    }

    @Test fun passthroughIsOptionalScopedAndCanBeRestoredWithoutDetaching() {
        val unsupported = Host(start)
        ToolWindow(unsupported).use { tool ->
            assertNull(tool.mousePassthrough)
            assertFalse(tool.setMousePassthrough(true))
            assertFalse(tool.restoreMousePassthrough())
            assertEquals(0, unsupported.changes)
        }
        for (initial in listOf(false, true)) {
            val host = Host(start).apply { mousePassthrough = initial }
            val tool = ToolWindow(host)
            assertEquals(initial, tool.mousePassthrough)
            assertTrue(tool.setMousePassthrough(initial))
            assertEquals(0, host.changes)
            assertTrue(tool.setMousePassthrough(!initial))
            assertTrue(tool.setMousePassthrough(!initial))
            assertEquals(1, host.changes)
            assertEquals(!initial, tool.mousePassthrough)
            assertTrue(tool.restoreMousePassthrough())
            assertTrue(tool.restoreMousePassthrough())
            assertEquals(2, host.changes)
            assertEquals(initial, tool.mousePassthrough)
            assertTrue(tool.setMousePassthrough(!initial))
            tool.close()
            tool.close()
            assertEquals(initial, host.mousePassthrough)
            assertEquals(4, host.changes)
            assertNull(tool.mousePassthrough)
            assertFalse(tool.setMousePassthrough(initial))
            assertFalse(tool.restoreMousePassthrough())
        }
    }

    @Test fun failedWritesAreObservableAndNativeReentryCannotLeaveTheWindowTransparent() {
        val host = Host(start).apply { mousePassthrough = false }
        val tool = ToolWindow(host)
        host.onToggle = {}
        assertFalse(tool.setMousePassthrough(true))
        assertFalse(assertNotNull(tool.mousePassthrough))
        host.onToggle = { enabled ->
            assertFalse(tool.setMousePassthrough(!enabled))
            tool.close()
            host.mousePassthrough = enabled
        }
        assertFalse(tool.setMousePassthrough(true))
        assertFalse(tool.live)
        assertEquals(false, host.mousePassthrough)
        assertEquals(3, host.changes)
        assertEquals(1, host.releases)
    }

    @Test fun switchingDuringADragAndRestoringOnADeadPeerAreRejected() {
        val host = Host(start).apply { mousePassthrough = false }
        val tool = ToolWindow(host)
        assertEquals(ResizeMode.HOST, tool.beginResize(ResizeEdge.TOP, Pt.ZERO))
        assertFalse(tool.setMousePassthrough(true))
        assertTrue(tool.endResize(cancel = true))
        assertTrue(tool.setMousePassthrough(true))
        assertEquals(ResizeMode.UNAVAILABLE, tool.beginResize(ResizeEdge.TOP, Pt.ZERO))
        host.live = false
        assertNull(tool.mousePassthrough)
        assertFalse(tool.restoreMousePassthrough())
        tool.close()
        assertEquals(1, host.changes)
    }

    @Test fun aNativeResizeOwnsTheRestOfTheDragAndReportsOnlyObservedSizes() {
        val peer = Host(start, ResizeMode.SYSTEM)
        val tool = ToolWindow(peer)
        assertNull(tool.bounds)
        val at = Pt(30.0, 0.0)
        val edge = assertNotNull(tool.hit(at, 5.0))
        assertEquals(ResizeMode.UNAVAILABLE, tool.beginResize(edge, at, ResizeLimits(aspectRatio = 2.0)))
        assertEquals(0, peer.requests)
        assertEquals(ResizeMode.UNAVAILABLE, tool.beginResize(edge, at, timestamp = 94u))
        assertEquals(ResizeMode.SYSTEM, tool.beginResize(edge, at, timestamp = 93u))
        assertEquals(2, peer.requests)
        assertFalse(tool.resizeTo(at))
        assertFalse(tool.resizeBy(Pt(4.0, 3.0)))
        assertFalse(tool.endResize(cancel = true))
        assertEquals(0, peer.moves)
        assertEquals(Pt(200.0, 100.0), tool.size)
        peer.frame = start.copy(h = 147.0)
        assertEquals(Pt(200.0, 147.0), tool.size)
        tool.close()
    }

    @OptIn(ObsoleteWorkersApi::class)
    @Test fun aForeignThreadCannotMoveOrAbandonAnOwnedPanel() {
        val host = Host(start)
        val tool = ToolWindow(host)
        assertEquals(ResizeMode.HOST, tool.beginResize(ResizeEdge.BOTTOM_RIGHT, Pt(199.0, 99.0)))
        val worker = Worker.start()
        try {
            val rejected = worker.execute(TransferMode.SAFE, { tool }) { other ->
                kotlin.runCatching { other.endResize(cancel = true) }.exceptionOrNull() is IllegalStateException &&
                    kotlin.runCatching { other.close() }.exceptionOrNull() is IllegalStateException
            }.result
            assertTrue(rejected)
            assertTrue(tool.live)
            assertEquals(0, host.releases)
            assertEquals(0, host.moves)
            assertTrue(tool.resizeBy(Pt(33.0, 14.0)))
            assertTrue(tool.endResize())
        } finally {
            worker.requestTermination().result
            tool.close()
        }
    }

    @Test fun aSynchronousNativeCallbackMayUnbindOrDestroyDuringResize() {
        for (unbind in listOf(false, true)) {
            val peer = Host(start)
            val tool = ToolWindow(peer)
            peer.onPlace = { if (unbind) tool.close() else peer.live = false }
            assertEquals(ResizeMode.HOST, tool.beginResize(ResizeEdge.TOP, Pt.ZERO))
            assertFalse(tool.resizeBy(Pt(29.0, 7.0)))
            assertFalse(tool.resizeBy(Pt.ZERO))
            assertFalse(tool.endResize(cancel = true))
            assertEquals(1, peer.moves)
            tool.close()
            assertEquals(1, peer.releases)
        }
    }
}
