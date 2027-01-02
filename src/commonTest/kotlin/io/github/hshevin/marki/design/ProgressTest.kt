package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class ProgressTest {
    private val theme = Theme(false)
    private val bounds = Rect(0.0, 0.0, 200.0, 240.0)
    private val hits = mutableListOf<Hit>()
    private val scene = Scene(MeasuredCanvas(), theme.palette, 1.0, hits, null, null)

    @Test fun measuredReadOnlyNodesExposeTargetsWithoutTabStops() {
        val trace = Trace()
        val items = scene.describeControls {
            UiState().paint(scene, bounds, theme, trace) {
                progressBar("low", "Low", -1.0, "0 MB", "file")
                progressRing("high", "High", 1.1, size = Size(32.0, 32.0))
                progressBar("wait", "Waiting", null)
                badge("done", "Completed", BadgeTone.SUCCESS, Icon.CHECK)
            }
        }.associateBy { it.id }
        assertTrue(hits.isEmpty())
        assertEquals(200.0, trace["low"].w)
        assertEquals(32.0, trace["high"].h)
        assertTrue(trace["done"].h >= theme.type.label.lineHeight)
        val low = items.getValue("low")
        assertEquals(Role.STATUS, low.role)
        assertEquals("0 MB", low.value)
        assertEquals("file", low.subject)
        assertEquals(0.0, low.range?.current)
        assertEquals(1.0, items.getValue("high").range?.current)
        val wait = assertNotNull(items.getValue("wait").range)
        assertEquals(wait.minimum, wait.maximum)
        assertEquals(Role.TEXT, items.getValue("done").role)
        assertEquals("Completed", items.getValue("done").name)
        for (info in items.values) assertTrue(info.readOnly && info.acts.isEmpty())
    }

    @Test fun invalidValuesAndEmptyLabelsAreRejected() {
        fun reject(body: Ui.() -> Unit) {
            assertFailsWith<IllegalArgumentException> { UiState().paint(scene, bounds, theme, body = body) }
        }
        for (value in listOf(Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY))
            reject { progressRing("bad", "Bad", value) }
        reject { progressBar("bad", " ", null) }
        reject { badge("bad", "", icon = Icon.WARNING) }
    }

    @Test fun ringDrawsNoAccentAtZeroADotForTinyValuesAndAClosedCircleAtCompletion() {
        val points = mutableListOf<Pt>()
        var dots = 0
        val canvas = object : Canvas by TestCanvas() {
            override fun circle(center: Pt, radius: Double, color: Rgba) {
                if (color == theme.palette.accent) dots++
            }
            override fun curve(from: Pt, c1: Pt, c2: Pt, to: Pt, width: Double, color: Rgba) {
                if (color == theme.palette.accent) points.addAll(listOf(from, to))
            }
        }
        fun draw(value: Double) {
            val output = Scene(canvas, theme.palette, 1.0, hits, null, null)
            UiState().paint(output, bounds, theme) { progressRing("ring", "Ring", value) }
        }
        draw(0.0)
        assertEquals(0, dots)
        assertTrue(points.isEmpty())
        draw(1e-10)
        assertEquals(1, dots)
        draw(1.0)
        assertEquals(8, points.size)
        assertEquals(points.first().x, points.last().x, 1e-8)
        assertEquals(points.first().y, points.last().y, 1e-8)
    }

    @Test fun retryReversesInFlightAndReducedMotionOrRemovalCancelsTheTick() {
        var pending = false
        val clock = Transitions({ pending = true; Cancellation { pending = false } }) {}
        fun frame(time: Long, goal: Double?, reduced: Boolean = false): Double {
            clock.begin(time, reduced)
            val value = if (goal == null) clock.cycle() else clock.fraction("progress", goal, 100)
            clock.end()
            return value
        }
        assertEquals(.2, frame(0, .2))
        assertFalse(pending)
        frame(10, .8)
        assertTrue(pending)
        assertEquals(.5, frame(60, 0.0), 1e-8)
        assertEquals(.25, frame(110, 0.0), 1e-8)
        assertEquals(0.0, frame(160, 0.0))
        assertFalse(pending)
        frame(170, 1.0)
        assertEquals(1.0, frame(270, 1.0))
        assertFalse(pending)
        assertNotEquals(frame(280, null), frame(320, null))
        assertTrue(pending)
        assertEquals(frame(330, null, true), frame(360, null, true))
        assertFalse(pending)
        assertEquals(.8, frame(380, .8, true))
        frame(400, null)
        clock.begin(420)
        clock.end()
        assertFalse(pending)
    }

    @Test fun hiddenAndScrolledOutIndicatorsReleaseTheDisplayClock() {
        val output = FakeFrameClock()
        val surface = Surface(object : SurfacePeer {
            override fun redraw() {}
            override fun copy(text: String) = false
            override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
            override fun place(box: Rect, style: FieldStyle) {}
            override fun endEdit(): String? = null
        }, object : SurfaceContent {})
        surface.installFrameClock(output)
        val ui = UiState(surface)
        fun paint(reduced: Boolean = false) = surface.frame(1.0) { targets, over, down ->
            val canvas = Scene(TestCanvas(), theme.palette, 1.0, targets, over, down)
            ui.paint(canvas, bounds, theme.copy(motion = Motion(reduced = reduced))) {
                progressBar("bar", "Sending", null)
                progressRing("ring", "Waiting", null)
                text("below", "Other content", size = Size(height = 600.0))
            }
        }
        try {
            paint()
            assertNotNull(output.pending)
            output.show(false)
            assertNull(output.pending)
            output.show(true)
            assertNotNull(output.pending)
            ui.scroll.scrollTo(300.0)
            paint()
            assertNull(output.pending)
            ui.scroll.scrollTo(0.0)
            paint()
            assertNotNull(output.pending)
            paint(reduced = true)
            assertNull(output.pending)
        } finally { surface.close() }
    }

    @Test fun badgeTextContrastsWithEachTint() {
        for (dark in listOf(false, true)) {
            val trace = Trace()
            UiState().paint(scene, bounds, Theme(dark), trace) {
                for (tone in BadgeTone.entries) badge(tone.name, tone.name, tone)
            }
            assertEquals(5, trace.labels.size)
            for (label in trace.labels) assertTrue(contrastRatio(label.foreground, label.background) >= 4.5)
        }
    }
}
