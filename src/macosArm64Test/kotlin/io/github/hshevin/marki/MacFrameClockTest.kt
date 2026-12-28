@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.autoreleasepool
import platform.AppKit.*
import platform.Foundation.*
import kotlin.test.*

class MacFrameClockTest {
    private fun pump(done: () -> Boolean) {
        val deadline = NSDate.dateWithTimeIntervalSinceNow(8.0)
        val app = NSApplication.sharedApplication
        while (!done() && deadline.timeIntervalSinceNow > 0) autoreleasepool {
            app.nextEventMatchingMask(NSEventMaskAny, NSDate.dateWithTimeIntervalSinceNow(.003),
                NSDefaultRunLoopMode, true)?.let { app.sendEvent(it) }
            app.updateWindows()
        }
        assertTrue(done(), "AppKit frame probe timed out")
    }

    @Test fun viewDisplayLink() {
        val app = NSApplication.sharedApplication
        app.setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
        app.finishLaunching()
        val probe = FrameClockProbe(::pump) { NSThread.isMainThread }
        val host = MacWindow(probe.options) { probe }
        val window = host.native
        val surface = host.owner.surface
        window.ignoresMouseEvents = true
        window.animationBehavior = NSWindowAnimationBehaviorNone
        window.level = NSFloatingWindowLevel
        try {
            window.orderFrontRegardless()
            probe.pause(50)
            println("frame-host visible=${window.visible} occlusion=${window.occlusionState}")
            probe.record(surface, FrameSource.APPKIT_DISPLAY_LINK,
                host.surface.respondsToSelector(NSSelectorFromString("displayLinkWithTarget:selector:")))
            probe.suspended(surface, "hidden-view", { host.surface.hidden = true }, { host.surface.hidden = false })
            probe.suspended(surface, "hidden-window", { window.orderOut(null) }, { window.orderFront(null) })
            probe.suspended(surface, "minimized", {
                window.miniaturize(null)
                pump { window.miniaturized }
            }, { window.deminiaturize(null) })
            probe.noSignal(surface)
        } finally { window.close() }
        assertTrue(surface.closed)
    }
}
