@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import kotlin.concurrent.atomics.AtomicLong
import platform.windows.*

private const val TOOL_TAG = "io.github.hshevin.marki.toolWindow"
private val serial = AtomicLong(0L)

/**
 * Borrow an application top-level HWND on its owner thread. All coordinates use the caller's
 * Win32 units (physical pixels under Per-Monitor V2). No DPI conversion or mouse capture.
 */
fun winToolWindow(window: HWND): ToolWindow? {
    if (GetWindowThreadProcessId(window, null) != GetCurrentThreadId() ||
        GetAncestor(window, GA_ROOT.toUInt()) != window || GetPropW(window, TOOL_TAG) != null) return null
    // An HWND can be reused after destruction. Only the matching native property authorizes writes.
    val tag = serial.addAndFetch(1L).toCPointer<CPointed>() ?: return null
    if (SetPropW(window, TOOL_TAG, tag) == 0) return null
    return ToolWindow(WinToolPeer(window, tag))
}

private class WinToolPeer(private val window: HWND, private val tag: COpaquePointer) : ToolPeer {
    override val live get() = GetWindowThreadProcessId(window, null) == GetCurrentThreadId() &&
        GetPropW(window, TOOL_TAG) == tag

    override val bounds: Rect? get() = memScoped {
        val frame = alloc<RECT>()
        if (GetWindowRect(window, frame.ptr) == 0) return@memScoped null
        val x = frame.left.toDouble()
        val y = frame.top.toDouble()
        Rect(x, y, frame.right - x, frame.bottom - y)
    }

    override fun place(frame: Rect): Boolean {
        val r = frame.integerToolFrame() ?: return false
        return SetWindowPos(window, null, r.x.toInt(), r.y.toInt(), r.w.toInt(), r.h.toInt(),
            (SWP_NOACTIVATE or SWP_NOZORDER or SWP_NOOWNERZORDER).toUInt()) != 0 && live
    }

    private fun layeredStyle(): Int? =
        GetWindowLongW(window, GWL_EXSTYLE).takeIf { it and WS_EX_LAYERED != 0 }

    override val mousePassthrough get() = layeredStyle()?.let { it and WS_EX_TRANSPARENT != 0 }

    override fun applyMousePassthrough(enabled: Boolean) {
        val style = layeredStyle() ?: return
        // Preserve other flags as they are now, including changes since the initial toggle.
        // Never convert a window to layered mode or change UpdateLayeredWindow's alpha policy.
        val flags = if (enabled) style or WS_EX_TRANSPARENT else style and WS_EX_TRANSPARENT.inv()
        SetWindowLongW(window, GWL_EXSTYLE, flags)
    }

    override fun close() {
        if (live) RemovePropW(window, TOOL_TAG)
    }
}
