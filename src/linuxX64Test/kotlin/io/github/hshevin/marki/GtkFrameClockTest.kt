@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.marki_gtk_iteration
import io.github.hshevin.marki.system.marki_gtk_widget
import kotlinx.cinterop.*
import platform.posix.*
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class GtkFrameClockTest {
    private fun pump(done: () -> Boolean) {
        val start = TimeSource.Monotonic.markNow()
        while (!done()) {
            if (start.elapsedNow() > 8.seconds) fail("GTK frame probe timed out")
            if (marki_gtk_iteration() == 0) usleep(500u)
        }
    }

    // Limit test-only window operations to GTK symbols already linked by this executable.
    private fun action(name: String) = checkNotNull(dlsym(null, name)).reinterpret<CFunction<(COpaquePointer?) -> Unit>>()
    private fun widget(name: String) =
        checkNotNull(dlsym(null, name)).reinterpret<CFunction<(COpaquePointer?) -> COpaquePointer?>>()

    @Test fun widgetFrameClock() {
        // The ordinary suite also checks gtk_init_check without a display. Use a dedicated process.
        if (getenv("MARKI_FRAME_PROBE")?.toKString() != "1") return
        val ui = pthread_self()
        val probe = FrameClockProbe(::pump) { pthread_self() == ui }
        withSystemWindow(probe.options, { probe }) { window, handle ->
            val top = assertNotNull(widget("gtk_widget_get_toplevel")(marki_gtk_widget(handle)))
            val show = action("gtk_widget_show_all")
            show(top)
            val surface = window.surface
            probe.record(surface, FrameSource.GTK_FRAME_CLOCK, requireSignal = true)
            probe.suspended(surface, "hidden-window", { action("gtk_widget_hide")(top) }, { show(top) })
            val state = checkNotNull(dlsym(null, "gdk_window_get_state"))
                .reinterpret<CFunction<(COpaquePointer?) -> UInt>>()
            action("gtk_window_iconify")(top)
            probe.pause()
            val iconified = state(widget("gtk_widget_get_window")(top)) and 2u != 0u // GDK_WINDOW_STATE_ICONIFIED
            if (iconified) {
                probe.suspended(surface, "minimized", {}, { action("gtk_window_deiconify")(top) })
            } else {
                println("frame-resume state=minimized skipped=window-manager-did-not-iconify")
                action("gtk_window_deiconify")(top)
            }
            probe.noSignal(surface)
        }
    }
}
