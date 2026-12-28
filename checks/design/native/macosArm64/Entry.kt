@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package example

import io.github.hshevin.marki.*
import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*

internal actual fun createEntry(parent: NativeViewParent, initial: String, save: (String) -> Unit): NativeView? {
    val container = interpretObjCPointer<NSView>(parent.handle.rawValue)
    val entry = NSTextField(NSMakeRect(0.0, 0.0, 1.0, 1.0))
    entry.stringValue = initial
    entry.editable = true
    container.addSubview(entry)
    return object : NativeView {
        override fun layout(layout: NativeViewLayout) {
            entry.setFrame(NSMakeRect(0.0, 0.0, layout.width, layout.height))
            entry.setAccessibilityLabel(layout.name)
        }
        override val focusable = true
        override fun focus() = entry.window?.makeFirstResponder(entry) == true
        override fun close() {
            save(entry.stringValue)
            entry.removeFromSuperview()
        }
    }
}
