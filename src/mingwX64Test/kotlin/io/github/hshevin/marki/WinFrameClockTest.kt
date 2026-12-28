@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.windows.*
import kotlin.test.*

class WinFrameClockTest {
    private fun pump(done: () -> Boolean) = memScoped {
        var timedOut = false
        val guard = MainLoop.after(8_000) { timedOut = true }
        val msg = alloc<MSG>()
        try {
            while (!done() && !timedOut && GetMessageW(msg.ptr, null, 0u, 0u) > 0) {
                TranslateMessage(msg.ptr)
                DispatchMessageW(msg.ptr)
            }
            assertTrue(done(), "Windows frame probe timed out")
        } finally { guard.cancel() }
    }

    @Test fun outputVerticalBlank() {
        val probe = FrameClockProbe(::pump) { MainLoop.isMainThread }
        val options = WindowOptions("${probe.options.id}.${GetCurrentProcessId()}", probe.options.title,
            240, 120, 120, 80) { palette }
        withSystemWindow(options, { probe }) { window, _ ->
            val target = assertNotNull(FindWindowW(options.id, options.title))
            assertEquals(GetCurrentThreadId(), GetWindowThreadProcessId(target, null))
            fun show() {
                ShowWindow(target, SW_SHOWNOACTIVATE)
                UpdateWindow(target)
                assertEquals(0, IsIconic(target))
                assertNotEquals(0, IsWindowVisible(target))
            }
            show()
            val surface = window.surface
            probe.record(surface, FrameSource.DXGI_VBLANK)
            probe.suspended(surface, "hidden-window", {
                ShowWindow(target, SW_HIDE)
                assertEquals(0, IsWindowVisible(target))
            }, ::show)
            probe.suspended(surface, "minimized", {
                ShowWindow(target, SW_SHOWMINNOACTIVE)
                assertNotEquals(0, IsIconic(target))
            }, ::show)
            probe.noSignal(surface)
        }
    }
}
