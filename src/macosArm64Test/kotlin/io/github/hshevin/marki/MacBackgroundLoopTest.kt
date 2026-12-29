@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.toKString
import kotlin.test.*
import platform.AppKit.*
import platform.Foundation.NSNotificationCenter
import platform.posix.getenv

/** Run this test alone in a new process. Keep the normal runWindow launch, native
 * callbacks, input layout and close path, but prohibit activation before showing the window. */
class MacBackgroundLoopTest {
    @Test fun duplicateKeyInTheAppKitApplicationLoop() {
        if (getenv("MARKI_TEST_BACKGROUND_LOOP")?.toKString() != "1") return
        val app = NSApplication.sharedApplication
        val center = NSNotificationCenter.defaultCenter
        var front = false
        var prepared = false
        val activity = center.addObserverForName(NSApplicationDidBecomeActiveNotification, app, null) { front = true }
        val background = center.addObserverForName(NSApplicationWillFinishLaunchingNotification, app, null) {
            prepared = app.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyProhibited)
            val test = app.windows.filterIsInstance<NSWindow>().singleOrNull { it.title == "Frame recovery" }
            if (!prepared || test == null) {
                println("AppKit cannot isolate the test window")
                kotlin.system.exitProcess(77)
            }
            test.alphaValue = 0.0
            test.ignoresMouseEvents = true
            test.animationBehavior = NSWindowAnimationBehaviorNone
        }
        try {
            FrameLoopTest().runCase()
            println("AppKit loop prepared=$prepared becameActive=$front")
            assertTrue(prepared)
            assertFalse(front)
        } finally {
            center.removeObserver(background)
            center.removeObserver(activity)
        }
    }
}
