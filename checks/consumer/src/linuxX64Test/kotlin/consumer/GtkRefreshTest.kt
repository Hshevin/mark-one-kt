@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import consumer.gtk.*
import io.github.hshevin.marki.*
import io.github.hshevin.marki.design.*
import kotlinx.cinterop.*
import kotlin.test.*

/** A host-owned drawing area. There is no GtkView and no synchronous event pump. */
class GtkRefreshTest {
    private class Host : SurfacePeer {
        val access: GtkAccess = GtkAccess(::redraw) { current }
        val canvas get() = access.widget
        val surface = Surface(this, object : SurfaceContent {})
        private val regions = AccessRegions().apply { update(listOf(AccessRegion("page", surface))) }
        private val ui = UiState(surface, animate = false)
        private val theme = Theme(false)
        var current = true
        var painted = false
        var drawing = false
        var frames = 0
        var page = 0
        var opened = -1
        var refreshes = 0
        var nestedDraw = false

        override fun redraw() = queue_canvas(canvas)
        override fun edit(token: Int, field: TextField, box: Rect, style: FieldStyle) = false
        override fun place(box: Rect, style: FieldStyle) {}
        override fun endEdit(): String? = null
        override fun copy(text: String) = false

        init {
            surface.keyboardNavigation = true
            surface.refreshForInput = {
                if (current && painted && !drawing) {
                    refreshes++
                    refresh_canvas(canvas)
                }
            }
        }

        fun draw(cr: COpaquePointer?, width: Int, height: Int, scale: Int) {
            if (cr == null) { painted = false; return }
            if (drawing) { nestedDraw = true; return }
            drawing = true
            try {
                val version = page
                val bounds = Rect(0.0, 0.0, width.toDouble(), height.toDouble())
                val density = scale.toDouble()
                surface.frame(density) { hits, hover, down ->
                    val scene = Scene(systemCanvas(cr), theme.palette.colors(), density, hits, hover, down)
                    surface.describe(scene, bounds) {
                        ui.paint(scene, bounds, theme) {
                            button("action", "Page $version", subject = version.toString()) { opened = version }
                        }
                    }
                }
                access.showRegions(regions)
                frames++
                painted = true
            } finally { drawing = false }
        }

        fun route(name: String) {
            if (name == "f6" || surface.keyboardNavigationActive) surface.key(Key(name))
            else if (name == "right") {
                page++
                surface.invalidate()
            }
        }

        fun awaitFrame(previous: Int) {
            repeat(200) {
                if (frames > previous) return
                panel_step()
            }
            fail("Missing normal canvas draw")
        }
    }

    @Test fun reenterNavigationAfterPagingWithoutDispatchingAnotherEvent() {
        assertNotEquals(0, start_gtk())
        val h = Host()
        val ref = StableRef.create(h)
        bind_canvas(h.canvas, ref.asCPointer(), staticCFunction { owner, cr, width, height, scale ->
            checkNotNull(owner).asStableRef<Host>().get().draw(cr, width, height, scale)
        })
        val window = assertNotNull(mount_area(h.canvas))
        try {
            h.awaitFrame(0)
            for (exit in listOf("escape", "f6")) {
                val previous = h.frames
                h.route("f6")
                h.awaitFrame(previous)
                val first = assertNotNull(h.surface.semantics.focus)
                val frames = h.frames
                val refreshes = h.refreshes
                val nextPage = h.page + 1
                h.route(exit)
                h.route("right")
                assertFalse(h.surface.keyboardNavigationActive)
                assertEquals(nextPage, h.page)
                assertEquals(first, h.surface.semantics.focus)
                assertEquals(frames, h.frames)
                val idle = queue_canary()
                h.route("f6")
                assertEquals(1, cancel_canary(idle), "The synchronous draw dispatched an idle event")
                assertEquals(refreshes + 1, h.refreshes)
                assertEquals(frames + 1, h.frames)
                assertTrue(h.surface.keyboardNavigationActive)
                assertFalse(h.surface.perform(first, Act.PRESS))
                assertEquals(-1, h.opened)
                h.route("enter")
                assertEquals(nextPage, h.opened)
                h.opened = -1
                h.surface.blur()
                h.awaitFrame(h.frames)
            }
            val before = h.frames
            h.current = false
            h.surface.invalidate()
            h.route("f6")
            assertFalse(h.surface.keyboardNavigationActive)
            h.current = true
            hide_canvas(h.canvas)
            refresh_canvas(h.canvas)
            assertFalse(h.painted)
            show_canvas(h.canvas)
            h.route("f6")
            assertEquals(before, h.frames)
            assertFalse(h.surface.keyboardNavigationActive)
            h.awaitFrame(before)
            h.surface.invalidate()
            h.route("f6")
            assertTrue(h.surface.keyboardNavigationActive)
            assertFalse(h.nestedDraw)
        } finally {
            h.surface.close()
            h.access.close()
            unmount_area(window)
            ref.dispose()
        }
    }
}
