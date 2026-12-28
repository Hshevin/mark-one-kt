package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class RegionTest {
    private val measured = MeasuredCanvas()
    private val canvas = object : Canvas by measured, TextMeasurementCanvas {
        override var textMeasurementKey: Any? = Any()
    }
    private val peer = object : WindowPeer {
        override val layoutCanvas get() = canvas
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = true
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit() = null
        override fun redraw() {}
        override fun copy(text: String) = false
        override fun paste(): String? = null
        override fun chooseFile(title: String): String? = null
        override fun confirm(message: String, accept: String, cancel: String) = false
        override fun requestClose() {}
    }
    private var theme = Theme(false)
    private var body: Ui.() -> Unit = {}
    private var passes = 0
    private lateinit var ui: UiState
    private val window = Window(DesignSystem().options("tests.region", "Region"), peer) { host ->
        ui = UiState(host, animate = false)
        object : WindowContent {
            override fun paint(scene: Scene, bounds: Rect) {
                passes++
                ui.paint(scene, bounds, theme, body = body)
            }
        }
    }
    private val surface get() = window.surface

    @AfterTest fun close() = window.closed()

    private fun paint(width: Double = 440.0, height: Double = 360.0, scale: Double = 1.0) {
        window.paint(canvas, Rect(0.0, 0.0, width, height), scale, false)
        assertEquals(0, measured.recording.depth)
    }

    private fun hit(id: String) = surface.targets.single { it.id == id }
    private fun node(id: String) = surface.semantics.nodes.single { it.info.id == id }

    /** A real leaf: measure/heightAt are called only by layout. arrange passes a new Rect each
     * time, including a move with otherwise identical constraints. Drawing runs independently. */
    private class Work {
        var declared = 0
        var measured = 0
        var flowed = 0
        var arranged = 0
        var draws = 0
        var at: Rect? = null
        fun counts() = listOf(declared, measured, flowed, arranged)
    }

    private fun Ui.probe(work: Work) {
        work.declared++
        add(Node(ids["probe"], "Probe", theme, Size.Natural, measure = {
            work.measured++
            Extent(100.0, 8.0)
        }, heightAt = { _, _ ->
            work.flowed++
            8.0
        }, draw = { _, at, _ ->
            if (work.at !== at) work.arranged++
            work.at = at
            work.draws++
        }))
    }

    @Test fun clickPrelayoutAndPaintOnlyRebuildTheReader() {
        val copies = stateOf(0)
        var status by stateOf("Ready")
        val left = Work()
        val right = Work()
        surface.enableSemantics()
        body = {
            region("first", Unit, Size(height = 48.0)) {
                probe(left)
                button("add", "Copies " + copies.value) { repeat(50) { copies.value++ } }
            }
            region("second", Unit, Size(height = 48.0)) {
                probe(right)
                button("status", status) { status = "Done" }
            }
        }
        paint()
        val serial = node("second/status").serial
        val initial = listOf(1, 1, 1, 1)
        assertEquals(initial, left.counts())
        assertEquals(initial, right.counts())
        measured.calls.clear()
        val point = hit("first/add").at.center
        surface.press(point)
        surface.release(point)
        assertEquals(50, copies.value)
        assertTrue(surface.refreshActions())
        assertEquals("Copies 50", hit("first/add").name)
        paint()
        assertTrue(passes >= 3)
        assertEquals(listOf(2, 2, 2, 2), left.counts())
        assertEquals(initial, right.counts())
        assertEquals(passes, right.draws)
        assertTrue(measured.calls.none { it.first == "Ready" })
        assertEquals(1, copies.observerCount)
        assertEquals(serial, node("second/status").serial)
        assertTrue(surface.perform(serial, Act.PRESS))
        paint()
        assertEquals("Done", hit("second/status").name)
        assertEquals(listOf(2, 2, 2, 2), right.counts())
        assertEquals(listOf(2, 2, 2, 2), left.counts())
    }

    @Test fun geometryFollowsStableKeysAndRetiredControlsCannotAct() {
        val values = listOf(stateOf(1), stateOf(2))
        val work = listOf(Work(), Work())
        var order = listOf(0, 1)
        val key = StableKey<Int>("item") { it.toString() }
        surface.enableSemantics()
        body = {
            for (item in order) keyed(key, item) { index ->
                region("card", index) {
                    probe(work[index])
                    observe(values[index]) { value ->
                        button("add", "Value $value") { values[index].value++ }
                    }
                }
            }
        }
        paint()
        val saved = node("item[0]/card/add")
        order = listOf(1, 0)
        paint()
        val moved = node("item[0]/card/add")
        assertEquals(saved.serial, moved.serial)
        assertTrue(moved.info.at.y > saved.info.at.y)
        for (entry in work) assertEquals(listOf(1, 1, 1, 2), entry.counts())
        assertTrue(surface.perform(moved.serial, Act.PRESS))
        assertEquals(2, values[0].value)
        order = listOf(1)
        paint()
        assertEquals(0, values[0].observerCount)
        assertFalse(surface.perform(saved.serial, Act.PRESS))
        values[0].value++
        assertFalse(surface.needsFrame)
        order = listOf(0, 1)
        paint()
        assertEquals(2, work[0].declared)
        assertEquals("Value 3", hit("item[0]/card/add").name)
        assertNotEquals(saved.serial, node("item[0]/card/add").serial)
        window.closed()
        assertTrue(values.all { it.observerCount == 0 })
    }

    @Test fun nestedDependenciesSwitchOnlyAfterTheWholePaintSucceeds() {
        val a = stateOf("A")
        val b = stateOf("B")
        var showA by stateOf(true)
        val other = Work()
        var failPaint = false
        body = {
            region("outer", Unit) {
                region("label", Unit) {
                    text("value", if (showA) a.value else b.value)
                }
                region("other", Unit) { probe(other) }
            }
            custom("tail", Size(height = 80.0)) { if (failPaint) error("abort") }
        }
        paint()
        showA = false
        failPaint = true
        assertFailsWith<IllegalStateException> { paint(110.0, 48.0) }
        assertEquals(1, a.observerCount)
        assertEquals(0, b.observerCount)
        assertEquals(360.0, ui.scroll.viewport)
        failPaint = false
        paint()
        assertEquals(0, a.observerCount)
        assertEquals(1, b.observerCount)
        assertEquals(1, other.declared)
        assertEquals("B", measured.recording.labels.last())
        ui.clear()
        assertEquals(0, b.observerCount)
        paint()
        assertEquals(2, other.declared)
    }
}
