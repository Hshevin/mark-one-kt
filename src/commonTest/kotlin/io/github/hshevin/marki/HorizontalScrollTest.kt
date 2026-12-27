package io.github.hshevin.marki

import kotlin.test.*

class HorizontalScrollTest {
    private val scroll = ScrollState(100.0).apply { layout(500.0, 100.0) }
    private val controls = Controls {}.apply { enableSemantics() }
    private var changes = 0

    private fun draw(x: Double = 80.0, width: Double = 100.0) {
        val scene = controls.scene(TestCanvas(), palette, 2.0)
        controls.describe(scene, Rect(0.0, 0.0, 500.0, 200.0)) {
            scene.inside(Rect(x, 20.0, width, 60.0)) {
                scroll.bar(scene, "code", "Code", Rect(0.0, 40.0, 100.0, 10.0), Axis.HORIZONTAL) { changes++ }
            }
        }
    }

    @Test fun horizontalGrabAndPagingUseLocalXAcrossRepaintAndCancel() {
        draw()
        assertTrue(controls.press(Pt(105.0, 65.0)))
        controls.move(Pt(125.0, 150.0))
        assertEquals(200.0, scroll.offset)
        draw(110.0)
        controls.move(Pt(145.0, -30.0))
        assertEquals(300.0, scroll.offset)
        controls.cancel()
        assertEquals(100.0, scroll.offset)
        assertEquals(3, changes)
        draw()
        controls.press(Pt(170.0, 65.0))
        controls.release(Pt(170.0, 65.0))
        assertEquals(200.0, scroll.offset)
        draw()
        controls.press(Pt(82.0, 65.0))
        assertEquals(100.0, scroll.offset)
        scroll.layout(125.0, 100.0)
        controls.cancel()
        assertEquals(25.0, scroll.offset)
    }

    @Test fun clippedRangeKeepsItsAxisAndSharesOnePositionWithWheelAndDrag() {
        draw(width = 3.0)
        val bar = controls.semantics.nodes.single()
        assertEquals(Rect(80.0, 60.0, 3.0, 10.0), bar.info.at)
        assertEquals(Axis.HORIZONTAL, bar.info.range?.orientation)
        assertTrue(controls.perform(bar.serial, Act.SET_VALUE, "64"))
        assertTrue(controls.perform(bar.serial, Act.INCREMENT))
        assertTrue(scroll.scroll(-50.0))
        assertTrue(controls.perform(bar.serial, Act.DECREMENT))
        assertEquals(14.0, scroll.offset)
        draw()
        assertEquals(bar.serial, controls.semantics.nodes.single().serial)
        scroll.layout(50.0, 100.0)
        draw()
        assertTrue(controls.semantics.nodes.isEmpty())
        assertTrue(controls.hits.isEmpty())
        assertFalse(controls.perform(bar.serial, Act.SET_VALUE, "10"))
    }
}
