@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package example

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import platform.windows.*
import kotlin.math.ceil

internal actual fun createEntry(parent: NativeViewParent, initial: String, save: (String) -> Unit): NativeView? {
    val entry = CreateWindowExW(0u, "EDIT", initial,
        (WS_VISIBLE or WS_CHILD or WS_TABSTOP or ES_AUTOHSCROLL).toUInt(), 0, 0, 1, 1,
        parent.handle.reinterpret(), null, GetModuleHandleW(null), null) ?: return null
    return object : NativeView {
        override fun layout(layout: NativeViewLayout) {
            WinView.observeEditor(entry, layout.name)
            val w = ceil(layout.width * layout.density).toInt()
            val h = ceil(layout.height * layout.density).toInt()
            MoveWindow(entry, 0, 0, w, h, TRUE)
        }
        override val focusable = true
        override fun focus(): Boolean {
            SetFocus(entry)
            return GetFocus() == entry
        }
        override fun close() {
            if (IsWindow(entry) == 0) return
            memScoped {
                val count = GetWindowTextLengthW(entry) + 1
                val text = allocArray<WCHARVar>(count)
                GetWindowTextW(entry, text, count)
                save(text.toKString())
            }
            DestroyWindow(entry)
        }
    }
}
