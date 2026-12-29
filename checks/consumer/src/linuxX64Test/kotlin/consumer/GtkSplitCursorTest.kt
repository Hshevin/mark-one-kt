@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import consumer.gtk.*
import io.github.hshevin.marki.*
import kotlin.test.*

class GtkSplitCursorTest {
    @Test fun canvasAndCaptureChangeDirectionAndReturnToTheInheritedCursor() {
        assertNotEquals(0, start_gtk())
        var painted = 0
        var locked = false
        val ink = Rgba(0, 0, 0)
        val colors = Colors(ink, ink, ink, ink, ink, ink, ink, ink, ink, ink, ink)
        lateinit var view: GtkView
        view = GtkView(object : SurfaceContent {}, { view.queueDraw() }, { cr, width, height, scale, _ ->
            val bounds = Rect(0.0, 0.0, width, height)
            view.surface.frame(scale) { hits, over, down ->
                val scene = Scene(systemCanvas(cr), colors, scale, hits, over, down)
                view.surface.describe(scene, bounds) {
                    SplitPane(bounds, Axis.HORIZONTAL, 90.0, 90.0, 40.0, if (locked) 90.0 else 190.0)
                        .handle(scene, "x", "Columns") {}
                    SplitPane(bounds, Axis.VERTICAL, 120.0).handle(scene, "y", "Rows") {}
                }
                painted++
            }
        })
        val widget = view.widget
        val window = assertNotNull(mount_area(widget))
        fun draw() {
            val before = painted
            view.queueDraw()
            repeat(150) { panel_step(); if (painted > before) return }
            fail("missing drawing area expose")
        }
        try {
            draw()
            canvas_pointer(widget, 0, 90.0, 10.0)
            val columns = assertNotNull(canvas_cursor(widget))
            canvas_pointer(widget, 1, 90.0, 10.0)
            canvas_pointer(widget, 0, 240.0, 120.0)
            assertEquals(columns, canvas_cursor(widget))
            canvas_pointer(widget, 2, 240.0, 120.0)
            val rows = assertNotNull(canvas_cursor(widget))
            assertNotEquals(columns, rows)
            // GDK can report a leave inside the canvas when crossing to a native child.
            canvas_pointer(widget, 3, 240.0, 120.0)
            assertNull(canvas_cursor(widget))
            canvas_pointer(widget, 0, 90.0, 10.0)
            assertNotNull(canvas_cursor(widget))
            locked = true
            draw()
            assertNull(canvas_cursor(widget))
        } finally {
            view.close()
            unmount_area(window)
        }
    }
}
