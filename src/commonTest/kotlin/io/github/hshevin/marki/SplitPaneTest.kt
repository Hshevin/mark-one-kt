package io.github.hshevin.marki

import kotlin.test.*

class SplitPaneTest {
    private val controls = Controls {}.apply { enableSemantics() }
    private var size = 90.0
    private val changes = mutableListOf<Double>()
    private val bounds = Rect(0.0, 0.0, 500.0, 500.0)

    private fun draw(axis: Axis = Axis.HORIZONTAL, width: Double = 300.0, origin: Double = 20.0): SplitPane {
        val split = SplitPane(Rect(10.0, 10.0, width, 240.0), axis, size, 50.0, 100.0, 180.0)
        val scene = controls.scene(TestCanvas(), palette, 2.0)
        controls.describe(scene, bounds) {
            scene.inside(Rect(origin, origin, 400.0, 400.0)) {
                split.handle(scene, "divider", "Details") {
                    size = it
                    changes += it
                }
            }
        }
        return split
    }

    @Test fun panesFillTheirParentAndClampingDoesNotOverwriteThePreference() {
        val wide = draw()
        assertEquals(Rect(10.0, 10.0, 90.0, 240.0), wide.first)
        assertEquals(Rect(100.0, 10.0, 210.0, 240.0), wide.second)
        assertEquals(70.0, draw(width = 170.0).position)
        val narrow = draw(width = 120.0)
        assertEquals(40.0, narrow.first.w)
        assertEquals(80.0, narrow.second.w)
        assertTrue(controls.hits.isEmpty())
        assertTrue(controls.semantics.nodes.isEmpty())
        assertEquals(90.0, draw().position)
        assertTrue(changes.isEmpty())
        val stack = draw(Axis.VERTICAL)
        assertEquals(Rect(10.0, 10.0, 300.0, 90.0), stack.first)
        assertEquals(Rect(10.0, 100.0, 300.0, 150.0), stack.second)
        assertEquals(0.0, draw(width = -10.0).first.w)
        assertFailsWith<IllegalArgumentException> { SplitPane(bounds, Axis.VERTICAL, Double.NaN) }
        assertFailsWith<IllegalArgumentException> { SplitPane(bounds, Axis.VERTICAL, 10.0, 20.0, 30.0, 19.0) }
    }

    @Test fun noSnapAtGrabAndCancelRestoresTheOriginalPreferenceAcrossFrames() {
        draw()
        assertTrue(controls.press(Pt(123.0, 65.0)))
        assertTrue(changes.isEmpty())
        controls.move(Pt(139.0, 210.0))
        assertEquals(106.0, size)
        draw(origin = 60.0)
        controls.move(Pt(290.0, 210.0))
        assertEquals(180.0, size)
        controls.cancel()
        controls.release(Pt.ZERO)
        assertEquals(listOf(106.0, 180.0, 90.0), changes)

        draw(width = 170.0)
        assertTrue(controls.press(Pt(100.0, 99.0)))
        controls.move(Pt(86.0, 99.0))
        assertEquals(56.0, size)
        controls.move(Pt(100.0, 99.0))
        assertEquals(70.0, size)
        controls.cancel()
        assertEquals(90.0, size)
    }

    @Test fun verticalMovementIgnoresXAndAReplacedGripCancelsOnRelease() {
        draw(Axis.VERTICAL)
        assertTrue(controls.press(Pt(80.0, 118.0)))
        controls.release(Pt(-300.0, 138.0))
        assertEquals(110.0, size)
        draw(Axis.VERTICAL)
        controls.press(Pt(80.0, 140.0))
        controls.move(Pt(134.0, 74.0))
        assertEquals(50.0, size)
        draw(Axis.HORIZONTAL)
        controls.release(Pt(40.0, 120.0))
        assertEquals(110.0, size)
    }

    @Test fun accessibleLimitsUseTheDisplayedPositionAndOldSplitsRetire() {
        draw()
        val node = controls.semantics.nodes.single()
        assertEquals(Role.SPLITTER, node.info.role)
        assertEquals(ControlRange(50.0, 180.0, 90.0, 10.0, Axis.VERTICAL), node.info.range)
        assertTrue(controls.perform(node.serial, Act.INCREMENT))
        assertTrue(controls.perform(node.serial, Act.INCREMENT))
        assertEquals(110.0, size)
        for (text in listOf("49", "181", "NaN", "Infinity", "abc", null))
            assertFalse(controls.perform(node.serial, Act.SET_VALUE, text))
        assertTrue(controls.perform(node.serial, Act.SET_VALUE, "50"))
        assertFalse(controls.perform(node.serial, Act.DECREMENT))
        draw(Axis.VERTICAL)
        assertFalse(controls.perform(node.serial, Act.INCREMENT))
        assertEquals(Axis.HORIZONTAL, controls.semantics.nodes.single().info.range?.orientation)
        assertEquals(50.0, size)
    }
}
