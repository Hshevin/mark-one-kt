package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import kotlin.test.*

class DividerTest {
    private val controls = Controls {}.apply { enableSemantics() }
    private val ui = UiState()
    private var size = 90.0
    private val changes = mutableListOf<Double>()
    private val bounds = Rect(0.0, 0.0, 500.0, 500.0)

    private fun draw(axis: Axis = Axis.HORIZONTAL, width: Double = 300.0, origin: Double = 20.0): SplitBounds {
        val area = Rect(10.0, 10.0, width + 8.0, 248.0)
        val layout = SplitLayout(axis, divider = 8.0, minFirst = 50.0, minSecond = 100.0, maxFirst = 180.0)
        val room = if (axis == Axis.HORIZONTAL) width else 240.0
        val ratio = size / room
        val scene = controls.scene(TestCanvas(), palette, 2.0)
        controls.describe(scene, bounds) {
            scene.inside(Rect(origin, origin, 400.0, 400.0)) {
                ui.paintOverlay(scene, area, area, Theme(false)) {
                    splitView("split", "Details", ratio, layout, onPreview = {
                        size = it * room
                        changes += size
                    }, onCommit = { size = it * room }, first = {}, second = {})
                }
            }
        }
        return layout.bounds(area, ratio)
    }

    @Test fun panesFillTheirParentAndClampingDoesNotOverwriteThePreference() {
        val wide = draw()
        assertEquals(Rect(10.0, 10.0, 90.0, 248.0), wide.first)
        assertEquals(Rect(108.0, 10.0, 210.0, 248.0), wide.second)
        assertEquals(70.0, draw(width = 170.0).first.w, 1e-8)
        val narrow = draw(width = 120.0)
        assertEquals(40.0, narrow.first.w)
        assertEquals(80.0, narrow.second.w)
        assertTrue(controls.hits.isEmpty())
        assertTrue(controls.semantics.nodes.isEmpty())
        assertEquals(90.0, draw().first.w)
        assertTrue(changes.isEmpty())
        val stack = draw(Axis.VERTICAL)
        assertEquals(Rect(10.0, 10.0, 308.0, 90.0), stack.first)
        assertEquals(Rect(10.0, 108.0, 308.0, 150.0), stack.second)
        assertEquals(0.0, SplitLayout().bounds(bounds.copy(w = -10.0), .5).first.w)
        assertFailsWith<IllegalArgumentException> { SplitLayout().bounds(bounds, Double.NaN) }
        assertFailsWith<IllegalArgumentException> { SplitLayout(minFirst = 20.0, maxFirst = 19.0) }
    }

    @Test fun noSnapAtGrabAndCancelRestoresTheOriginalPreferenceAcrossFrames() {
        draw()
        assertTrue(controls.press(Pt(123.0, 65.0)))
        assertTrue(changes.isEmpty())
        controls.move(Pt(139.0, 210.0))
        assertEquals(106.0, size, 1e-8)
        draw(origin = 60.0)
        controls.move(Pt(290.0, 210.0))
        assertEquals(180.0, size, 1e-8)
        controls.cancel()
        controls.release(Pt.ZERO)
        assertEquals(3, changes.size)
        listOf(106.0, 180.0, 90.0).forEachIndexed { i, value -> assertEquals(value, changes[i], 1e-8) }

        draw(width = 170.0)
        assertTrue(controls.press(Pt(100.0, 99.0)))
        controls.move(Pt(86.0, 99.0))
        assertEquals(56.0, size, 1e-8)
        controls.move(Pt(100.0, 99.0))
        assertEquals(70.0, size, 1e-8)
        controls.cancel()
        assertEquals(90.0, size, 1e-8)
    }

    @Test fun verticalMovementIgnoresXAndAReplacedGripCancelsOnRelease() {
        draw(Axis.VERTICAL)
        assertTrue(controls.press(Pt(80.0, 121.0)))
        controls.release(Pt(-300.0, 141.0))
        assertEquals(110.0, size, 1e-8)
        draw(Axis.VERTICAL)
        controls.press(Pt(80.0, 140.0))
        controls.move(Pt(134.0, 74.0))
        assertEquals(50.0, size, 1e-8)
        draw(Axis.HORIZONTAL)
        controls.release(Pt(40.0, 120.0))
        assertEquals(110.0, size, 1e-8)
    }

    @Test fun accessibleLimitsUseTheDisplayedPositionAndOldSplitsRetire() {
        draw()
        val node = controls.semantics.nodes.single()
        assertEquals(Role.SPLITTER, node.info.role)
        assertEquals(ControlRange(50.0 / 300, .6, .3, .05, Axis.VERTICAL), node.info.range)
        assertTrue(controls.perform(node.serial, Act.INCREMENT))
        assertTrue(controls.perform(node.serial, Act.INCREMENT))
        assertEquals(120.0, size, 1e-8)
        for (text in listOf(".15", ".61", "NaN", "Infinity", "abc", null))
            assertFalse(controls.perform(node.serial, Act.SET_VALUE, text))
        assertTrue(controls.perform(node.serial, Act.SET_VALUE, (50.0 / 300).toString()))
        assertFalse(controls.perform(node.serial, Act.DECREMENT))
        draw(Axis.VERTICAL)
        assertFalse(controls.perform(node.serial, Act.INCREMENT))
        assertEquals(Axis.HORIZONTAL, controls.semantics.nodes.single().info.range?.orientation)
        assertEquals(50.0, size, 1e-8)
    }
}
