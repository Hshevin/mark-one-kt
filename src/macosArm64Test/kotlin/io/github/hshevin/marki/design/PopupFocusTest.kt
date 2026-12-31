@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki.design

import io.github.hshevin.marki.MainLoop
import kotlinx.cinterop.autoreleasepool
import platform.Foundation.*
import kotlin.test.*

class PopupFocusTest {
    @Test fun focusFollowsThePostedRequest() {
        AnchoredPopupTest().escapeRestoresFocusAndStaleDismissCannotCloseAnotherDocument {
            var done = false
            MainLoop.post { done = true }
            val deadline = NSDate.dateWithTimeIntervalSinceNow(3.0)
            while (!done && deadline.timeIntervalSinceNow > 0) autoreleasepool {
                NSRunLoop.mainRunLoop.runMode(NSDefaultRunLoopMode, NSDate.dateWithTimeIntervalSinceNow(.01))
            }
            assertTrue(done)
        }
    }
}
