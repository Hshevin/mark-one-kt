@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import consumer.gtk.*
import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import platform.posix.getenv
import kotlin.test.*

/** Uses only the public MarkI coordinate. Exercises both ways to lend a host window. */
class GtkToolWindowTest {
    private fun awaitPanel(reason: String, check: () -> Boolean) {
        repeat(400) { panel_step(); if (check()) return }
        fail(reason)
    }

    @Test fun resizeUsesLogicalUnitsAndEndsWithThisRealization() {
        assertNotEquals(0, start_gtk())
        val window = assertNotNull(tool_panel())
        var destroyed = false
        try {
            assertNull(gtkToolWindow(window))
            show_panel(window)
            val native = assertNotNull(tool_surface(window))
            val tool = assertNotNull(gtkToolWindow(window))
            try {
                assertNull(gtkToolWindow(native))
                assertNull(tool.mousePassthrough)
                assertFalse(tool.setMousePassthrough(true))
                awaitPanel("initial size") { tool.size == Pt(240.0, 120.0) }
                assertEquals(ResizeEdge.TOP_LEFT, tool.hit(Pt(2.0, 1.0), 4.0))
                if (tool.resizeMode == ResizeMode.HOST) {
                    val start = assertNotNull(tool.bounds)
                    assertEquals(ResizeMode.HOST, tool.beginResize(ResizeEdge.TOP_LEFT, Pt(2.0, 1.0)))
                    assertTrue(tool.resizeBy(Pt(-40.0, -20.0)))
                    val next = Rect(start.x - 40, start.y - 20, 280.0, 140.0)
                    awaitPanel("move and resize") { tool.bounds == next }
                    assertTrue(tool.endResize(cancel = true))
                    awaitPanel("rollback") { tool.bounds == start }
                } else {
                    assertNull(tool.bounds)
                    assertEquals(ResizeMode.UNAVAILABLE, tool.beginResize(ResizeEdge.RIGHT, Pt(238.0, 15.0)))
                }
            } finally { tool.close() }
            val borrowed = assertNotNull(gtkToolWindow(native))
            try {
                assertNull(gtkToolWindow(window))
                assertTrue(borrowed.live)
                unmount_area(window)
                destroyed = true
                assertFalse(borrowed.live)
                assertNull(borrowed.size)
                assertNull(borrowed.bounds)
                assertFalse(borrowed.resizeBy(Pt.ZERO))
            } finally { borrowed.close() }
        } finally { if (!destroyed) unmount_area(window) }
    }

    @Test fun inputRegionControlIsOptInAndOutlivesTheBorrowedCairoRegion() {
        assertNotEquals(0, start_gtk())
        val window = assertNotNull(tool_panel())
        try {
            show_panel(window)
            val region = assertNotNull(panel_input(window, 165))
            val tool = try { assertNotNull(gtkToolWindow(window, normalInputRegion = region)) }
                finally { free_panel_input(region) }
            tool.use {
                assertEquals(false, tool.mousePassthrough)
                assertTrue(tool.setMousePassthrough(true))
                assertEquals(true, tool.mousePassthrough)
                assertTrue(tool.restoreMousePassthrough())
                assertEquals(false, tool.mousePassthrough)
                assertTrue(tool.setMousePassthrough(true))
            }
            assertFalse(tool.live)
            assertNotNull(gtkToolWindow(window, normalInputRegion = null)).use {
                assertEquals(false, it.mousePassthrough)
            }
        } finally { unmount_area(window) }
    }

    /** Opt in on a dedicated display. Press the left half, then the same point with the upper
     * window transparent, then the right and left halves after the original shape is restored. */
    @Test fun pointerEventsFollowTheToolInputShapeAndItsRestoration() {
        if (getenv("MARKI_TOOL_POINTER")?.toKString() != "1") return
        assertNotEquals(0, start_gtk())
        val lower = assertNotNull(tool_panel())
        val upper = assertNotNull(tool_panel())
        try {
            watch_panel(lower, 0)
            watch_panel(upper, 1)
            show_panel(lower)
            repeat(25) { panel_step() }
            show_panel(upper)
            repeat(35) { panel_step() }
            val region = assertNotNull(panel_input(upper, 155))
            val tool = try { assertNotNull(gtkToolWindow(upper, normalInputRegion = region)) }
                finally { free_panel_input(region) }
            tool.use {
                assertEquals(ResizeMode.HOST, tool.resizeMode)
                assertNotNull(gtkToolWindow(lower)).use { assertEquals(tool.bounds, it.bounds) }
                fun clicks(above: Int, below: Int) {
                    awaitPanel("expected upper=$above, lower=$below") {
                        panel_presses(upper) == above && panel_presses(lower) == below
                    }
                }
                println("Press left ${tool.bounds}")
                clicks(1, 0)
                assertTrue(tool.setMousePassthrough(true))
                clicks(1, 1)
                tool.close()
                clicks(1, 2)
                clicks(2, 2)
            }
        } finally { unmount_area(upper); unmount_area(lower) }
    }

