package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

/** Exercise the full path through Controls, the input-only layout and an actual retained buffer. */
class RegionDamageTest {
    private class Counts {
        var declarations = 0
        var measures = 0
        var reflows = 0
        var layouts = 0
        var paints = 0
        var texts = 0
        fun work() = listOf(declarations, measures, reflows)
    }

    private class Page(private val density: Double, animate: Boolean) {
        val left = Counts()
        val right = Counts()
        val copies = stateOf(0)
        var notes by stateOf(0)
        var recipe: (Ui.() -> Unit)? = null
        val requests = mutableListOf<Rect?>()
        private val fonts = Any()
        private val bounds = Rect(0.0, 0.0, 336.0, 240.0)
        private var layout: Canvas? = null
        private val peer = object : WindowPeer {
            override val layoutCanvas get() = checkNotNull(layout)
            override fun redraw() { requests += null }
            override fun redrawArea(area: Rect) { requests += area }
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
            override fun copy(text: String) = false
            override fun paste(): String? = null
            override fun chooseFile(title: String): String? = null
            override fun confirm(message: String, accept: String, cancel: String) = false
            override fun requestClose() {}
        }
        private fun Ui.meter(counts: Counts) {
            counts.declarations++
            add(Node(ids["probe"], "Probe", theme, Size.Natural, measure = {
                counts.measures++
                Extent(24.0, 4.0)
            }, heightAt = { _, _ ->
                counts.reflows++
                4.0
            }, draw = { _, _, _ ->
                if (scene.layoutOnly) counts.layouts++ else counts.paints++
            }))
        }
        val window = Window(DesignSystem().options("region.damage", "Regions"), peer) { host ->
            val state = UiState(host, animate = animate)
            // Compare the same instant of the button hover transition on both canvases.
            state.transitions?.clock = MotionClock { 0L }
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    state.paint(scene, bounds, Theme(false)) body@{
                        recipe?.let {
                            it()
                            return@body
                        }
                        region("left", Unit, Size(height = 64.0)) {
                            meter(left)
                            button("add", "Copies " + copies.value) { repeat(50) { copies.value++ } }
                        }
                        spacer()
                        region("right", Unit, Size(height = 64.0)) {
                            meter(right)
                            button("add", "Notes $notes") { notes++ }
                        }
                    }
                }
            }
        }
        val surface get() = window.surface
        fun hit(id: String) = surface.targets.single { it.id == "$id/add" }
        fun node(id: String) = surface.semantics.nodes.single { it.info.id == "$id/add" }

        // Borrow the same native font environment for layout and paint. No canvas survives the call.
        fun draw(canvas: Canvas, area: Rect?, after: () -> Unit = {}) {
            val output = object : Canvas by canvas, TextMeasurementCanvas {
                override val textMeasurementKey = fonts
                override fun text(words: String, box: Rect, size: Double, color: Rgba, strong: Boolean, center: Boolean) {
                    if (words.startsWith("Copies")) left.texts++ else if (words.startsWith("Notes")) right.texts++
                    canvas.text(words, box, size, color, strong, center)
                }
            }
            layout = object : Canvas by LayoutCanvas, TextMeasurementCanvas {
                override val textMeasurementKey = fonts
                override fun labelWidth(words: String, size: Double, strong: Boolean) =
                    canvas.labelWidth(words, size, strong)
            }
            try {
                surface.exposing(area) { window.paint(output, bounds, density, false) }
                after()
            } finally { layout = null }
        }

        fun change(trigger: () -> Unit): Rect {
            requests.clear()
            trigger()
            surface.flushRedraw()
            assertEquals(1, requests.size, "Redraw requests $requests")
            return assertNotNull(requests.single(), "Expected a local update")
        }
    }

    @Test fun pointerAndAssistiveActionsRetainTheOtherGroup() {
        for (density in listOf(1.0, 1.25, 2.0)) runCase(density, false)
    }

    @Test fun defaultWindowAtTheStartOfHoverStillPaintsLocally() = runCase(1.0, true)

    @Test fun directReadsCompareBothOrdinaryAndObservableInkWithoutExplicitInputs() {
        val page = Page(1.25, false)
        val surface = page.surface
        var ordinary = "Notes A"
        var editBoth = false
        var passes = 0
        page.recipe = {
            passes++
            button("left/add", "Copies " + page.copies.value) {
                if (editBoth) ordinary = "Notes B"
                page.copies.value++
            }
            spacer()
            button("right/add", ordinary) {}
        }
        try {
            surface.enableSemantics()
            OffscreenBuffer(420, 300, 1.25).use { buffer ->
                lateinit var area: Rect
                buffer.paint { canvas ->
                    page.draw(canvas, null) {
                        val point = page.hit("left").at.center
                        area = page.change { surface.press(point); surface.release(point) }
                        assertEquals("Copies 1", page.node("left").info.name)
                        assertFalse(area.intersects(page.hit("right").at))
                    }
                }
                buffer.paint(area) { page.draw(it, area) }
                val local = assertNotNull(surface.lastPaint)
                assertEquals(3, passes)
                assertTrue(local.partial && local.skipped > 0 && local.pixels < 420 * 300 / 3)
                assertEquals(1, page.right.texts)
                val pixels = buffer.snapshot().use { it.copyRgba() }
                val expected = offscreen(420, 300, 1.25) { canvas ->
                    page.draw(canvas, null) {
                        // A connector can update plain data in the same event as an observed value.
                        editBoth = true
                        page.requests.clear()
                        val point = page.hit("left").at.center
                        surface.press(point)
                        surface.release(point)
                        surface.flushRedraw()
                        val update = page.requests.single()
                        assertTrue(update == null || update.intersects(page.hit("right").at))
                        assertEquals("Notes B", page.node("right").info.name)
                    }
                }.use { it.copyRgba() }
                samePixels(expected, pixels, "direct read")
                println("DirectRead passes=3 local=$local")
            }
        } finally { page.window.closed() }
    }

    @Test fun bareWritesCombineAndExplicitFullRepaintAlwaysWins() {
        val page = Page(1.0, false)
        val surface = page.surface
        page.recipe = {
            button("left/add", "Copies " + page.copies.value) {}
            spacer()
            button("right/add", "Notes") {}
        }
        try {
            offscreen(336, 240) { canvas ->
                page.draw(canvas, null) {
                    val update = page.change { repeat(15) { page.copies.value++ } }
                    assertTrue(update.intersects(page.hit("left").at))
                    assertFalse(update.intersects(page.hit("right").at))
                    assertEquals("Copies 15", page.hit("left").name)
                }
                page.draw(canvas, null) {
                    page.requests.clear()
                    page.copies.value++
                    surface.invalidate()
                    surface.flushRedraw()
                    assertNull(page.requests.single())
                }
            }.close()
        } finally { page.window.closed() }
    }

    private fun runCase(scale: Double, animate: Boolean) {
        val page = Page(scale, animate)
        val surface = page.surface
        val width = (336 * scale).toInt()
        val height = (240 * scale).toInt()
        try {
            surface.enableSemantics()
            OffscreenBuffer(width, height, scale).use { buffer ->
                lateinit var first: SurfacePaint
                lateinit var area: Rect
                var serial = 0L
                buffer.paint { canvas ->
                    page.draw(canvas, null) {
                        first = assertNotNull(surface.lastPaint)
                        serial = page.node("right").serial
                        val point = page.hit("left").at.center
                        area = page.change {
                            surface.press(point)
                            surface.release(point)
                        }
                        assertEquals(50, page.copies.value)
                        assertEquals("Copies 50", page.hit("left").name)
                        assertEquals("Copies 50", page.node("left").info.name)
                        assertEquals(serial, page.node("right").serial)
                        assertFalse(area.intersects(page.hit("right").at))
                    }
                }
                buffer.paint(area) { page.draw(it, area) }
                val local = assertNotNull(surface.lastPaint)
                val left = page.left
                val right = page.right
                println("RegionDamage scale=$scale animate=$animate work=" + left.work() + "/" + right.work() +
                    " layoutCallbacks=" + left.layouts + "/" + right.layouts + " paintCallbacks=" +
                    left.paints + "/" + right.paints + " text=" + left.texts + "/" + right.texts +
                    " full=$first local=$local")
                assertEquals(listOf(2, 2, 2), left.work())
                assertEquals(listOf(1, 1, 1), right.work())
                assertEquals(1, local.layoutPasses)
                assertEquals(2, left.texts)
                assertEquals(1, right.texts)
                assertTrue(local.partial && local.pixels < first.pixels / 3)
                assertTrue(local.submitted < first.submitted && local.skipped > 0)
                assertEquals(serial, page.node("right").serial)
                val actual = buffer.snapshot().use { it.copyRgba() }
                val expected = offscreen(width, height, scale) { canvas ->
                    page.draw(canvas, null) {
                        // The next action uses the sibling's original accessibility serial.
                        area = page.change { assertTrue(surface.perform(serial, Act.PRESS)) }
                    }
                }.use { it.copyRgba() }
                samePixels(expected, actual, "pointer at $scale")
                assertFalse(area.intersects(page.hit("left").at))
                assertEquals("Notes 1", page.node("right").info.name)
                buffer.paint(area) { page.draw(it, area) }
                assertEquals(listOf(2, 2, 2), left.work())
                assertEquals(listOf(2, 2, 2), right.work())
                val updated = buffer.snapshot().use { it.copyRgba() }
                val full = offscreen(width, height, scale) { page.draw(it, null) }.use { it.copyRgba() }
                samePixels(full, updated, "accessibility at $scale")
            }
        } finally { page.window.closed() }
        assertEquals(0, page.copies.observerCount)
    }

    private fun samePixels(expected: ByteArray, actual: ByteArray, label: String) {
        assertEquals(expected.size, actual.size)
        val first = expected.indices.firstOrNull { expected[it] != actual[it] }
        assertNull(first, "$label, first differing RGBA byte $first")
    }
}
