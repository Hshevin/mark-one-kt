package io.github.hshevin.marki.design

import io.github.hshevin.marki.*
import kotlin.test.*

internal class AnimationLoopTest {
    private var draws = 0
    private val host = Surface(object : SurfacePeer {
        override fun redraw() { draws++ }
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit() = null
        override fun copy(text: String) = false
    }, object : SurfaceContent {})

    fun run(pump: (() -> Boolean) -> Unit) {
        var now = 0L
        val regions = listOf(UiState(host, "left"), UiState(host, "right"))
        val clock = MotionClock { now }
        for (region in regions) region.transitions!!.clock = clock
        val box = Rect(0.0, 0.0, 240.0, 120.0)
        fun frame(on: Boolean, reduce: Boolean = false) = host.frame(1.0) { targets, over, down ->
            val scene = Scene(MeasuredCanvas(), palette, 1.0, targets, over, down)
            val theme = Theme(false, motion = Motion(reduced = reduce))
            for ((index, state) in regions.withIndex()) {
                state.paint(scene, box, theme) {
                    motion.value("height", if (on) 80.0 else 20.0)
                    switch("switch$index", "Option", on) {}
                }
            }
        }
        fun drain() {
            var done = false
            MainLoop.after(60) { done = true }
            pump { done }
        }
        frame(false)
        frame(true)
        frame(true)
        drain()
        assertEquals(1, draws)
        now += 300
        frame(true)
        drain()
        assertEquals(1, draws)
        frame(false)
        frame(false, reduce = true)
        drain()
        assertEquals(1, draws)
        frame(false)
        frame(true)
        regions.first().clear()
        drain()
        assertEquals(2, draws)
        frame(false)
        host.close()
        drain()
        assertEquals(2, draws)
    }
}
