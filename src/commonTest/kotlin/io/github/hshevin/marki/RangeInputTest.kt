package io.github.hshevin.marki

import kotlin.test.*

class RangeInputTest {
    private val box = Rect(9.5, 12.25, 100.0, 20.0)
    private val area = Rect(15.25, 22.5, 72.0, 56.0)
    private val range = ControlRange(0.0, 100.0, 10.0, 2.5, Axis.HORIZONTAL)

    @Test fun localPositionUsesTheWholeUnclippedTrackAndStaysStableUntilRelease() {
        val controls = Controls {}
        val moves = mutableListOf<Pt>()
        val previews = mutableListOf<Double>()
        val commits = mutableListOf<Double>()
        val starts = mutableListOf<String>()
        val origin = box.topLeft + area.topLeft
        fun frame(at: Rect = area) {
            val scene = controls.scene(TestCanvas(), palette, 1.25)
            scene.inside(at) {
                scene.rangeInput("level", "Level", box, RangeInput(range,
                    valueAt = { point, bounds ->
                        moves += point
                        assertEquals(Rect(0.0, 0.0, 100.0, 20.0), bounds)
                        point.x
                    },
                    onBegin = { starts += "begin" }, onChange = previews::add, onCommit = commits::add,
                ))
            }
        }
        frame()
        assertEquals(62.5, controls.hits.single().at.w)
        assertTrue(controls.press(origin + Pt(25.0, 9.0)))
        frame(area.translate(3.0, 5.0))
        controls.move(origin + Pt(-5.0, -10.0))
        controls.release(origin + Pt(125.0, 18.0))
        assertEquals(listOf(Pt(25.0, 9.0), Pt(-5.0, -10.0), Pt(125.0, 18.0)), moves)
        assertEquals(listOf(25.0, 0.0, 100.0), previews)
        assertEquals(listOf("begin"), starts)
        assertEquals(listOf(100.0), commits)
    }

    @Test fun disabledOrReplacedTrackCancelsOnceWithoutSendingAnyMoreMotion() {
        for (replacement in listOf("disabled", "different", "gone")) {
            val controls = Controls {}
            val calls = mutableListOf<String>()
            fun frame(mode: String) {
                val scene = controls.scene(TestCanvas(), palette, 1.0)
                if (mode != "gone") scene.rangeInput("value", "Volume", box, RangeInput(range,
                    valueAt = { pos, _ -> pos.x }, onChange = { calls += "change" },
                    onCommit = { fail("stale commit") }, onCancel = { calls += "cancel $it" },
                ), enabled = mode != "disabled", subject = if (mode == "different") "B" else "A")
            }
            frame("start")
            assertTrue(controls.press(box.center))
            frame(replacement)
            controls.move(box.topLeft)
            frame("start")
            controls.release(box.center)
            controls.cancel()
            assertEquals(listOf("change", "cancel 10.0"), calls)
        }
    }

    @Test fun invalidRangesCannotReachAPointerOrANativeProvider() {
        for (invalid in listOf(range.copy(current = Double.NaN), range.copy(current = 150.0),
            range.copy(minimum = 100.0), range.copy(maximum = Double.POSITIVE_INFINITY),
            range.copy(step = 0.0), range.copy(step = Double.NaN),
            range.copy(minimum = -Double.MAX_VALUE, maximum = Double.MAX_VALUE))) {
            assertFailsWith<IllegalArgumentException> { RangeInput(invalid, { p, _ -> p.x }, {}) }
        }
    }
}
