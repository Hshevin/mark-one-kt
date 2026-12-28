@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.QuartzCore.CADisplayLink
import platform.QuartzCore.CAFrameRateRangeMake
import platform.darwin.NSObject
import platform.darwin.NSObjectProtocol

/** AppKit retargets a view's link when it crosses displays. Keep it paused between requests. */
internal class MacFrameClock(private val view: NSView, useCoreVideo: Boolean = false) : FrameClock {
    override val source = if (!useCoreVideo && view.respondsToSelector(NSSelectorFromString("displayLinkWithTarget:selector:")))
        FrameSource.APPKIT_DISPLAY_LINK else FrameSource.CORE_VIDEO_DISPLAY_LINK
    override var changed: (() -> Unit)? = null
    private var link: CADisplayLink? = null
    private var legacy: CoreVideoFrameClock? = null
    private var maximum = 0L
    private var ready: ((Long) -> Unit)? = null
    private val observers = mutableListOf<NSObjectProtocol>()

    override val visible: Boolean
        get() {
            if (observers.isEmpty()) observe()
            val window = view.window ?: return false
            return window.visible && !window.miniaturized && !view.hiddenOrHasHiddenAncestor &&
                !NSApplication.sharedApplication.hidden && window.occlusionState and NSWindowOcclusionStateVisible != 0uL
        }

    private fun observe() {
        val center = NSNotificationCenter.defaultCenter
        for (name in listOf(NSWindowDidChangeScreenNotification, NSWindowDidChangeOcclusionStateNotification,
                NSWindowDidMiniaturizeNotification, NSWindowDidDeminiaturizeNotification)) {
            observers += center.addObserverForName(name, null, null) {
                if (it?.`object` == view.window) changed?.invoke()
            }
        }
        for (name in listOf(NSApplicationDidHideNotification, NSApplicationDidUnhideNotification)) {
            observers += center.addObserverForName(name, NSApplication.sharedApplication, null) { changed?.invoke() }
        }
    }

    private class Target(val fire: () -> Unit) : NSObject() {
        @ObjCAction fun tick(sender: NSObject?) = fire()
    }

    override fun request(ready: (Long) -> Unit): Boolean {
        if (source == FrameSource.CORE_VIDEO_DISPLAY_LINK) {
            val display = (view.window?.screen?.deviceDescription?.get("NSScreenNumber") as? NSNumber)?.unsignedIntValue
                ?: return false
            if (legacy?.display != display) {
                legacy?.close()
                legacy = CoreVideoFrameClock(display)
            }
            legacy?.request(ready)
            return true
        }
        val current = link ?: createLink()
        val rate = view.window?.screen?.maximumFramesPerSecond ?: 0L
        if (rate > 0 && maximum != rate) {
            maximum = rate
            val hz = rate.toFloat()
            current.preferredFrameRateRange = CAFrameRateRangeMake(minOf(30f, hz), hz, hz)
        }
        this.ready = ready
        current.paused = false
        return true
    }

    private fun createLink(): CADisplayLink {
        val native = view.displayLinkWithTarget(Target(::tick), NSSelectorFromString("tick:"))
        // AppKit forward-declares this type. An 'as CADisplayLink' check emits a strong
        // Objective-C class import, preventing the application from starting before macOS 14.
        val result = interpretObjCPointer<CADisplayLink>(native.objcPtr())
        link = result
        result.addToRunLoop(NSRunLoop.mainRunLoop, NSRunLoopCommonModes)
        return result
    }

    private fun tick() {
        val current = link ?: return
        val callback = ready ?: return
        ready = null
        current.paused = true
        callback((current.timestamp * 1e9).toLong())
    }

    override fun cancel() {
        ready = null
        link?.paused = true
        legacy?.cancel()
    }

    override fun close() {
        cancel()
        link?.invalidate()
        link = null
        legacy?.close()
        legacy = null
        for (observer in observers) NSNotificationCenter.defaultCenter.removeObserver(observer)
        observers.clear()
    }
}
