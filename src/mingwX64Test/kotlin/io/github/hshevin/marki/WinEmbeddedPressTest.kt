@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.windows.*
import kotlin.test.*

class WinEmbeddedPressTest {
    private class Owner(val probe: EmbeddedPressProbe, val view: WinView) {
        var region = Rect(12.0, 24.0, 300.0, 180.0)
        fun paint(hwnd: HWND) = memScoped {
            val area = alloc<PAINTSTRUCT>()
            BeginPaint(hwnd, area.ptr)
            try {
                view.paint(LayoutCanvas, region, 1.25, null) {
                    probe.paint(LayoutCanvas, region.copy(x = 0.0, y = 0.0), 1.25)
                }
            } finally { EndPaint(hwnd, area.ptr) }
        }
    }

    @Test fun theShellRetainsItsDrawingSessionAndCanDeferOrMoveTheView() {
        val window = assertNotNull(CreateWindowExW((WS_EX_NOACTIVATE or WS_EX_TOOLWINDOW).toUInt(),
            "STATIC", "", WS_POPUP.toUInt(), 0, 0, 460, 300, null, null, GetModuleHandleW(null), null))
        val probe = EmbeddedPressProbe()
        var deferred = false
        val view = WinView(window, probe) { if (!deferred) InvalidateRect(window, null, 0) }
        probe.host = view.surface
        val owner = Owner(probe, view)
        val ref = StableRef.create(owner)
        try {
            assertNotEquals(0, SetWindowSubclass(window, staticCFunction { hwnd, msg, w, l, _, data ->
                if (msg.toInt() != WM_PAINT) DefSubclassProc(hwnd, msg, w, l)
                else {
                    val context = data.toLong().toCPointer<CPointed>()!!.asStableRef<Owner>().get()
                    context.paint(checkNotNull(hwnd))
                    0L
                }
            }, 104u, ref.asCPointer().toLong().toULong()))
            ShowWindow(window, SW_SHOWNOACTIVATE)
            UpdateWindow(window)
            probe.verify()
            owner.region = owner.region.translate(22.0, 10.0)
            probe.host.press(probe.tool.center)
            probe.host.release(probe.tool.center)
            assertEquals(5, probe.clicks)
            UpdateWindow(window)
            deferred = true
            probe.host.invalidate()
            probe.host.press(probe.tool.center)
            probe.host.release(probe.tool.center)
            assertEquals(5, probe.clicks)
        } finally {
            view.surface.close()
            DestroyWindow(window)
            ref.dispose()
        }
    }
}
