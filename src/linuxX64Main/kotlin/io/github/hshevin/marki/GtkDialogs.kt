@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.marki_gtk_toplevel
import kotlinx.cinterop.*

/** Borrow the GtkWindow itself or a mounted GtkWidget. Rebind if the widget moves to another window. */
@ExperimentalForeignApi
fun nativeDialogs(parent: COpaquePointer) = bindDialogs(requireNotNull(marki_gtk_toplevel(parent)) {
    "Expected a GtkWindow or a widget mounted in one"
})
