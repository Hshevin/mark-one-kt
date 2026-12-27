package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

class MotionTest {
    private var redraws = 0
    private var timer: (() -> Unit)? = null
    private val transitions = Transitions({ delay, action ->
        assertEquals(16, delay)
        assertNull(timer)
        timer = action
        Cancellation { timer = null }
    }) { redraws++ }

    @Test fun oneClockReversesFromTheCurrentPositionAndStopsAtRest() {
        fun draw(now: Long, checked: Boolean): Double {
            transitions.begin(now)
            val t = transitions.fraction("switch", checked, 100)
            assertEquals(t, transitions.fraction("other", checked, 100))
            transitions.end()
            return t
        }
        assertEquals(0.0, draw(0, false))
        assertNull(timer)
        assertEquals(0.0, draw(10, true))
        val tick = assertNotNull(timer)
        timer = null
        tick()
        assertEquals(1, redraws)
        assertEquals(0.5, draw(60, true))
        assertEquals(0.5, draw(60, false))
        assertEquals(0.25, draw(110, false))
        assertEquals(0.0, draw(160, false))
        assertNull(timer)
    }

    @Test fun reducedMotionAndRemovedRowsDropOldTracksAndPendingFrames() {
        transitions.begin(0)
        assertEquals(1.0, transitions.fraction("row", true, 160))
        transitions.end()
        transitions.begin(16)
        transitions.fraction("row", false, 160)
        transitions.end()
        assertNotNull(timer)
        transitions.begin(32)
        assertEquals(0.0, transitions.fraction("row", false, 0))
        transitions.end()
        assertNull(timer)
        transitions.begin(40)
        assertEquals(0.0, transitions.fraction("row", false, 160))
        transitions.end()
        transitions.begin(56)
        transitions.fraction("row", true, 160)
        transitions.end()
        transitions.clear()
        assertNull(timer)
    }
}
