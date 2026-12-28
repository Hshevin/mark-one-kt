package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class ObservationTest {
    private var redraws = 0
    private val surface = Surface(object : SurfacePeer {
        override fun redraw() { redraws++ }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit() = null
        override fun copy(text: String) = false
    }, object : SurfaceContent {})
    private val ui = UiState(surface, animate = false)
    private val bounds = Rect(0.0, 0.0, 420.0, 260.0)
    private val theme = Theme(false)
    private fun frame(content: Ui.() -> Unit) = surface.frame(1.0) { hits, over, down ->
        val scene = Scene(MeasuredCanvas(), theme.palette.colors(), 1.0, hits, over, down)
        surface.describe(scene, bounds) { ui.paint(scene, bounds, theme, body = content) }
    }

    @Test fun dependenciesFollowTheBranchAndOnlyEventsCanWrite() {
        val left = stateOf("one")
        val right = stateOf("two")
        var first by stateOf(true)
        fun draw() = frame {
            observe(if (first) left else right) { label ->
                button("choice", label) { first = !first }
            }
        }
        draw()
        right.value = "unseen"
        left.value = "one"
        assertFalse(surface.needsFrame)
        assertEquals(1, left.observerCount)
        assertEquals(0, right.observerCount)
        val at = surface.targets.single().at.center
        surface.press(at)
        surface.release(at)
        draw()
        assertEquals(0, left.observerCount)
        assertEquals(1, right.observerCount)
        assertEquals("unseen", surface.targets.single().name)
        left.value = "hidden"
        assertFalse(surface.needsFrame)
        assertFailsWith<IllegalStateException> { frame { left.value = "forbidden" } }
        assertEquals("hidden", left.value)
        assertEquals(1, right.observerCount)
        right.value = "fresh"
        assertTrue(surface.needsFrame)
        draw()
        ui.clear()
        assertEquals(0, right.observerCount)
        draw()
        surface.close()
        assertEquals(0, right.observerCount)
    }

    @Test fun nestedAndFailedPassesDoNotStealOrRetainOtherSubscriptions() {
        val outer = UiObservation(surface)
        val inner = UiObservation(surface)
        val a = stateOf(0)
        val b = stateOf(0)
        val c = stateOf(0)
        outer.observe {
            a.value
            inner.observe { b.value }
            c.value
        }
        assertFailsWith<IllegalStateException> { inner.observe { a.value; error("abort") } }
        assertEquals(1, b.observerCount)
        assertEquals(1, a.observerCount)
        assertEquals(1, c.observerCount)
        inner.clear()
        assertEquals(0, b.observerCount)
        outer.observe { c.value; outer.clear() }
        assertEquals(0, a.observerCount)
        assertEquals(0, c.observerCount)
        outer.observe { b.value; surface.close() }
        assertEquals(0, b.observerCount)
    }

    @Test fun readOnlyPreviewsNeverSubscribeOrWrite() {
        val value = stateOf("original")
        val ui = UiState()
        val scene = Scene(MeasuredCanvas(), theme.palette.colors(), 1.0, mutableListOf(), null, null)
        ui.paint(scene, bounds, theme) { text("v", value.value) }
        assertEquals(0, value.observerCount)
        assertFailsWith<IllegalStateException> { ui.paint(scene, bounds, theme) { value.value = "bad" } }
        assertEquals("original", value.value)
        surface.close()
    }

    internal fun coalesces(pump: (() -> Boolean) -> Unit) {
        val value = stateOf(0)
        val a = UiObservation(surface)
        val b = UiObservation(surface)
        fun drain() {
            var done = false
            MainLoop.post { done = true }
            pump { done }
        }
        a.observe { value.value }
        b.observe { value.value }
        repeat(50) { value.value++ }
        assertTrue(surface.needsFrame)
        assertEquals(0, redraws)
        drain()
        assertEquals(1, redraws)
        value.value++
        surface.invalidate()
        drain()
        assertEquals(2, redraws)
        value.value++
        surface.close()
        drain()
        assertEquals(2, redraws)
        assertEquals(0, value.observerCount)
    }
}
