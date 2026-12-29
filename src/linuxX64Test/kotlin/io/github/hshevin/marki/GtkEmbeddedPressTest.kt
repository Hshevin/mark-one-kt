@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.marki_gtk_iteration
import kotlinx.cinterop.*
import kotlin.test.*
import platform.posix.*
import kotlin.time.TimeSource

class GtkEmbeddedPressTest {
    @Test fun newExposuresRouteConsecutiveEventsInTheEmbeddedCanvas() {
        if (getenv("MARKI_TEST_DAMAGE_GTK")?.toKString() != "1") return
        fun symbol(name: String) = checkNotNull(dlsym(null, name))
        val init = symbol("gtk_init_check").reinterpret<CFunction<(COpaquePointer?, COpaquePointer?) -> Int>>()
        assertNotEquals(0, init(null, null))
        val window = checkNotNull(symbol("gtk_window_new").reinterpret<CFunction<(Int) -> COpaquePointer?>>() (0))
        val size = symbol("gtk_window_set_default_size").reinterpret<CFunction<(COpaquePointer?, Int, Int) -> Unit>>()
        val add = symbol("gtk_container_add").reinterpret<CFunction<(COpaquePointer?, COpaquePointer?) -> Unit>>()
        val show = symbol("gtk_widget_show_all").reinterpret<CFunction<(COpaquePointer?) -> Unit>>()
        val hide = symbol("gtk_widget_hide").reinterpret<CFunction<(COpaquePointer?) -> Unit>>()
        val destroy = symbol("gtk_widget_destroy").reinterpret<CFunction<(COpaquePointer?) -> Unit>>()
        val probe = EmbeddedPressProbe()
        lateinit var view: GtkView
        view = GtkView(probe, { view.queueDraw() }, { cr, width, height, scale, _ ->
            probe.paint(systemCanvas(cr), Rect(0.0, 0.0, width, height), scale)
        })
        probe.host = view.surface
        try {
            size(window, 320, 240)
            add(window, view.widget)
            show(window)
            val start = TimeSource.Monotonic.markNow()
            while (probe.paints == 0 && start.elapsedNow().inWholeSeconds < 5)
                if (marki_gtk_iteration() == 0) usleep(500u)
            probe.verify()
            hide(window)
            probe.host.invalidate()
            probe.host.press(probe.tool.center)
            probe.host.release(probe.tool.center)
            assertEquals(5, probe.clicks)
        } finally {
            view.close()
            destroy(window)
        }
    }
}
