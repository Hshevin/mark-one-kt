@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import kotlin.concurrent.atomics.AtomicLong
import platform.windows.*

/**
 * A top-level HWND in the application's existing window class and message loop. Create
 * on the owning UI thread. The application handles WM_CLOSE, releases its drawing
 * session and detaches its views before [destroy]. No quit message is posted here.
 */
class WinDocumentWindow private constructor(val handle: HWND, private val tag: COpaquePointer) {
    private var destroying = false
    /** Also rejects a recycled handle after native destruction outside this wrapper. */
    val live: Boolean get() = !destroying && GetWindowThreadProcessId(handle, null) == GetCurrentThreadId() &&
        GetPropW(handle, PROPERTY) == tag

    /** Returns whether the window is visible. The OS decides whether to grant foreground focus. */
    fun show(activate: Boolean = true): Boolean {
        if (!live) return false
        val command = when {
            !activate -> SW_SHOWNOACTIVATE
            IsIconic(handle) != 0 -> SW_RESTORE
            else -> SW_SHOW
        }
        ShowWindow(handle, command)
        if (activate && live) SetForegroundWindow(handle)
        return live && IsWindowVisible(handle) != 0
    }

    fun destroy(): Boolean {
        if (!live) return false
        destroying = true
        try {
            RemovePropW(handle, PROPERTY)
            if (DestroyWindow(handle) != 0) return true
            if (IsWindow(handle) != 0) SetPropW(handle, PROPERTY, tag)
            return false
        } finally { destroying = false }
    }

    companion object {
        private const val PROPERTY = "io.github.hshevin.marki.document"
        private val serial = AtomicLong(0L)

        /** Positions and outer sizes use Win32 units. Register the class before calling. */
        fun create(
            className: String, title: String, width: Int, height: Int,
            style: UInt = WS_OVERLAPPEDWINDOW.toUInt() or WS_CLIPCHILDREN.toUInt(), exStyle: UInt = 0u,
            x: Int = CW_USEDEFAULT, y: Int = CW_USEDEFAULT, instance: HINSTANCE? = GetModuleHandleW(null),
        ): WinDocumentWindow? {
            require(className.isNotBlank() && '\u0000' !in className && '\u0000' !in title)
            require(width > 0 && height > 0 && style and WS_CHILD.toUInt() == 0u)
            // Opaque, nonzero property value only. No Kotlin object or pointer is retained by Windows.
            val tag = checkNotNull(serial.addAndFetch(1L).toCPointer<CPointed>())
            val handle = CreateWindowExW(exStyle, className, title, style, x, y, width, height,
                null, null, instance, null) ?: return null
            if (SetPropW(handle, PROPERTY, tag) == 0) {
                DestroyWindow(handle)
                return null
            }
            return WinDocumentWindow(handle, tag)
        }
    }
}
