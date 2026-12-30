@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.design.*
import io.github.hshevin.marki.system.marki_gtk_iteration
import kotlinx.cinterop.*
import platform.posix.*
import kotlin.test.*
import kotlin.time.TimeSource

class GtkCollectionTest {
    @Test fun mappedViewportRefreshesBeforeRapidEmbeddedActivation() {
        if (getenv("MARKI_TEST_DAMAGE_GTK")?.toKString() != "1") return
        fun symbol(name: String) = checkNotNull(dlsym(null, name))
        val init = symbol("gtk_init_check").reinterpret<CFunction<(COpaquePointer?, COpaquePointer?) -> Int>>()
        assertNotEquals(0, init(null, null))
        val window = checkNotNull(symbol("gtk_window_new").reinterpret<CFunction<(Int) -> COpaquePointer?>>() (0))
        val size = symbol("gtk_window_set_default_size").reinterpret<CFunction<(COpaquePointer?, Int, Int) -> Unit>>()
        val add = symbol("gtk_container_add").reinterpret<CFunction<(COpaquePointer?, COpaquePointer?) -> Unit>>()
        val show = symbol("gtk_widget_show_all").reinterpret<CFunction<(COpaquePointer?) -> Unit>>()
        val destroy = symbol("gtk_widget_destroy").reinterpret<CFunction<(COpaquePointer?) -> Unit>>()
        val page = KeyboardProbe()
        lateinit var view: GtkView
        view = GtkView(page, { view.queueDraw() }, { cr, w, h, density, _ ->
            val box = Rect(0.0, 0.0, w, h)
            view.surface.frame(density) { hits, hover, down ->
                val scene = Scene(systemCanvas(cr), palette, density, hits, hover, down)
                view.surface.describe(scene, box) { page.paint(scene, box) }
            }
        })
        page.state = UiState(view.surface, animate = false)
        try {
            size(window, 340, 220)
            add(window, view.widget)
            view.surface.keyboardNavigation = true
            show(window)
            fun waitForPaint(previous: Int) {
                val start = TimeSource.Monotonic.markNow()
                while (page.paints == previous && start.elapsedNow().inWholeSeconds < 5)
                    if (marki_gtk_iteration() == 0) usleep(500u)
                assertTrue(page.paints > previous)
            }
            waitForPaint(0)
            val surface = view.surface
            val display = surface.refreshForInput
            surface.refreshForInput = null
            try {
                var pages = 0
                fun route(name: String) {
                    if ((name == "f6" || surface.keyboardNavigationActive) && surface.key(Key(name), view.composing)) return
                    if (name == "right") pages++
                }
                val before = page.paints
                route("f6")
                assertTrue(surface.keyboardNavigationActive)
                waitForPaint(before)
                page.checkFocus(surface, 0)
                val focused = page.paints
                route("escape")
                assertFalse(surface.keyboardNavigationActive)
                assertNotNull(surface.semantics.focus)
                route("right")
                assertEquals(1, pages)
                assertEquals(focused, page.paints)
                waitForPaint(focused)
                assertNull(surface.semantics.focus)
            } finally { surface.refreshForInput = display }
            for (name in listOf("f6", "right", "right", "right", "enter", "pageDown", "pageDown", "space"))
                assertTrue(view.surface.key(Key(name), view.composing), name)
            assertEquals(listOf(3, 11), page.opened)
            page.checkFocus(view.surface, 11)
        } finally {
            view.close()
            destroy(window)
        }
    }
}
