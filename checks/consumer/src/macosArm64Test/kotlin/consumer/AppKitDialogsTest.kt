@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package consumer

import io.github.hshevin.marki.*
import platform.AppKit.*
import platform.Foundation.*
import kotlin.test.*

class AppKitDialogsTest {
    @Test fun applicationOwnedWindow() {
        NSApplication.sharedApplication
        val frame = NSMakeRect(0.0, 0.0, 420.0, 250.0)
        val window = NSWindow(frame, NSWindowStyleMaskTitled, NSBackingStoreBuffered, false)
        window.releasedWhenClosed = false
        val view = MacView(frame)
        window.contentView = view
        verifyDialogs(nativeDialogs(window), nativeDialogs(checkNotNull(view.window))) {
            assertFalse(window.isVisible())
            window.close()
        }
    }
}
