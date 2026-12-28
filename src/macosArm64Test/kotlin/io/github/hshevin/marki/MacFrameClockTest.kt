@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class,
    kotlin.native.runtime.NativeRuntimeApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.autoreleasepool
import platform.AppKit.*
import platform.Foundation.*
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.test.*

class MacFrameClockTest {
    private companion object {
        val app by lazy {
            NSApplication.sharedApplication.apply {
                setActivationPolicy(NSApplicationActivationPolicy.NSApplicationActivationPolicyAccessory)
                finishLaunching()
            }
        }
    }

    private fun pump(done: () -> Boolean) {
        val deadline = NSDate.dateWithTimeIntervalSinceNow(8.0)
        while (!done() && deadline.timeIntervalSinceNow > 0) autoreleasepool {
            app.nextEventMatchingMask(NSEventMaskAny, NSDate.dateWithTimeIntervalSinceNow(.003),
                NSDefaultRunLoopMode, true)?.let { app.sendEvent(it) }
            app.updateWindows()
        }
        assertTrue(done(), "AppKit frame probe timed out")
    }

    @Test fun viewDisplayLink() = runProbe(false)

    @Test fun coreVideoDisplayLink() = runProbe(true)

    private fun releasedClock(display: UInt, late: () -> Unit): WeakReference<CoreVideoFrameClock> {
        val clock = CoreVideoFrameClock(display)
        var first = 0L
        clock.request { first = it }
        pump { first > 0L }
        clock.request { late() }
        clock.close()
        return WeakReference(clock)
    }

    @Test fun closingCoreVideoReleasesTheOutputHandlerAndDiscardsQueuedWork() {
        app
        val number = assertIs<NSNumber>(NSScreen.mainScreen?.deviceDescription?.get("NSScreenNumber"))
        var late = 0
        val ref = autoreleasepool { releasedClock(number.unsignedIntValue) { late++ } }
        val probe = FrameClockProbe(::pump) { NSThread.isMainThread }
        // Stopping the link is asynchronous. Never block the UI thread waiting for its callback.
        for (attempt in 1..20) {
            probe.pause(20)
            GC.collect()
            if (ref.get() == null) break
        }
        assertNull(ref.get(), "Core Video output handler retained a closed clock")
        assertEquals(0, late)
    }

    private fun runProbe(forceCoreVideo: Boolean) {
        app
        val probe = FrameClockProbe(::pump) { NSThread.isMainThread }
        val host = MacWindow(probe.options) { probe }
        val window = host.native
        val surface = host.owner.surface
        window.ignoresMouseEvents = true
        window.animationBehavior = NSWindowAnimationBehaviorNone
        window.level = NSFloatingWindowLevel
        try {
            if (forceCoreVideo) surface.installFrameClock(MacFrameClock(host.surface, useCoreVideo = true))
            window.orderFrontRegardless()
            probe.pause(50)
            println("frame-host visible=${window.visible} occlusion=${window.occlusionState}")
            val legacy = forceCoreVideo || !host.surface.respondsToSelector(NSSelectorFromString("displayLinkWithTarget:selector:"))
            probe.record(surface, if (legacy) FrameSource.CORE_VIDEO_DISPLAY_LINK else FrameSource.APPKIT_DISPLAY_LINK,
                requireSignal = true, count = if (forceCoreVideo) 24 else 90)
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
