@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.github.hshevin.marki

import kotlinx.cinterop.*
import platform.AppKit.*
import platform.Foundation.*

/** Keep delegates alive until windowWillClose. Only the root MacWindow runs NSApplication. */
internal class MacDesktop(private val host: MacWindow) : DesktopWindow {
    private val children = mutableSetOf<MacWindow>()
    private var parent: MacDesktop? = null
    private val native get() = host.native
    private val screens get() = NSScreen.screens.mapNotNull { it as? NSScreen }
    private val top get() = screens.firstOrNull()?.frame?.useContents { origin.y + size.height } ?: 0.0

    private fun CValue<NSRect>.desktop(): Rect {
        val y = top
        return useContents { Rect(origin.x, y - origin.y - size.height, size.width, size.height) }
    }

    override val frame: DesktopFrame
        get() {
            val bounds = native.contentRectForFrameRect(native.frame).desktop()
            // orderedWindows can put the key document first even when a higher-level window
            // is in front. Compare the palette level first and AppKit's order within each level.
            val windows = NSApplication.sharedApplication.orderedWindows
            val index = windows.indexOf(native).takeIf { it >= 0 } ?: windows.size
            val order = if (native.level == NSFloatingWindowLevel) index - windows.size - 1 else index
            return DesktopFrame(bounds, 1.0, native.visible && !native.miniaturized, order)
        }

    override fun screen(point: Pt): DesktopScreen? = screens.minByOrNull { it.frame.desktop().distanceTo(point) }
        ?.visibleFrame?.desktop()?.let { DesktopScreen(it, 1.0) }

    override fun place(at: Rect): Boolean {
        val screen = screen(at.topLeft) ?: return false
        val client = NSMakeRect(at.x, top - at.y - at.h, at.w, at.h)
        val frame = screen.fit(native.frameRectForContentRect(client).desktop())
        native.setFrame(NSMakeRect(frame.x, top - frame.y - frame.h, frame.w, frame.h), display = true)
        return true
    }

    override fun activate() {
        if (native.miniaturized) native.deminiaturize(null)
        native.makeKeyAndOrderFront(null)
    }

    override fun openChild(options: WindowOptions, at: Rect, create: (Window) -> WindowContent): Window {
        val child = MacWindow(options, create)
        children += child
        child.desktop.parent = this
        child.native.tabbingMode = NSWindowTabbingMode.NSWindowTabbingModeDisallowed
        // Activating the document during a drag must not bury an overlapping palette.
        // Keep independent positions when the document moves, and yield to other applications.
        child.native.level = NSFloatingWindowLevel
        child.native.hidesOnDeactivate = true
        child.native.alphaValue = native.alphaValue
        child.native.ignoresMouseEvents = native.ignoresMouseEvents
        child.desktop.place(at)
        host.owner.attachChild(child.owner)
        if (child.owner.visible) child.desktop.activate()
        return child.owner
    }

    fun didClose() {
        parent?.children?.remove(host)
        parent = null
        for (child in children.toList()) child.native.close()
        children.clear()
    }
}
