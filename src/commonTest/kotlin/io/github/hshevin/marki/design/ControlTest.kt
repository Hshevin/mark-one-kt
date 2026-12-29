package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class ControlTest {
    private class Page {
        val hits = mutableListOf<Hit>()
        val canvas = MeasuredCanvas()
        val ui = UiState()
        fun paint(width: Double = 170.0, height: Double = 220.0, body: Ui.() -> Unit): Trace {
            hits.clear()
            val scene = Scene(canvas, Scheme.light.colors(), 1.25, hits, null, null)
            val trace = Trace()
            try { ui.paint(scene, Rect(10.5, 6.25, width, height), Theme(false), trace, body) }
            finally { assertEquals(0, canvas.recording.depth) }
            return trace
        }
    }

    @Test fun measureAndPaintHaveDifferentOriginsAndBorrowOnlyForTheirCallback() {
        val widths = mutableListOf<Double?>()
        val page = Page()
        lateinit var lastMeasure: ControlMeasure
        lateinit var painter: ControlDraw
        lateinit var action: ControlAction
        val trace = page.paint(height = 80.0) {
            text("intro", "Intro", size = Size(height = 15.0))
            control("custom", "Wide", measure = {
                widths += width
                lastMeasure = this
                ControlSize(textWidth("WW") + 40.0, if (width == 160.0) 92.0 else 80.0, 40.0)
            }, onPress = { action = this }) {
                painter = this
                assertEquals(Rect(0.0, 0.0, 160.0, 92.0), bounds)
                assertFailsWith<IllegalStateException> { lastMeasure.textWidth("late") }
                text("Wide", Rect(3.0, 4.0, 60.0, 20.0))
            }
        }
        assertEquals(listOf(null, 170.0, 160.0), widths)
        assertEquals(Rect(10.5, 21.25, 160.0, 92.0), trace["custom"])
        assertEquals(Rect(13.5, 25.25, 60.0, 20.0), trace.labels.single { it.id == "custom" }.bounds)
        assertFailsWith<IllegalStateException> { painter.fill(painter.bounds, Scheme.light.surface) }
        val hit = page.hits.single { it.id == "custom" }
        assertEquals(65.0, hit.at.h)
        hit.run()
        assertFailsWith<IllegalStateException> { action.openMenu(listOf(MenuEntry("a", "A") {})) }
        assertFalse(page.ui.menuOpen)
    }

    @Test fun failedPassCannotLeakABorrowedResourceOrPublishItsOwnAction() {
        val page = Page()
        var used = ""
        lateinit var measure: ControlMeasure
        lateinit var painter: ControlDraw
        fun page(fail: String) = page.paint {
            control("test", "Test", measure = {
                measure = this
                check(fail != "measure")
                ControlSize(80.0, 40.0)
            }, onPress = { used = fail }) {
                painter = this
                check(fail != "draw")
            }
        }
        page("original")
        val original = page.hits.single()
        for (failure in listOf("measure", "draw")) {
            assertFailsWith<IllegalStateException> { page(failure) }
            assertFailsWith<IllegalStateException> { measure.textWidth("after") }
            assertFailsWith<IllegalStateException> { painter.text("after") }
        }
        original.run()
        assertEquals("original", used)
        page("new")
        used = ""
        original.run()
        assertEquals("", used)
        page.hits.single().run()
        assertEquals("new", used)
    }

    @Test fun invalidDimensionsNamesRolesAndMenuIdsFailAtTheSource() {
        for (value in listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0)) {
            assertFailsWith<IllegalArgumentException> { ControlSize(value, 20.0) }
            assertFailsWith<IllegalArgumentException> { ControlSize(20.0, value) }
            assertFailsWith<IllegalArgumentException> { ControlSize(20.0, 20.0, value) }
        }
        assertFailsWith<IllegalArgumentException> { ControlSize(20.0, 20.0, 21.0) }
        val page = Page()
        for ((name, role) in listOf(" " to Role.BUTTON, "Entry" to Role.FIELD)) {
            assertFailsWith<IllegalArgumentException> {
                page.paint { control("invalid", name, role, measure = { error("too late") }, onPress = {}) {} }
            }
        }
        page.paint {
            control("tools", "Tools", measure = { ControlSize(50.0, 28.0) }, onPress = {
                openMenu(listOf(MenuEntry("copy", "Copy") {}, MenuEntry("copy", "Duplicate") {}))
            }) {}
        }
        assertFailsWith<IllegalArgumentException> { page.hits.single().run() }
        assertFalse(page.ui.menuOpen)
    }

    @Test fun drawingIsClippedEvenWhenThePainterOvershootsAndUsesFractionalCoordinates() {
        for (scale in listOf(1.0, 1.25, 2.0)) {
            val background = Rgba(15, 22, 33)
            val ink = Rgba(210, 24, 10)
            val area = Rect(5.25, 7.5, 145.0, 176.0)
            val hits = mutableListOf<Hit>()
            offscreen((160 * scale).toInt(), (194 * scale).toInt(), scale) { canvas ->
                val scene = Scene(canvas, Scheme.light.colors(), scale, hits, null, null)
                scene.fill(Rect(0.0, 0.0, 160.0, 194.0), background)
                UiState().paintOverlay(scene, area, area, Theme(false)) {
                    control("sample", "Sample", measure = { ControlSize(68.0, 40.0) }, onPress = {}) {
                        fill(bounds.outset(30.0), ink)
                    }
                }
            }.use { image ->
                assertEquals(ink, image.pixel((14 * scale).toInt(), (25 * scale).toInt()))
                assertEquals(background, image.pixel((14 * scale).toInt(), (55 * scale).toInt()))
                assertEquals(Rect(area.x, area.y, area.w, 40.0), hits.single().at)
            }
        }
    }
}
