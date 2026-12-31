@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.marki_gtk_iteration
import kotlinx.cinterop.*
import kotlin.test.*
import platform.posix.*
import kotlin.time.TimeSource

class GtkFirstMapTest {
    private fun symbol(name: String) = checkNotNull(dlsym(null, name))

    @Test fun aNotebookPageAcceptsImmediateEditingBeforeFirstDrawAndAfterRemap() {
        if (getenv("MARKI_TEST_DAMAGE_GTK")?.toKString() != "1") return
        val init = symbol("gtk_init_check").reinterpret<CFunction<(COpaquePointer?, COpaquePointer?) -> Int>>()
        assertNotEquals(0, init(null, null))
        val window = checkNotNull(symbol("gtk_window_new").reinterpret<CFunction<(Int) -> COpaquePointer?>>() (0))
        val notebook = checkNotNull(symbol("gtk_notebook_new").reinterpret<CFunction<() -> COpaquePointer?>>() ())
        val initial = checkNotNull(symbol("gtk_drawing_area_new").reinterpret<CFunction<() -> COpaquePointer?>>() ())
        val size = symbol("gtk_window_set_default_size").reinterpret<CFunction<(COpaquePointer?, Int, Int) -> Unit>>()
        val add = symbol("gtk_container_add").reinterpret<CFunction<(COpaquePointer?, COpaquePointer?) -> Unit>>()
        val append = symbol("gtk_notebook_append_page")
            .reinterpret<CFunction<(COpaquePointer?, COpaquePointer?, COpaquePointer?) -> Int>>()
        val select = symbol("gtk_notebook_set_current_page").reinterpret<CFunction<(COpaquePointer?, Int) -> Unit>>()
        val show = symbol("gtk_widget_show_all").reinterpret<CFunction<(COpaquePointer?) -> Unit>>()
        val mapped = symbol("gtk_widget_get_mapped").reinterpret<CFunction<(COpaquePointer?) -> Int>>()
        val focus = symbol("gtk_window_get_focus").reinterpret<CFunction<(COpaquePointer?) -> COpaquePointer?>>()
        val entryType = symbol("gtk_entry_get_type").reinterpret<CFunction<() -> ULong>>()
        val instance = symbol("g_type_check_instance_is_a").reinterpret<CFunction<(COpaquePointer?, ULong) -> Int>>()
        val set = symbol("gtk_entry_set_text").reinterpret<CFunction<(COpaquePointer?, CPointer<ByteVar>?) -> Unit>>()
        val destroy = symbol("gtk_widget_destroy").reinterpret<CFunction<(COpaquePointer?) -> Unit>>()
        val draft = TextField("title", "Title")
        val box = Rect(10.0, 14.0, 180.0, 36.0)
        val style = FieldStyle(false, palette.surface, palette.text)
        var paints = 0
        var actions = 0
        lateinit var view: GtkView
        val content = object : SurfaceContent {
            override fun key(event: Key): Boolean {
                if (event.name != "enter") return false
                view.surface.focus(draft, box, style)
                view.surface.invalidate()
                return true
            }
        }
        view = GtkView(content, { view.queueDraw() }, { cr, w, h, density, _ ->
            val surface = view.surface
            paints++
            surface.frame(density) { hits, hover, down ->
                val scene = Scene(systemCanvas(cr), palette, density, hits, hover, down)
                surface.describe(scene, Rect(0.0, 0.0, w, h)) {
                    if (surface.focused === draft) surface.field(scene, draft, box, style)
                    scene.item("action", Rect(12.0, 78.0, 156.0, 38.0), "Action", role = Role.BUTTON) { actions++ }
                }
            }
        })
        val surface = view.surface
        fun waitFor(test: () -> Boolean) {
            val start = TimeSource.Monotonic.markNow()
            while (!test() && start.elapsedNow().inWholeSeconds < 4)
                if (marki_gtk_iteration() == 0) usleep(500u)
            assertTrue(test())
        }
        try {
            size(window, 390, 280)
            add(window, notebook)
            append(notebook, initial, null)
            show(window)
            waitFor { mapped(initial) != 0 }
            append(notebook, view.widget, null)
            show(view.widget)
            assertEquals(0, paints)
            for (word in listOf("首字", "再次输入")) {
                val before = paints
                select(notebook, 1)
                assertNotEquals(0, mapped(view.widget))
                assertTrue(surface.key(Key("enter")))
                assertSame(draft, surface.editing)
                val editor = assertNotNull(focus(window))
                assertNotEquals(0, instance(editor, entryType()))
                memScoped { set(editor, word.cstr.ptr) }
                assertEquals(word, draft.text)
                assertEquals(before, paints, "The parent has not allocated its header or page yet")
                if (before != 0) {
                    val at = surface.targets.single { it.id == "action" }.at.center
                    surface.press(at)
                    surface.release(at)
                    assertEquals(0, actions, "Cannot reactivate the previous page's stale targets")
                }
                waitFor { paints > before }
                assertSame(draft, surface.editing)
                val ready = paints
                surface.invalidate()
                assertFalse(surface.context(Pt(250.0, 110.0)))
                assertTrue(paints > ready, "A current page still supports input-time refresh")
                surface.finishText()
                select(notebook, 0)
                assertEquals(0, mapped(view.widget))
            }
        } finally {
            view.close()
            destroy(window)
        }
    }
}
