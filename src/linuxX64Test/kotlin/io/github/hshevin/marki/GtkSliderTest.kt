@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.marki_gtk_iteration
import kotlinx.cinterop.*
import kotlin.test.*
import platform.posix.*
import kotlin.time.TimeSource

class GtkSliderTest {
    @Test fun mappedDrawingAreaPublishesAnAtkSliderWithANumericValue() {
        if (getenv("MARKI_TEST_DAMAGE_GTK")?.toKString() != "1") return
        fun symbol(name: String) = checkNotNull(dlsym(null, name))
        val init = symbol("gtk_init_check").reinterpret<CFunction<(COpaquePointer?, COpaquePointer?) -> Int>>()
        assertNotEquals(0, init(null, null))
        val window = checkNotNull(symbol("gtk_window_new").reinterpret<CFunction<(Int) -> COpaquePointer?>>() (0))
        val size = symbol("gtk_window_set_default_size").reinterpret<CFunction<(COpaquePointer?, Int, Int) -> Unit>>()
        val add = symbol("gtk_container_add").reinterpret<CFunction<(COpaquePointer?, COpaquePointer?) -> Unit>>()
        val show = symbol("gtk_widget_show_all").reinterpret<CFunction<(COpaquePointer?) -> Unit>>()
        val child = symbol("gtk_bin_get_child").reinterpret<CFunction<(COpaquePointer?) -> COpaquePointer?>>()
        val access = symbol("gtk_widget_get_accessible").reinterpret<CFunction<(COpaquePointer?) -> COpaquePointer?>>()
        val item = symbol("atk_object_ref_accessible_child").reinterpret<CFunction<(COpaquePointer?, Int) -> COpaquePointer?>>()
        val role = symbol("atk_object_get_role").reinterpret<CFunction<(COpaquePointer?) -> Int>>()
        val name = symbol("atk_role_get_name").reinterpret<CFunction<(Int) -> CPointer<ByteVar>?>>()
        val step = symbol("atk_value_get_increment").reinterpret<CFunction<(COpaquePointer?) -> Double>>()
        val set = symbol("atk_value_set_value").reinterpret<CFunction<(COpaquePointer?, Double) -> Unit>>()
        val release = symbol("g_object_unref").reinterpret<CFunction<(COpaquePointer?) -> Unit>>()
        val destroy = symbol("gtk_widget_destroy").reinterpret<CFunction<(COpaquePointer?) -> Unit>>()
        var value = 45.0
        lateinit var view: GtkView
        view = GtkView(object : SurfaceContent {}, { view.queueDraw() }, { cr, w, h, scale, _ ->
            val box = Rect(0.0, 0.0, w, h)
            view.surface.frame(scale) { hits, hover, down ->
                val scene = Scene(systemCanvas(cr), palette, scale, hits, hover, down)
                view.surface.describe(scene, box) {
                    scene.rangeInput("quality", "Quality", box, RangeInput(
                        ControlRange(0.0, 100.0, value, 5.0, Axis.HORIZONTAL), { p, _ -> p.x }, { value = it },
                    ))
                    scene.describe(ControlInfo("send", box, "Sending", Role.STATUS, readOnly = true,
                        range = ControlRange(0.0, 1.0, .5, 0.0, Axis.HORIZONTAL)))
                    scene.describe(ControlInfo("wait", box, "Waiting", Role.STATUS, readOnly = true,
                        range = ControlRange(0.0, 0.0, 0.0, 0.0, Axis.HORIZONTAL)))
                }
            }
        })
        try {
            size(window, 320, 140)
            add(window, view.widget)
            show(window)
            view.surface.enableSemantics()
            val root = assertNotNull(access(assertNotNull(child(view.widget))))
            val start = TimeSource.Monotonic.markNow()
            while (view.surface.semantics.nodes.isEmpty() && start.elapsedNow().inWholeSeconds < 5)
                if (marki_gtk_iteration() == 0) usleep(500u)
            val type = symbol("atk_value_get_type").reinterpret<CFunction<() -> ULong>>()()
            val isa = symbol("g_type_check_instance_is_a").reinterpret<CFunction<(COpaquePointer?, ULong) -> Int>>()
            val get = symbol("atk_value_get_value_and_text")
                .reinterpret<CFunction<(COpaquePointer?, CPointer<DoubleVar>?, COpaquePointer?) -> Unit>>()
            for (i in 1..2) {
                val bar = assertNotNull(item(root, i))
                try {
                    assertEquals("progress bar", name(role(bar))?.toKString())
                    assertEquals(i == 1, isa(bar, type) != 0)
                    if (i == 1) memScoped {
                        set(bar, .8)
                        val number = alloc<DoubleVar>()
                        get(bar, number.ptr, null)
                        assertEquals(.5, number.value)
                    }
                } finally { release(bar) }
            }
            val slider = assertNotNull(item(root, 0))
            try {
                assertEquals("slider", name(role(slider))?.toKString())
                assertEquals(5.0, step(slider))
                set(slider, 110.0)
                assertEquals(45.0, value)
                set(slider, 62.5)
                assertEquals(62.5, value)
            } finally { release(slider) }
        } finally {
            view.close()
            destroy(window)
        }
    }
}
