@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*
import platform.darwin.NSObject
import platform.darwin.NSObjectProtocol
import platform.objc.*

private val bindingKey = NSObject()
private val key get() = interpretCPointer<CPointed>(bindingKey.objcPtr())

/**
 * Bind an existing borderless NSWindow or NSPanel on the main thread. Coordinates are screen
 * points with x = minX and y = -maxY. The application keeps its delegate and event handling.
 */
fun macToolWindow(window: NSWindow): ToolWindow? {
    if (!NSThread.isMainThread || objc_getAssociatedObject(window, key) != null) return null
    return ToolWindow(MacToolPeer(window))
}

private class MacToolPeer(private var window: NSWindow?) : ToolPeer {
    private val tag = NSObject()
    private var observer: NSObjectProtocol? = null
    init {
        val target = checkNotNull(window)
        objc_setAssociatedObject(target, key, tag, OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        observer = NSNotificationCenter.defaultCenter.addObserverForName(NSWindowWillCloseNotification, target, null) {
            close()
        }
    }

    override val live get() = NSThread.isMainThread && window?.let { objc_getAssociatedObject(it, key) == tag } == true

    override val bounds: Rect? get() = window?.frame?.useContents {
        Rect(origin.x, -origin.y - size.height, size.width, size.height)
    }

    override fun place(frame: Rect): Boolean {
        val target = window ?: return false
        target.setFrame(NSMakeRect(frame.x, -frame.bottom, frame.w, frame.h), display = true)
        return live
    }

    override fun close() {
        val target = window ?: return
        if (live) objc_setAssociatedObject(target, key, null, OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        window = null
        observer?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        observer = null
    }
}
