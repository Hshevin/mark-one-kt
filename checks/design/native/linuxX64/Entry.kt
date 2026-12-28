@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package example

import io.github.hshevin.marki.*
import example.gtk.*
import kotlinx.cinterop.*
import kotlin.math.ceil

internal actual fun createEntry(parent: NativeViewParent, initial: String, save: (String) -> Unit): NativeView? {
    val entry = g_object_ref_sink(gtk_entry_new() ?: return null) ?: return null
    gtk_entry_set_text(entry, initial)
    gtk_fixed_put(parent.handle, entry, 0, 0)
    gtk_widget_show(entry)
    return object : NativeView {
        override fun layout(layout: NativeViewLayout) {
            gtk_widget_set_size_request(entry, ceil(layout.width).toInt(), ceil(layout.height).toInt())
            atk_object_set_name(gtk_widget_get_accessible(entry), layout.name)
        }
        override val focusable = true
        override fun focus(): Boolean {
            gtk_widget_grab_focus(entry)
            return gtk_widget_is_focus(entry) != 0
        }
        override fun close() {
            gtk_entry_get_text(entry)?.toKString()?.let(save)
            gtk_widget_destroy(entry)
            g_object_unref(entry)
        }
    }
}
