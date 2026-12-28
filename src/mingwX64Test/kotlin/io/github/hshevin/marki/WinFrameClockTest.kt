@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.windows.*
import kotlin.test.*

class WinFrameClockTest {
    private fun pump(done: () -> Boolean) = memScoped {
        var timedOut = false
        // Leave room for slow software painting under Wine and a watchdog on every sample.
        val guard = MainLoop.after(20_000) { timedOut = true }
        val msg = alloc<MSG>()
        try {
            while (!done() && !timedOut && GetMessageW(msg.ptr, null, 0u, 0u) > 0) {
                TranslateMessage(msg.ptr)
                DispatchMessageW(msg.ptr)
            }
            assertTrue(done(), "Windows frame probe timed out")
        } finally { guard.cancel() }
    }

    @Test fun borrowedWindowWithoutDirect2D() {
        val probe = FrameClockProbe(::pump) { MainLoop.isMainThread }
        val target = assertNotNull(CreateWindowExW(WS_EX_TOOLWINDOW.toUInt(), "STATIC", "MarkI frame clock",
            WS_POPUP.toUInt(), 0, 0, 32, 32, null, null, GetModuleHandleW(null), null))
        var redraws = 0
        val surface = WinView(target, probe) { redraws++ }.surface
        try {
            ShowWindow(target, SW_SHOWNOACTIVATE)
            probe.record(surface, FrameSource.DXGI_VBLANK, count = 12)
            assertEquals(12, redraws)
            surface.nextFrame { redraws++ }
            surface.close()
            probe.pause()
            assertEquals(12, redraws)
            println("frame-close outstanding=1 extra_callbacks=0")
        } finally {
            surface.close()
            DestroyWindow(target)
        }
    }

    @Test fun embeddedFrameResumesWhenAnIntermediateAncestorIsShown() {
        val probe = FrameClockProbe(::pump) { MainLoop.isMainThread }
        val root = assertNotNull(CreateWindowExW(WS_EX_TOOLWINDOW.toUInt(), "STATIC", "MarkI ancestors",
            WS_POPUP.toUInt(), 0, 0, 64, 64, null, null, GetModuleHandleW(null), null))
        fun child(parent: HWND) = assertNotNull(CreateWindowExW(0u, "STATIC", "",
            (WS_CHILD or WS_VISIBLE).toUInt(), 0, 0, 48, 48, parent, null, GetModuleHandleW(null), null))
        try {
            val outside = child(root)
            val inside = child(outside)
            val target = child(inside)
            var redraws = 0
            val surface = WinView(target, probe) { redraws++ }.surface
            try {
                ShowWindow(root, SW_SHOWNOACTIVATE)
                assertNotEquals(0, IsWindowVisible(target))
                var calls = 0
                for ((index, ancestor) in listOf(inside, outside).withIndex()) {
                    // Hide during an active wait, then try requesting while already hidden.
                    if (index == 0) surface.nextFrame { calls++ }
                    ShowWindow(ancestor, SW_HIDE)
                    assertEquals(0, IsWindowVisible(target))
                    if (index != 0) surface.nextFrame { calls++ }
                    probe.pause()
                    assertFalse(surface.frames.armed)
                    assertEquals(index, calls)
                    assertEquals(index, redraws)
                    ShowWindow(ancestor, SW_SHOWNA)
                    assertNotEquals(0, IsWindowVisible(target))
                    pump { calls > index }
                    assertEquals(index + 1, calls)
                    assertEquals(calls, redraws)
                    assertFalse(surface.frames.armed)
                    println("frame-ancestor depth=${index + 1} hidden=0 resumed=1 source=${surface.frames.lastSource}")
                }
            } finally { surface.close() }
        } finally { DestroyWindow(root) }
    }

    @Test fun migrationKeepsOneRequestAndReparentingSurvivesOldRootDestruction() {
        fun root() = assertNotNull(CreateWindowExW(WS_EX_TOOLWINDOW.toUInt(), "STATIC", "MarkI migration",
            WS_POPUP.toUInt(), 0, 0, 64, 64, null, null, GetModuleHandleW(null), null))
        fun child(parent: HWND) = assertNotNull(CreateWindowExW(0u, "STATIC", "",
            (WS_CHILD or WS_VISIBLE).toUInt(), 0, 0, 48, 48, parent, null, GetModuleHandleW(null), null))
        val probe = FrameClockProbe(::pump) { MainLoop.isMainThread }
        val firstRoot = root()
        val secondRoot = root()
        try {
            val panel = child(firstRoot)
            val first = child(panel)
            val second = child(secondRoot)
            ShowWindow(firstRoot, SW_SHOWNOACTIVATE)
            ShowWindow(secondRoot, SW_SHOWNOACTIVATE)
            var redraws = 0
            val view = WinView(first, probe) { redraws++ }
            val surface = view.surface
            try {
                var calls = 0
                surface.nextFrame { calls++ }
                repeat(101) { view.attach(if (it % 2 == 0) second else first) }
                ShowWindow(firstRoot, SW_HIDE)
                pump { calls > 0 }
                assertEquals(1, calls)
                assertEquals(1, redraws)
                println("frame-migration attaches=101 calls=$calls source=${surface.frames.lastSource}")

                view.attach(first)
                surface.nextFrame { calls++ }
                probe.pause()
                assertEquals(1, calls)
                assertFalse(surface.frames.armed)
                assertEquals(firstRoot, SetParent(panel, secondRoot))
                assertNotEquals(0, DestroyWindow(firstRoot))
                assertNotEquals(0, IsWindowVisible(first))
                view.paint(LayoutCanvas, Rect(0.0, 0.0, 48.0, 48.0), 1.0, null) {}
                pump { calls > 1 }
                probe.pause()
                assertEquals(2, calls)
                assertEquals(2, redraws)
                assertFalse(surface.frames.armed)
                println("frame-reparent retained=1 old_root_destroyed=1 resumed=1 source=${surface.frames.lastSource}")
            } finally { surface.close() }
        } finally {
            if (IsWindow(firstRoot) != 0) DestroyWindow(firstRoot)
            DestroyWindow(secondRoot)
        }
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