    /** Count both windows. Just suppressing the click inside GDK would leave the second
     * window with zero presses even when the tool claims to have enabled passthrough. */
    @Test fun waylandDeliversTheSecondClickBehindAnIdlePanel() {
        if (getenv("MARKI_WAYLAND_POINTER")?.toKString() != "1") return
        assertNotEquals(0, start_gtk())
        val lower = assertNotNull(tool_panel())
        val upper = assertNotNull(tool_panel())
        try {
            watch_panel(lower, 0)
            watch_panel(upper, 1)
            arrange_tool_panels(lower, upper)
            show_panel(lower)
            repeat(50) { panel_step() }
            show_panel(upper)
            assertNotNull(gtkToolWindow(upper, normalInputRegion = null)).use { tool ->
                assertEquals(ResizeMode.SYSTEM, tool.resizeMode)
                fun clicks(above: Int, below: Int) {
                    repeat(1200) {
                        panel_step()
                        if (panel_presses(upper) == above && panel_presses(lower) == below) return
                    }
                    fail("Expected $above/$below clicks, got ${panel_presses(upper)}/${panel_presses(lower)}")
                }
                clicks(1, 0)
                assertTrue(tool.setMousePassthrough(true))
                clicks(1, 1)
                assertTrue(tool.restoreMousePassthrough())
                clicks(2, 1)
            }
        } finally { unmount_area(upper); unmount_area(lower) }
    }

    private class Probe(val tool: ToolWindow) {
        var edge: ResizeEdge? = null
        var wrongTime: ResizeMode? = null
        var result: ResizeMode? = null
        fun press(at: Pt, button: Int, time: UInt): Int {
            val hit = tool.hit(at, 12.0) ?: return 0
            edge = hit
            wrongTime = tool.beginResize(hit, at, button = button, timestamp = time + 1u)
            result = tool.beginResize(hit, at, button = button, timestamp = time)
            return 1
        }
    }

    /** Opt in only on a dedicated Wayland desktop. Drag the bottom-right corner outwards. */
    @Test fun waylandTakesTheLivePressAndReportsTheConfiguredSize() {
        if (getenv("MARKI_WAYLAND_RESIZE")?.toKString() != "1") return
        assertNotEquals(0, start_gtk())
        val window = assertNotNull(tool_panel())
        try {
            show_panel(window)
            val tool = assertNotNull(gtkToolWindow(window))
            val probe = Probe(tool)
            val ref = StableRef.create(probe)
            try {
                assertEquals(ResizeMode.SYSTEM, tool.resizeMode)
                assertNull(tool.bounds)
                panel_listen(window, ref.asCPointer(), staticCFunction { ctx, x, y, button, time ->
                    ctx!!.asStableRef<Probe>().get().press(Pt(x, y), button, time)
                })
                var last = tool.size
                var stable = 0
                repeat(2000) {
                    panel_step()
                    val actual = tool.size
                    stable = if (actual == last) stable + 1 else 0
                    last = actual
                    if (stable >= 100 && probe.result != null && actual != null && actual.x > 250 && actual.y > 130) {
                        assertEquals(ResizeEdge.BOTTOM_RIGHT, probe.edge)
                        assertEquals(ResizeMode.UNAVAILABLE, probe.wrongTime)
                        assertEquals(ResizeMode.SYSTEM, probe.result)
                        assertNull(tool.bounds)
                        assertFalse(tool.endResize())
                        println("Wayland resize verified at $actual")
                        return
                    }
                }
                fail("Expected bottom-right drag, got ${probe.edge}, ${probe.result}, ${tool.size}")
            } finally { tool.close(); ref.dispose() }
        } finally { unmount_area(window) }
    }
}
