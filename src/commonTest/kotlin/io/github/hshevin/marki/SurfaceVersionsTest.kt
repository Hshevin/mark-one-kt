package io.github.hshevin.marki

import kotlin.test.*

class SurfaceVersionsTest {
    private class Peer : SurfacePeer {
        var requests = 0
        override fun redraw() { requests++ }
        override fun place(box: Rect, style: FieldStyle) {}
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
        override fun endEdit(): String? = null
        override fun copy(text: String) = false
    }

    @Test fun feedbackFocusLayoutAndModelHaveDistinctLifetimes() {
        val version = SurfaceVersions()
        assertFalse(version.needsDisplay)
        version.visualChange()
        assertTrue(version.needsDisplay)
        assertFalse(version.needsLayout)
        version.focusChange()
        assertTrue(version.needsLayout)
        assertFalse(version.staleBindings)
        version.contentChange()
        assertTrue(version.staleBindings)
        assertFalse(version.staleModel)
        version.modelChange(interruptPreview = false)
        assertTrue(version.staleModel)
        assertTrue(version.allowsCapture(preview = true))
        assertFalse(version.allowsCapture(preview = false))
        val before = version.requested
        version.modelChange(interruptPreview = true)
        version.layoutCompleted(before)
        version.displayCompleted(before)
        assertTrue(version.staleModel)
        assertFalse(version.allowsCapture(preview = true))
        val final = version.requested
        version.layoutCompleted(final)
        assertFalse(version.needsLayout)
        assertTrue(version.needsDisplay)
        version.displayCompleted(final)
        assertFalse(version.needsDisplay)
        version.layoutCompleted(before)
        version.displayCompleted(before)
        assertEquals(final, version.layout)
        assertEquals(final, version.displayed)
    }

    @Test fun layoutOnlyDoesNotAcknowledgePixelsAndEachSurfaceIsIndependent() {
        val peer = Peer()
        val first = Surface(peer, object : SurfaceContent {})
        val second = Surface(peer, object : SurfaceContent {})
        try {
            fun Surface.show() = frame(1.0) { _, _, _ -> }
            first.relayout = { first.layout { _, _, _ -> } }
            second.refreshForInput = { second.show() }
            first.invalidate()
            second.invalidate()
            assertTrue(first.refreshActions())
            assertFalse(first.versions.needsLayout)
            assertTrue(first.versions.needsDisplay)
            assertTrue(second.versions.needsLayout)
            assertTrue(second.refreshActions())
            assertFalse(second.versions.needsLayout)
            assertFalse(second.versions.needsDisplay)
            assertTrue(first.versions.needsDisplay)
            first.show()
            assertFalse(first.versions.needsDisplay)
        } finally {
            first.close()
            second.close()
        }
    }

    @Test fun invalidationDuringThePassAndItsFailureBothRequireFreshInputAndPixels() {
        val peer = Peer()
        val view = Surface(peer, object : SurfaceContent {})
        try {
            val versions = view.versions
            view.invalidate()
            val initial = versions.requested
            view.frame(1.25) { _, _, _ -> view.invalidate() }
            assertEquals(initial, versions.layout)
            assertEquals(initial, versions.displayed)
            assertTrue(versions.needsDisplay && versions.staleModel)
            val next = versions.requested
            view.relayout = { view.layout { _, _, _ -> view.invalidateContent() } }
            assertFalse(view.refreshActions())
            assertEquals(next, versions.layout)
            assertEquals(initial, versions.displayed)
            assertFalse(versions.staleModel)
            assertTrue(versions.staleBindings)
            assertFailsWith<IllegalArgumentException> {
                view.frame(1.25) { _, _, _ -> throw IllegalArgumentException("rejected") }
            }
            assertEquals(next, versions.layout)
            assertEquals(initial, versions.displayed)
            assertTrue(versions.staleModel && versions.needsDisplay)
            view.frame(1.25) { _, _, _ -> }
            assertFalse(versions.needsDisplay || versions.needsLayout)
        } finally { view.close() }
    }

    @Test fun publicFrameRequestKeepsTheCurrentButtonUsableAndCoalescesAtTheSignal() {
        val peer = Peer()
        val surface = Surface(peer, object : SurfaceContent {})
        val clock = FakeFrameClock()
        surface.installFrameClock(clock)
        var samples = 0
        var clicks = 0
        val next: () -> Unit = { samples++ }
        val at = Rect(7.0, 8.0, 134.0, 32.0)
        try {
            surface.frame(1.0) { hits, hover, held ->
                val scene = Scene(TestCanvas(), palette, 1.0, hits, hover, held)
                surface.describe(scene, at) {
                    scene.hit("current", at) { clicks++ }
                    repeat(4) { surface.nextFrame(next) }
                }
            }
            surface.press(at.center)
            clock.pulse(12_000_000)
            surface.release(at.center)
            assertEquals(1, clicks)
            assertEquals(1, samples)
            assertEquals(1, clock.requests)
            val ticket = surface.nextFrame(next)
            ticket.cancel()
            assertNull(clock.pending)
        } finally { surface.close() }
    }

    @Test fun queuedRequestIsConsumedByARealFrameAndNeverWakesAfterClose() {
        val peer = Peer()
        val view = Surface(peer, object : SurfaceContent {})
        repeat(8) { view.invalidateObserved() }
        view.frame(1.0) { _, _, _ -> }
        view.flushRedraw()
        assertEquals(0, peer.requests)
        repeat(8) { view.invalidateObserved() }
        repeat(3) { view.flushRedraw() }
        assertEquals(1, peer.requests)
        assertTrue(view.versions.needsDisplay)
        view.frame(1.0) { _, _, _ -> view.repaintNativeChild() }
        assertTrue(view.versions.needsDisplay)
        assertFalse(view.versions.needsLayout)
        view.close()
        view.flushRedraw()
        assertEquals(1, peer.requests)
    }
}
