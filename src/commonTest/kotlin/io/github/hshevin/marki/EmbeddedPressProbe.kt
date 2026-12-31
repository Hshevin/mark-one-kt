package io.github.hshevin.marki

import kotlin.test.*

/** Run the same back-to-back sequence through the native adapter, without pumping events. */
internal class EmbeddedPressProbe : SurfaceContent {
    lateinit var host: Surface
    val tool = Rect(4.0, 6.0, 80.0, 30.0)
    val page = Pt(135.0, 115.0)
    var paints = 0
    var clicks = 0
    var pan = 0.0
    private var down: Pt? = null

    fun paint(canvas: Canvas, bounds: Rect, scale: Double) {
        val frame = ++paints
        host.frame(scale) { hits, hover, pressed ->
            val scene = Scene(canvas, palette, scale, hits, hover, pressed)
            host.describe(scene, bounds) {
                scene.fill(bounds, palette.surface)
                scene.item("tool", tool, "Tool", role = Role.BUTTON) {
                    assertEquals(frame, paints)
                    clicks++
                    host.invalidate()
                }
            }
        }
    }

    override fun wheel(at: Pt, dx: Double, dy: Double, zoom: Boolean) = host.invalidate()
    override fun press(at: Pt, clicks: Int, shift: Boolean, middle: Boolean, hit: Hit?) {
        down = at
        host.invalidate()
    }
    override fun drag(at: Pt) { pan = at.x - assertNotNull(down).x; host.invalidate() }
    override fun cancel() { down = null; pan = 0.0; host.invalidate() }

    fun verify() {
        fun click() {
            host.move(tool.center)
            host.press(tool.center)
            host.release(tool.center)
            host.move(Pt(-1.0, -1.0))
        }
        val start = paints
        assertTrue(start > 0)
        click()
        host.wheel(page, 0.0, -130.0, zoom = true)
        host.press(page)
        host.move(page + Pt(-24.0, 26.0))
        assertEquals(-24.0, pan, "host frames $start -> $paints")
        host.cancelPointer()
        assertEquals(0.0, pan)
        repeat(4) { click() }
        assertEquals(5, clicks)
        host.press(page)
        host.move(page + Pt(18.0, -6.0))
        assertEquals(18.0, pan)
        host.cancelPointer()
        assertEquals(0.0, pan)
        println("verified fresh host frames: $start -> $paints, commands=$clicks, drags=2")
    }
}
