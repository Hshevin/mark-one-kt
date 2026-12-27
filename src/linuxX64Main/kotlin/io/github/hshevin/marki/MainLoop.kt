@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.marki_gtk_cancel
import io.github.hshevin.marki.system.marki_gtk_schedule
import kotlinx.cinterop.*

actual object MainLoop {
    actual fun start() = Unit

    actual fun post(work: () -> Unit) {
        schedule(0, work)
    }

    actual fun after(milliseconds: Int, work: () -> Unit): Cancellation {
        require(milliseconds >= 0)
        // Only dispatch and cancellation (both on the UI thread) touch this flag after registration.
        // Retaining the cancellation handle never retains work. GLib can reuse IDs once removed.
        var pending = true
        val source = schedule(milliseconds) {
            pending = false
            work()
        }
        return Cancellation {
            if (pending) {
                pending = false
                marki_gtk_cancel(source)
            }
        }
    }

    // GLib attaches the source thread-safely and calls its destroy notifier exactly once,
    // both on normal completion and on explicit removal before the callback runs.
    private fun schedule(milliseconds: Int, work: () -> Unit) =
        marki_gtk_schedule(milliseconds.toUInt(), StableRef.create(work).asCPointer(),
            staticCFunction { data ->
                checkNotNull(data).asStableRef<() -> Unit>().get()()
                0 // G_SOURCE_REMOVE
            },
            staticCFunction { data -> checkNotNull(data).asStableRef<() -> Unit>().dispose() })
}
