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

    private class Page(private val density: Double, animate: Boolean, height: Double = 240.0) {
        var now = 0L
        val left = Counts()
        val right = Counts()
        val copies = stateOf(0)
        var notes by stateOf(0)
        var recipe: (Ui.() -> Unit)? = null
        var observer: LayoutObserver? = null
        val requests = mutableListOf<Rect?>()
        private val fonts = Any()
        private val bounds = Rect(0.0, 0.0, 336.0, height)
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
        fun Ui.meter(counts: Counts) {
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
            state.transitions?.clock = MotionClock { now }
            object : WindowContent {
                override fun paint(scene: Scene, bounds: Rect) {
                    state.paint(scene, bounds, Theme(false), observer) body@{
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

    @Test fun fileHoverRepaintsOnlyTheCardAndRepeatedMovesAreQuiet() {
        val page = Page(2.0, false)
        page.recipe = {
            fileDropTarget("card", size = Size(height = 48.0), onDrop = { true }) { over ->
                button("choose", if (over) "Drop" else "Choose") {}
            }
            text("below", "Other content")
        }
        try {
            OffscreenBuffer(672, 480).use { buffer ->
                buffer.paint { page.draw(it, null) }
                val surface = page.surface
                val paths = listOf("/file")
                val area = page.change { assertTrue(surface.fileDrag(paths, Pt(12.0, 12.0))) }
                assertTrue(area.h <= 52.0, "Expected only the card, got $area")
                buffer.paint(area) { page.draw(it, area) }
                assertTrue(assertNotNull(surface.lastPaint).partial)
                page.requests.clear()
                assertTrue(surface.fileDrag(paths, Pt(13.0, 12.0)))
                surface.flushRedraw()
                assertTrue(page.requests.isEmpty())
                assertEquals(area, page.change { surface.fileDragExited() })
            }
        } finally { page.window.closed() }
    }

    @Test fun progressTicksKeepDamageLocalUntilAFullFrameIsRequested() {
        val page = Page(2.0, true)
        val display = FakeFrameClock()
        page.surface.installFrameClock(display)
        page.recipe = {
            text("label", "Transfer")
            region("row", Unit, Size(height = 36.0)) { progressRing("waiting", "Waiting", null) }
        }
        try {
            OffscreenBuffer(672, 480).use { buffer ->
                buffer.paint { canvas -> page.draw(canvas, null) }
                page.now = 125L
                val area = page.change { display.pulse(10_000_000L) }
                assertTrue(area.w <= 38.0 && area.h <= 38.0, "Expected just the ring, got $area")
                buffer.paint(area) { canvas -> page.draw(canvas, area) }
                assertTrue(assertNotNull(page.surface.lastPaint).partial)
                page.surface.nextFrame {}
                page.requests.clear()
                display.pulse(20_000_000L)
                page.surface.flushRedraw()
                assertNull(page.requests.single())
            }
        } finally { page.window.closed() }
    }

    @Test fun anotherRowUpdatingNeitherStopsNorStrandsProgress() {
        for (waiting in listOf(true, false)) {
            val page = Page(2.0, true)
            val display = FakeFrameClock()
            page.surface.installFrameClock(display)
            val amount = stateOf(.2)
            val files = stateOf(1)
            page.recipe = {
                region("row", amount, Size(height = 36.0)) {
                    progressBar("send", "Sending", if (waiting) null else amount.value)
                }
                region("count", files, Size(height = 36.0)) { text("files", "Files ${files.value}") }
            }
            try {
                OffscreenBuffer(672, 480).use { buffer ->
                    buffer.paint { canvas -> page.draw(canvas, null) }
                    if (!waiting) {
                        amount.value = .9
                        buffer.paint { canvas -> page.draw(canvas, null) }
                    }
                    assertNotNull(display.pending)
                    page.now = 40L
                    files.value++
                    buffer.paint { canvas -> page.draw(canvas, null) }
                    assertNotNull(display.pending, "An update elsewhere stopped the animation")
                    page.now = 60L
                    val area = page.change { display.pulse(10_000_000L) }
                    assertTrue(area.h <= 12.0 && area.y < 36.0, "Expected just the bar, got $area")
                    buffer.paint(area) { canvas -> page.draw(canvas, area) }
                    page.now = 2000L
                    display.pending?.let { display.pulse(20_000_000L) }
                    buffer.paint { canvas -> page.draw(canvas, null) }
                    assertEquals(waiting, display.pending != null)
                }
            } finally { page.window.closed() }
        }
    }

    @Test fun frequentTransfersOnlyInvalidateTheirOwnRow() {
        val page = Page(1.0, false, 1536.0)
        val rows = List(48) { stateOf(0.0) }
        val counts = IntArray(rows.size)
        page.recipe = {
            for ((i, value) in rows.withIndex()) region("file$i", value, Size(height = 32.0)) {
                counts[i]++
                progressBar("send", "File $i", value.value)
                progressRing("receive", "File $i", value.value, size = Size(20.0, 20.0))
            }
        }
        try {
            OffscreenBuffer(336, 1536).use { buffer ->
                buffer.paint { canvas ->
                    page.draw(canvas, null) {
                        counts.fill(0)
                        val area = page.change { repeat(40) { rows[12].value += .01 } }
                        assertTrue(area.h <= 36.0, "Expected a single row, got $area")
                        assertTrue(area.contains(Pt(100.0, 400.0)))
                        assertTrue(counts[12] > 0)
                        assertEquals(counts[12], counts.sum())
                    }
                }
            }
        } finally { page.window.closed() }
    }

    @Test fun pointerAndAssistiveActionsRetainTheOtherGroup() {
        for (density in listOf(1.0, 1.25, 2.0)) runCase(density, false)
    }

    @Test fun defaultWindowAtTheStartOfHoverStillPaintsLocally() = runCase(1.0, true)

    @Test fun adjacentAndDistantReadersDoNotRebuildUnchangedButtons() {
        val height = 128 * 48
        val page = Page(1.0, false, height.toDouble())
        val surface = page.surface
        val counters = List(128) { Counts() }
        val near = stateOf(0)
        val far = stateOf(0)
        with(page) {
            recipe = {
                for ((index, work) in counters.withIndex()) {
                    region("line$index", Unit, Size(height = 48.0)) {
                        meter(work)
                        val value = when (index) {
                            7 -> near.value + far.value
                            8 -> near.value
                            105 -> far.value
                            else -> 0
                        }
                        button("add", "$index / $value") { repeat(100) { near.value++ } }
                    }
                }
            }
        }
        try {
            surface.enableSemantics()
            OffscreenBuffer(336, height).use { buffer ->
                lateinit var next: Rect
                lateinit var full: SurfacePaint
                var lastSerial = 0L
                buffer.paint { canvas ->
                    page.draw(canvas, null) {
                        full = assertNotNull(surface.lastPaint)
                        lastSerial = page.node("line127").serial
                        val point = page.hit("line7").at.center
                        next = page.change { surface.press(point); surface.release(point) }
                    }
                }
                for (row in listOf(8, 105)) {
                    if (row == 105) {
                        // A host may have discarded every pixel inside its single exposure.
                        // The area between two distant edits cannot be assumed to survive.
                        val middle = page.hit("line56").at.center
                        val erase = Rgba(251, 0, 211)
                        fun sample() = buffer.snapshot().use { it.pixel(middle.x.toInt(), middle.y.toInt()) }
                        val old = sample()
                        assertTrue(next.contains(middle))
                        assertNotEquals(erase, old)
                        buffer.paint(next) { it.fill(next, erase) }
                        assertEquals(erase, sample())
                    }
                    buffer.paint(next) { canvas ->
                        page.draw(canvas, next) {
                            val frame = assertNotNull(surface.lastPaint)
                            val step = if (row == 8) 1 else 2
                            for ((index, work) in counters.withIndex()) {
                                val changed = when (index) {
                                    7 -> step
                                    8 -> 1
                                    105 -> step - 1
                                    else -> 0
                                }
                                assertEquals(List(3) { changed + 1 }, work.work(), "line$index")
                                assertEquals(step, work.layouts)
                                assertEquals(step + 1, work.paints)
                            }
                            assertTrue(frame.partial)
                            assertEquals(1, frame.layoutPasses)
                            assertEquals(126, frame.layoutReusedVisuals)
                            assertTrue(frame.reusedVisuals in if (row == 8) 124..126 else 27..29)
                            assertEquals(128, surface.targets.size)
                            assertEquals(128, surface.semantics.nodes.count { it.info.role == Role.BUTTON })
                            assertEquals(lastSerial, page.node("line127").serial)
                            assertEquals("$row / 100", page.hit("line$row").name)
                            assertEquals("7 / ${step * 100}", page.node("line7").info.name)
                            println("Region128 readers=7,$row work=2/128 logical=128/128 hits=128 semantics=128 " +
                                "full=$full local=$frame")
                            if (row == 8) next = page.change { repeat(100) { far.value++ } }
                        }
                    }
                }
                val local = buffer.snapshot().use { it.copyRgba() }
                val expected = offscreen(336, height) { page.draw(it, null) }.use { it.copyRgba() }
                samePixels(expected, local, "adjacent then distant")
            }
        } finally { page.window.closed() }
        assertEquals(0, near.observerCount)
        assertEquals(0, far.observerCount)
    }

    @Test fun stableTextAndSwitchReuseInkWhileCustomInputIsDeclaredEveryPass() {
        val page = Page(1.0, false)
        var calls = 0
        var revision = 0
        var pressed = -1
        page.recipe = {
            region("left", Unit, Size(height = 48.0)) {
                button("add", "Copies " + page.copies.value) { page.copies.value++ }
            }
            spacer()
            region("right", Unit, Size(height = 164.0)) {
                title("heading", "Notes heading")
                text("summary", "Notes summary")
                switch("toggle", "Notes toggle", true) {}
                custom("action", Size(height = 26.0)) { bounds ->
                    calls++
                    val captured = revision
                    hit("current", bounds, "Revision $captured") { pressed = captured }
                }
            }
        }
        val surface = page.surface
        try {
            surface.enableSemantics()
            OffscreenBuffer(336, 240).use { buffer ->
                lateinit var next: Rect
                fun update() {
                    revision++
                    val point = page.hit("left").at.center
                    next = page.change { surface.press(point); surface.release(point) }
                }
                buffer.paint { page.draw(it, null, ::update) }
                repeat(3) { index ->
                    buffer.paint(next) { canvas ->
                        page.draw(canvas, next) {
                            val frame = assertNotNull(surface.lastPaint)
                            assertTrue(frame.partial)
                            assertEquals(3, frame.layoutReusedVisuals)
                            assertEquals(3, frame.reusedVisuals)
                            assertEquals(3, page.right.texts)
                            assertEquals(1 + (index + 1) * 2, calls)
                            val nodes = surface.semantics.nodes
                            assertTrue(nodes.any { it.info.id == "right/toggle" && it.info.selected })
                            assertTrue(nodes.any { it.info.id == "right/summary" && it.info.name == "Notes summary" })
                            val current = nodes.single { it.info.id == "current" }
                            assertEquals("Revision $revision", current.info.name)
                            if (index < 2) update() else assertTrue(surface.perform(current.serial, Act.PRESS))
                        }
                    }
                }
                assertEquals(3, pressed)
                val pixels = buffer.snapshot().use { it.copyRgba() }
                val full = offscreen(336, 240) { page.draw(it, null) }.use { it.copyRgba() }
                samePixels(full, pixels, "repeated updates")
            }
        } finally { page.window.closed() }
    }

    @Test fun observerStillReceivesEveryLabelAndTranslucentInkRevokesReuse() {
        val page = Page(1.0, false)
        val names = mutableListOf<String>()
        var alpha = 255
        page.recipe = {
            region("left", Unit, Size(height = 64.0)) {
                button("add", "Copies " + page.copies.value) {}
                custom("veil", Size(height = 5.0)) { fill(it, Rgba(20, 44, 86, alpha)) }
            }
            spacer()
            region("right", Unit, Size(height = 64.0)) { button("add", "Notes") {} }
        }
        try {
            offscreen(336, 240) { canvas ->
                lateinit var next: Rect
                page.draw(canvas, null) {
                    page.observer = object : LayoutObserver {
                        override fun placed(item: Placement) {}
                        override fun label(item: LabelMetrics) { names += item.id }
                    }
                    next = page.change { page.copies.value++ }
                }
                page.draw(canvas, next) {
                    val frame = assertNotNull(page.surface.lastPaint)
                    assertEquals(0, frame.reusedVisuals + frame.layoutReusedVisuals)
                    assertEquals(listOf("left/add", "right/add", "left/add", "right/add"), names)
                    page.observer = null
                    alpha = 110
                    page.requests.clear()
                    page.copies.value++
                    page.surface.flushRedraw()
                    assertNull(page.requests.single())
                }
                page.draw(canvas, null)
                assertEquals(0, assertNotNull(page.surface.lastPaint).reusedVisuals)
            }.close()
        } finally { page.window.closed() }
    }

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
                assertEquals(1, local.layoutReusedVisuals, "only the stable button skips input-pass painting")
                assertEquals(1, local.reusedVisuals, "paint records and the live right action advance together")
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
