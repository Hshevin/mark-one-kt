package io.github.hshevin.marki

import kotlin.test.*

/** Exercise native text metrics both while painting and on the input pass before the next frame. */
internal class TextProbe : WindowContent {
    private var widths = emptyList<Double?>()
    private var clicked = false
    private var frames = 0

    override fun paint(scene: Scene, bounds: Rect) = with(scene) {
        frames++
        widths = listOf(
            labelWidth("文件 Wi", 15.0), labelWidth("文件 Wi\nsecond", 15.0),
            labelWidth("文件 Wi ", 15.0), labelWidth("文件 Wi", 15.0, strong = true),
            fixedWidth("iiii", 14.0), fixedWidth("WWWW", 14.0),
        )
        val box = Rect(10.0, 8.0, widths[0] ?: 1.0, 30.0)
        label("文件 Wi", box, 15.0)
        fixed("iiii WWWW", Rect(10.0, 50.0, 250.0, 24.0), 14.0)
        curve(Pt(2.0, 80.0), Pt(25.0, 80.0), Pt(15.0, 100.0), Pt(40.0, 100.0), colors.text)
        hit("measured", box) { clicked = true }
    }

    fun check(window: Window) {
        val painted = widths
        assertEquals(6, painted.size)
        painted.forEach { assertTrue(assertNotNull(it) > 0) }
        assertEquals(painted[0], painted[1])
        assertTrue(painted[2]!! > painted[0]!!)
        assertEquals(painted[4]!!, painted[5]!!, 0.05)
        val at = Pt(10.0 + painted.first()!! - 0.5, 15.0)
        val before = frames
        window.invalidate()
        window.surface.press(at)
        assertTrue(frames > before)
        assertEquals(painted, widths)
        window.surface.release(at)
        assertTrue(clicked)
    }
}
