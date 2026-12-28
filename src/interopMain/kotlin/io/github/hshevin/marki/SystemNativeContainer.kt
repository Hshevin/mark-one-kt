@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import io.github.hshevin.marki.system.*
import kotlinx.cinterop.*

internal fun systemNativeContainer(
    window: COpaquePointer? = null, hwnd: COpaquePointer? = null, origin: () -> Pt = { Pt.ZERO },
): NativeContainer? {
    val plane = marki_child_open(window, hwnd) ?: return null
    return object : NativeContainer {
        override val platform = if (marki_child_win32() != 0) NativeViewPlatform.WIN32 else NativeViewPlatform.GTK3
        override val handle get() = checkNotNull(marki_child_parent(plane)) { "Native parent has been destroyed" }
        override val focused get() = marki_child_focused(plane) != 0
        override fun place(area: Rect, visible: Rect, density: Double) {
            val at = origin()
            marki_child_place(plane, area.x + at.x, area.y + at.y, area.w, area.h,
                visible.left + at.x, visible.top + at.y, visible.right + at.x, visible.bottom + at.y, density)
        }
        override fun show(visible: Boolean) = marki_child_visible(plane, if (visible) 1 else 0)
        override fun returnFocus() = marki_child_return_focus(plane)
        override fun close() = marki_child_close(plane)
    }
}
