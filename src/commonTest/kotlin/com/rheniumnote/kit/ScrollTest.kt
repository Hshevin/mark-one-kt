package com.rheniumnote.kit

import com.rheniumnote.core.geometry.Pt
import com.rheniumnote.core.geometry.Rect
import kotlin.test.*

class ScrollTest {
    private val scroll = ScrollState(100.0)
    private val controls = Controls {}
    private val bounds = Rect(0.0, 0.0, 500.0, 400.0)
    private var changes = 0

    private fun frame(y: Double = 20.0) {
        val scene = controls.scene(TestCanvas(), palette, 2.0)
        controls.describe(scene, bounds) {
            scene.inside(Rect(80.0, y, 140.0, 100.0)) {
                scroll.bar(scene, "bar", "滚动目录", Rect(130.0, 0.0, 10.0, 100.0)) { changes++ }
            }
        }
    }

    @Test fun layoutRestoresThenClampsAndRevealMovesOnlyAsFarAsNeeded() {
        scroll.layout(500.0, 100.0)
        assertEquals(100.0, scroll.offset)
        assertFalse(scroll.reveal(100.0, 200.0))
        assertTrue(scroll.reveal(190.0, 204.5))
        assertEquals(104.5, scroll.offset)
        assertTrue(scroll.reveal(90.0, 105.0))
        assertEquals(90.0, scroll.offset)
        assertTrue(scroll.reveal(150.0, 350.0))
        assertEquals(150.0, scroll.offset)
        assertTrue(scroll.scroll(350.0))
        assertEquals(400.0, scroll.offset)
        assertFalse(scroll.scroll(8.0))
        scroll.layout(500.0, 300.0)
        assertEquals(200.0, scroll.offset)
        assertFalse(scroll.scrollTo(Double.NaN))
        assertFalse(scroll.scroll(Double.POSITIVE_INFINITY))
        assertFalse(scroll.reveal(90.0, 30.0))
        assertEquals(200.0, scroll.offset)
        scroll.layout(0.0, 100.0)
        assertEquals(0.0, scroll.offset)
        assertEquals(0.0, scroll.maximum)
        controls.enableSemantics()
        frame()
        assertTrue(controls.hits.isEmpty())
        assertTrue(controls.semantics.nodes.isEmpty())
    }

    @Test fun draggingKeepsTheGrabPointAndCancelRestoresTheOriginalValueAcrossFrames() {
        scroll.layout(500.0, 100.0)
        frame()
        val start = Pt(215.0, 47.0)
        assertTrue(controls.press(start))
        assertEquals(100.0, scroll.offset)
        controls.move(Pt(215.0, 67.0))
        assertEquals(200.0, scroll.offset)
        frame(50.0)
        controls.move(Pt(215.0, 87.0))
        assertEquals(300.0, scroll.offset)
        controls.cancel()
        controls.release(Pt.ZERO)
        assertEquals(100.0, scroll.offset)
        assertEquals(3, changes)

        frame()
        controls.press(start)
        controls.release(Pt(215.0, 250.0))
        assertEquals(400.0, scroll.offset)
        controls.cancel()
        assertEquals(400.0, scroll.offset)
        frame()
        controls.press(Pt(215.0, 30.0))
        assertEquals(300.0, scroll.offset)
        controls.release(Pt(215.0, 30.0))
        assertEquals(300.0, scroll.offset)
    }

    @Test fun removingAnActiveBarCancelsItsPreviewAndHonorsTheNewLimit() {
        scroll.layout(500.0, 100.0)
        frame()
        controls.press(Pt(215.0, 45.0))
        controls.move(Pt(215.0, 25.0))
        assertEquals(0.0, scroll.offset)
        scroll.layout(125.0, 100.0)
        controls.scene(TestCanvas(), palette, 1.0)
        controls.release(Pt(215.0, 25.0))
        assertEquals(25.0, scroll.offset)
    }

    @Test fun oneAccessibleRangeUsesTheSameOffsetAsWheelAndDrag() {
        scroll.layout(500.0, 100.0)
        controls.enableSemantics()
        frame()
        val bar = controls.semantics.nodes.single()
        assertEquals(Role.SCROLL_BAR, bar.info.role)
        assertEquals(Rect(210.0, 20.0, 10.0, 100.0), bar.info.at)
        val range = assertNotNull(bar.info.range)
        assertEquals(100.0, range.current)
        assertEquals(400.0, range.maximum)
        assertEquals(setOf(Act.INCREMENT, Act.DECREMENT, Act.SET_VALUE), bar.info.acts)
        assertTrue(controls.perform(bar.serial, Act.INCREMENT))
        assertEquals(100.0 + range.step, scroll.offset)
        frame()
        assertTrue(controls.perform(bar.serial, Act.DECREMENT))
        assertEquals(100.0, scroll.offset)
        frame()
        for (value in listOf(null, "invalid", "NaN", "Infinity", "-1", "401")) {
            assertFalse(controls.perform(bar.serial, Act.SET_VALUE, value))
        }
        assertTrue(controls.perform(bar.serial, Act.SET_VALUE, "100"))
        assertEquals(2, changes)
        assertTrue(controls.perform(bar.serial, Act.SET_VALUE, "356.75"))
        assertEquals(356.75, scroll.offset)
        assertEquals(3, changes)
        frame()
        assertEquals(356.75, controls.semantics.nodes.single().info.range?.current)
        controls.clear()
        assertFalse(controls.perform(bar.serial, Act.SET_VALUE, "0"))
    }

    @Test fun aShortScrollRangeNeverAdvertisesAStepBeyondItsEntireLength() {
        scroll.layout(101.0, 100.0)
        controls.enableSemantics()
        frame()
        val bar = controls.semantics.nodes.single()
        assertEquals(1.0, assertNotNull(bar.info.range).step)
        assertTrue(controls.perform(bar.serial, Act.DECREMENT))
        assertEquals(0.0, scroll.offset)
    }
}
